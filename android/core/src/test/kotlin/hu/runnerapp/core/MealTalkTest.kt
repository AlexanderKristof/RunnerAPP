package hu.runnerapp.core

import java.io.File
import kotlinx.serialization.json.*
import org.junit.Assert.*
import org.junit.Test

/** Kimondott étkezések az igazi ételadatbázison. */
class MealTalkTest {
    private val foods = Json.parseToJsonElement(File(System.getProperty("shared.dir")!!, "seed/foods.json").readText()).jsonObject.getValue("foods").jsonArray.map { it.jsonObject }.map { f ->
        fun s(k: String) = f.getValue(k).jsonPrimitive.contentOrNull
        MealFood(s("id")!!, s("name")!!, s("default_portion_g")!!.toDouble(), s("portion_label"), s("category")!!)
    }
    private val byId = foods.associateBy { it.id }
    private fun p(t: String, fs: List<MealFood> = foods, learned: Map<String, String> = emptyMap()) = MealTalk.parse(t, fs, learned)
    /** „étel:gramm” sorok; a nem ismert ételnél ?név. */
    private fun r(t: String) = p(t).parts.joinToString(" | ") { x -> if (x.unclear) "!${x.said}" else (x.food?.let { byId[it]!!.name } ?: "?${x.name}") + ":" + x.grams.let { if (it % 1 == 0.0) it.toInt().toString() else it.toString() } }
    private fun eq(t: String, want: String) = assertEquals(t, want, r(t))

    @Test fun `tobb etel egy mondatban`() {
        eq("Ettem két protein pudingot és egy instant levest", "Fehérjepuding:400 | Instant leves, elkészítve:300")
        eq("ettem két protein pudingot, egy csirkemellsonkás szendvicset és ittam egy kávét tejjel", "Fehérjepuding:400 | Kész szendvics, sonkás:150 | Kávé tejjel:150")
        eq("ettem két protein pudingot egy csirkemellsonkás szendvicset és ittam egy kávét tejjel", "Fehérjepuding:400 | Kész szendvics, sonkás:150 | Kávé tejjel:150")
        eq("rizst csirkemellel és uborkával", "Fehér rizs, főtt:200 | Csirkemell, grillezett:150 | Kígyóuborka:150")
        eq("tojást kenyeret sajtot", "Tojás, egész:55 | Fehér kenyér:50 | Trappista sajt:30")
        eq("banánt, almát meg egy marék mandulát", "Banán:120 | Alma:180 | Mandula:30")
    }

    @Test fun `mennyisegek es mertekegysegek`() {
        eq("20 dkg túrót és 2 dl tejet", "Túró, félzsíros:200 | Tej 1,5%:200")
        eq("150g csirkemellet, 15 deka rizst", "Csirkemell, grillezett:150 | Fehér rizs, főtt:150")
        eq("húsz deka csirkemellet és százötven gramm rizst", "Csirkemell, grillezett:200 | Fehér rizs, főtt:150")
        eq("két és fél deci tejet", "Tej 1,5%:250"); eq("fél liter kefirt", "Kefir 2,5%:500"); eq("másfél adag túrót", "Túró, félzsíros:375")
        eq("három tojást", "Tojás, egész:165"); eq("két szelet kenyeret három szelet sajttal", "Fehér kenyér:100 | Trappista sajt:45")
        eq("két evőkanál mogyoróvajat", "Mogyoróvaj:40"); eq("egy tányér gulyáslevest", "Gulyásleves:400"); eq("egy pohár vizet", "Víz:250"); eq("túrót 20 dekát, banánt", "Túró, félzsíros:200 | Banán:120")
        eq("kétszázötven gramm görög joghurtot", "Görög joghurt 10%:250"); eq("50 gramm zabpelyhet", "Zabpehely:50")
        eq("egy konzerv tonhalat", "Tonhal sós lében, lecsöpögtetve:130")
    }

    @Test fun `becsles jelolve`() {
        val a = p("túrót és 200 g rizst").parts; assertTrue(a[0].guessAmount); assertFalse(a[1].guessAmount); assertFalse(a[1].guessFood)
        assertTrue(p("körülbelül 200 g rizst").parts.single().guessAmount); assertTrue(p("pár szem mandulát").parts.single().guessAmount)
        assertTrue(p("két szelet csirkemellsonkás szendvicset").parts.single().guessFood)
    }

    @Test fun `semmi nem vesz el`() {
        val a = p("ettem két burritót és egy banánt").parts; assertEquals(listOf("burritót", "banánt"), a.map { it.name }); assertNull(a[0].food); assertEquals(200.0, a[0].grams, 0.0)
        val b = p("ettem egy pilos protein pudingot").parts.single(); assertEquals("pilos protein pudingot", b.name); assertTrue(b.guessFood)
        val c = p("nem ettem kenyeret, csak két tojást").parts; assertTrue(c[0].unclear); assertEquals(110.0, c[1].grams, 0.0)
        assertTrue(p("").parts.isEmpty()); assertTrue(p("ettem").parts.isEmpty())
        assertEquals(listOf("burritó", "fitt csoda", "melegszendvics", "tortellini", "burrito"), listOf("burritót", "fitt csodát", "melegszendvicset", "tortellinit", "burrito").map(MealTalk::plain))
        assertTrue(p("ettem kétszáz grammot").parts.single().unclear)
    }

    @Test fun `etkezesek`() {
        val a = p("reggelire két tojást és kenyeret, ebédre gulyáslevest").parts; assertEquals(listOf("breakfast", "breakfast", "lunch"), a.map { it.slot })
        assertEquals("breakfast", p("ettem a szokásos reggelimet").usual.single().first); assertEquals("", p("a szokásosat ettem").usual.single().first)
        val b = p("a szokásos reggelim és egy banán"); assertEquals(1, b.usual.size); assertEquals("breakfast", b.parts.single().slot)
        assertEquals(-1, p("tegnap vacsorára pizzát ettem").day)
    }

    @Test fun `sajat markas termek es tanult nev`() {
        val own = MealFood("pilos", "High Protein Pudding (Pilos)", 200.0, "1 pohár", "bolti termék", own = true)
        assertEquals("pilos", p("ettem két pilos pudingot", foods + own).parts.single().food)
        assertEquals("pilos", p("egy pilos high protein pudding", foods + own).parts.single().food)
        assertEquals("a gyakran evett termék az alapértelmezett", "pilos", p("két protein pudingot", foods + MealFood("pilos", "High Protein Pudding (Pilos)", 200.0, "1 pohár", used = 6, own = true)).parts.single().food)
        val id = foods.first { it.name == "Skyr natúr" }.id; assertEquals(id, p("egy doboz izlandi csodát", learned = mapOf("izlandi csoda" to id)).parts.single().food)
    }
}
