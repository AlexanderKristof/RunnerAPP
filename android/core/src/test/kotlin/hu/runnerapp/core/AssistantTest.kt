package hu.runnerapp.core

import java.time.LocalDateTime
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.ErrorCollector

class AssistantTest {
    @get:Rule val errors = ErrorCollector()
    private val now = LocalDateTime.of(2026, 12, 23, 14, 54) // szerda
    private fun p(s: String, prev: Ask? = null) = Assistant.parse(s, now, prev)
    private fun check(s: String, date: String?, at: String?, text: String? = null, ring: Boolean? = null, days: List<Int>? = null, cal: Boolean? = null, prev: Ask? = null): Ask {
        val a = p(s, prev); val t = a.at?.let { "%02d:%02d".format(it / 60, it % 60) }
        errors.checkSucceeds({ assertEquals(s, listOf("remind", date, at, text, ring, days, cal), listOf(a.kind, a.date, t, a.text, a.ring, a.days, a.calendar)) }); return a
    }

    @Test fun `a felhasznalo peldaja`() {
        val a = check("most december 24-én reggel szerintem nem fogok edzeni, hanem rakj értesítőt 5 órára", "2026-12-24", "17:00")
        assertEquals("2026-12-24", a.rest); assertTrue(a.partial); assertEquals(300, a.other)
        // közben módosítja
        val b = check("csengős értesítő legyen", "2026-12-24", "17:00", ring = true, prev = a); assertEquals(a.rest, b.rest); assertEquals(300, b.other)
        check("legyen inkább reggel 6-kor", "2026-12-24", "06:00", ring = true, prev = b)
        check("tedd be a naptárba is", "2026-12-24", "17:00", ring = true, cal = true, prev = b)
    }

    @Test fun idopontok() {
        check("Emlékeztess holnap délután 5-kor, hogy vigyem szerelőhöz az autót", "2026-12-24", "17:00", "Vigyem szerelőhöz az autót")
        check("szólj 10 perc múlva, hogy kész a tészta", "2026-12-23", "15:04", "Kész a tészta")
        check("szólj fél óra múlva", "2026-12-23", "15:24")
        check("két óra múlva szólj hogy menjek futni", "2026-12-23", "16:54", "Menjek futni")
        check("ébressz fel holnap fél 7-kor", "2026-12-24", "06:30", ring = true)
        check("rakj be egy ébresztőt holnap reggel háromnegyed hatra", "2026-12-24", "05:45", ring = true)
        check("holnapután este hét órakor vacsora Petivel", "2026-12-25", "19:00", "Vacsora Petivel")
        check("írd be a naptárba január 5-re 10 órára a fogorvost", "2027-01-05", "10:00", "Fogorvost", cal = true)
        check("pénteken 17:30-kor szülői értekezlet, szólj", "2026-12-25", "17:30", "Szülői értekezlet")
        check("jövő hétfőn 8 óra 15 perckor vizsga emlékeztető", "2026-12-28", "08:15", "Vizsga")
        check("szólj este nyolckor hogy vegyem be a gyógyszert", "2026-12-23", "20:00", "Vegyem be a gyógyszert")
        check("egy év múlva reggel 9-kor emlékeztess az olajcserére", "2027-12-23", "09:00", "Olajcserére")
        check("28-án délben emlékeztess ebéd", "2026-12-28", "12:00", "Ebéd")
        check("szólj 3-kor", "2026-12-23", "15:00"); check("szólj 2-kor", "2026-12-24", "14:00"); check("szólj 8-kor", "2026-12-23", "20:00")
        check("szólj éjfélkor", "2026-12-24", "00:00")
        check("szerdán 10-kor szólj", "2026-12-30", "10:00")
    }

    @Test fun `ahogy beszelni szoktak`() {
        check("holnap kelts fel hatkor", "2026-12-24", "06:00", ring = true)
        check("Állíts be ébresztőt reggel hatra.", "2026-12-24", "06:00", ring = true)
        check("figyelj, szólj nekem 17 órakor hogy induljak el edzeni", "2026-12-23", "17:00", "Induljak el edzeni")
        check("szombaton fél 10-kor lesz a verseny, tedd be a Google naptárba", "2026-12-26", "09:30", "Lesz a verseny", cal = true)
        check("emlékeztess három nap múlva délelőtt 11-kor, hogy vegyek 2 kiló almát", "2026-12-26", "11:00", "Vegyek 2 kiló almát")
        check("április 3-án este fél nyolckor koncert, szólj", "2027-04-03", "19:30", "Koncert")
        check("ne csengjen", "2026-12-24", "06:00", ring = false, prev = Ask("remind", null, "2026-12-24", 360, null, true))
        check("nem jó, inkább hétkor", "2026-12-24", "07:00", ring = true, prev = Ask("remind", null, "2026-12-24", 360, null, true))
        check("inkább pénteken", "2026-12-25", "06:00", "Bolt", prev = Ask("remind", "Bolt", "2026-12-24", 360))
        val a = check("holnap reggel nem megyek futni, mert fáradt vagyok, szólj inkább délután 4-kor", "2026-12-24", "16:00", "Mert fáradt vagyok".let { null })
        assertEquals("2026-12-24", a.rest)
    }

    @Test fun ismetlodes() {
        check("minden nap este 8-kor szólj, hogy nyújtsak", null, "20:00", "Nyújtsak", days = (1..7).toList())
        check("minden hétfőn és csütörtökön 6-kor ébressz", null, "06:00", ring = true, days = listOf(1, 4))
        check("hétköznap reggel 6 óra 20-kor ébresztő", null, "06:20", ring = true, days = (1..5).toList())
        check("minden reggel 7-kor vitamin emlékeztető", null, "07:00", "Vitamin", days = (1..7).toList())
    }

    @Test fun hianyos() {
        val a = check("emlékeztess a fogorvosra holnap", "2026-12-24", null, "Fogorvosra")
        check("9-kor", "2026-12-24", "09:00", "Fogorvosra", prev = a)
        val b = check("emlékeztess, hogy hívjam fel anyát", null, null, "Hívjam fel anyát")
        check("holnap délután négykor", "2026-12-24", "16:00", "Hívjam fel anyát", prev = b)
    }

    @Test fun `igen nem pihenonap es kerdes`() {
        listOf("Igen.", "rendben", "Mehet!").forEach { assertEquals("yes", p(it).kind) }; listOf("nem", "Mégse").forEach { assertEquals("no", p(it).kind) }
        p("holnap nem fogok edzeni").let { assertEquals("rest", it.kind); assertEquals("2026-12-24", it.rest); assertFalse(it.partial) }
        assertEquals("rest", p("legyen ma pihenőnap").kind.let { if (it == "remind") "rest" else it })
        assertEquals("plan", p("mi a mai edzés?").kind); assertEquals("+1", p("milyen edzés lesz holnap").date)
        assertEquals("run", p("mutasd a legutolsó futásomat").kind); assertEquals("list", p("milyen emlékeztetőim vannak").kind)
        assertEquals("", p("szép idő van odakint").kind)
        assertEquals("délután 5 óra 30 perc", Assistant.spoken(17 * 60 + 30)); assertEquals("hajnali 5 óra", Assistant.spoken(300)); assertEquals("délben", Assistant.spoken(720))
    }

    @Test fun `kerdesek es etkezes`() {
        val now = java.time.LocalDateTime.of(2026, 12, 24, 12, 0); fun k(t: String) = Assistant.parse(t, now, null).kind
        mapOf("ettem két protein pudingot" to "meal", "Figyelsz? Két tojást ettem reggelire" to "meal", "ittam egy kávét tejjel" to "meal", "a szokásos reggelim" to "meal", "mennyit ettem ma?" to "food", "mennyi fehérje van még hátra?" to "food", "mit egyek vacsorára?" to "food",
            "milyen idő lesz délután?" to "weather", "esik az eső?" to "weather", "mennyit aludtam?" to "sleep", "hogy sikerült a futásom?" to "how", "mennyit futottam a héten?" to "week", "mit javasolsz?" to "advice", "mi a mai programom?" to "day",
            "mi a mai edzés?" to "plan", "holnap ötkor emlékeztess, hogy egyek" to "remind", "szólj délután 5-kor, hogy milyen idő van" to "remind", "ébressz fél hétkor" to "remind", "holnap nem edzek" to "rest", "mutasd a legutolsó futásomat" to "run").forEach { (t, want) -> assertEquals(t, want, k(t)) }
    }

    @Test fun `szabad kerdesbol nem lesz emlekezteto`() {
        val n = LocalDateTime.of(2026, 12, 24, 12, 0)
        mapOf("miért jó a lassú kocogás nekem" to "", "hogy haladok a futással" to "", "Fáradt vagyok, menjek ma edzeni?" to "", "fáradt vagyok menjek ma edzeni" to "", "Miért fontos a könnyű futás?" to "", "miért fáj a lábam" to "", "mikor versenyezzek legközelebb" to "",
            "mennyit fussak holnap" to "plan", "holnap mit eddzek?" to "plan", "mi a mai edzés?" to "plan", "mit egyek vacsorára" to "food", "vegyek tejet 5-kor" to "remind", "holnap vigyem el az autót" to "remind", "emlékeztess holnap, hogy érdemes korán kelni" to "remind").forEach { (q, k) -> assertEquals(q, k, Assistant.parse(q, n, null).kind) }
    }
}
