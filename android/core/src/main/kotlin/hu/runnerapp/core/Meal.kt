package hu.runnerapp.core

import java.text.Normalizer
import kotlin.math.abs

/** Egy választható étel az értelmezőnek. label: a szokásos adag neve („2 szelet”), portion: a tömege. used: hányszor naplózták mostanában. */
class MealFood(val id: String, val name: String, val portion: Double, val label: String? = null, val category: String = "", val used: Int = 0, val own: Boolean = false)

/** Egy felismert vagy fel nem ismert tétel. */
data class MealPart(
    /** Ahogy elhangzott, mennyiséggel együtt. */ val said: String,
    /** Csak az étel neve, ahogy elhangzott. */ val name: String,
    /** null: ezt az ételt nem ismerjük. */ val food: String?, val grams: Double,
    /** A mennyiség olvasva: „2 × 200 g”, „1 szelet”. */ val amount: String,
    /** A mennyiség nem hangzott el pontosan. */ val guessAmount: Boolean = false,
    /** Az étel csak hasonló ahhoz, ami elhangzott. */ val guessFood: Boolean = false,
    val slot: String? = null,
    /** Nem étel, hanem értelmezhetetlen szöveg: magától semmi nem lesz belőle. */ val unclear: Boolean = false,
)

/** slots: a kimondott étkezések, usual: „a szokásos reggelim” hivatkozások (étkezés kódja; "" ha nem mondta, melyik), day: 0 ma, -1 tegnap. */
data class Meal(val parts: List<MealPart>, val usual: List<Pair<String, String>> = emptyList(), val day: Int = 0)

/** Kimondott magyar mondatból ételek és mennyiségek. Szabályokkal, internet nélkül; amit nem ért, azt is visszaadja. */
object MealTalk {
    /** Kis betű, ékezet és kettőzött betű nélkül: a „pudding” és a „puding” ugyanaz. */
    fun key(s: String) = Normalizer.normalize(s.lowercase(), Normalizer.Form.NFD).replace(Regex("\\p{M}"), "").replace(Regex("([a-z])\\1+"), "$1")

    private val WORD = Regex("\\d+(?:[.,]\\d+)?|[\\p{L}]+(?:-[\\p{L}]+)*|%|[,;.!?]")
    private val UNIT_G = mapOf("g" to 1.0, "gr" to 1.0, "gram" to 1.0, "dkg" to 10.0, "dk" to 10.0, "deka" to 10.0, "dekagram" to 10.0, "kg" to 1000.0, "kilo" to 1000.0, "kilogram" to 1000.0,
        "ml" to 1.0, "mili" to 1.0, "mililiter" to 1.0, "cl" to 10.0, "centi" to 10.0, "centiliter" to 10.0, "dl" to 100.0, "deci" to 100.0, "deciliter" to 100.0, "l" to 1000.0, "liter" to 1000.0)
    private val READ = mapOf("gr" to "g", "gram" to "g", "dk" to "dkg", "deka" to "dkg", "dekagram" to "dkg", "kilo" to "kg", "kilogram" to "kg", "mili" to "ml", "mililiter" to "ml", "centi" to "cl", "centiliter" to "cl", "deci" to "dl", "deciliter" to "dl", "liter" to "l")
    /** Háztartási mértékek: név, becsült gramm; null: az étel saját adagja. */
    private val UNIT_H: Map<String, Pair<String, Double?>> = mapOf("szelet" to ("szelet" to null), "darab" to ("darab" to null), "db" to ("darab" to null), "adag" to ("adag" to null), "doboz" to ("doboz" to null), "konzerv" to ("konzerv" to null),
        "zacsko" to ("zacskó" to null), "csomag" to ("csomag" to null), "tasak" to ("tasak" to null), "uveg" to ("üveg" to null), "gomboc" to ("gombóc" to null), "karika" to ("karika" to 6.0), "gerezd" to ("gerezd" to 5.0), "szem" to ("szem" to null), "falat" to ("falat" to 15.0),
        "evokanal" to ("evőkanál" to 15.0), "kanal" to ("kanál" to 15.0), "teaskanal" to ("teáskanál" to 5.0), "kaveskanal" to ("kávéskanál" to 3.0), "merokanal" to ("adagolókanál" to 30.0), "adagolokanal" to ("adagolókanál" to 30.0),
        "tanyer" to ("tányér" to 350.0), "tal" to ("tál" to 400.0), "talka" to ("tálka" to 200.0), "pohar" to ("pohár" to 200.0), "bogre" to ("bögre" to 250.0), "csesze" to ("csésze" to 200.0), "marek" to ("marék" to 30.0), "tabla" to ("tábla" to 100.0), "kocka" to ("kocka" to 5.0))
    /** Ezek az adag nevében rövidítve állnak. */ private val SHORT = mapOf("ek" to "evokanal", "tk" to "teaskanal")
    private val VAGUE = mapOf("par" to 2.0, "nehany" to 3.0, "tobb" to 3.0)
    private val HUNDRED = Regex("^(ket|ketto|harom|negy|ot|hat|het|nyolc|kilenc)?szaz(.*)$")
    private val DIGIT = mapOf("ket" to 2, "ketto" to 2, "harom" to 3, "negy" to 4, "ot" to 5, "hat" to 6, "het" to 7, "nyolc" to 8, "kilenc" to 9)
    private val NUMS = Assistant.NUM.entries.associate { key(it.key) to it.value.toDouble() }

    private val STOP = setOf("ettem", "ittam", "megettem", "megittam", "megetem", "etem", "itam", "eszem", "iszom", "fogyasztottam", "a", "az", "azt", "ezt", "volt", "voltak", "meg", "es", "is", "hozza", "melle", "ra", "aztan", "utana", "majd", "vegul", "elotte", "kozben", "plusz", "valamint", "illetve", "tovaba",
        "ma", "mai", "reggel", "delben", "este", "delelott", "delutan", "most", "epp", "eppen", "mar", "kb", "korulbelul", "nagyjabol", "olyan", "kis", "kicsi", "nagy", "egeszen", "ilyen", "finom", "valami", "hogy", "szerintem", "ugy", "kerlek", "ird", "irj", "jegyezd", "naplozd", "rogzitsd", "be", "fel", "nekem", "akkor", "de", "csak",
        "szoval", "na", "hat", "jo", "en", "mit", "ebol", "vele", "evett", "ete", "bele", "benne", "rajta", "kivul", "ezen", "egyebkent", "osszesen", "egyszer", "naplo", "naploba", "legyen", "kerek", "hey", "figyelsz").map(::key).toSet()
    private val BREAK = setOf("es", "meg", "aztan", "utana", "majd", "plusz", "valamint", "ittam", "ettem", "megettem", "megittam", "illetve", "melle", "hozza").map(::key).toSet()
    private val ABOUT = setOf("kb", "korulbelul", "nagyjabol", "kis", "kicsi", "nagy", "olyan", "ugy").map(::key).toSet()
    private val SLOTS = listOf("reggeli" to "breakfast", "tizorai" to "snack1", "ebed" to "lunch", "uzsona" to "snack2", "vacsora" to "dinner").map { (a, b) -> key(a) to b }
    private val SLOT_END = setOf("", "t", "re", "ra", "hez", "hoz", "nel", "nal", "m", "met", "mat", "mre", "mra", "et", "em", "emre", "emet", "kor", "je", "ja")
    private val ODD = mapOf("pelyhet" to "pehely", "pelyhel" to "pehely", "epret" to "eper", "epre" to "eper", "cukrot" to "cukor", "retket" to "retek", "levet" to "le", "tejjel" to "tej", "sot" to "so", "husal" to "hus", "kave" to "kave", "vizet" to "viz", "vizel" to "viz", "barackot" to "barack", "combot" to "comb", "tojasbol" to "tojas")

    /** Köznyelvi név → a beépített étel neve. Csak akkor számít, ha az illető nem mást szokott ezen érteni. */
    private val ALIAS: Map<String, String> = mapOf("protein puding" to "Fehérjepuding", "proteines puding" to "Fehérjepuding", "fehérje puding" to "Fehérjepuding", "fehérjés puding" to "Fehérjepuding", "high protein puding" to "Fehérjepuding", "puding" to "Fehérjepuding",
        "instant leves" to "Instant leves, elkészítve", "zacskós leves" to "Instant leves, elkészítve", "leves" to "Húsleves tésztával", "húsleves" to "Húsleves tésztával", "csirkemell" to "Csirkemell, grillezett", "csirke mell" to "Csirkemell, grillezett", "csirke" to "Csirkemell, grillezett", "sült csirke" to "Csirkecomb bőrrel, sült",
        "csirkecomb" to "Csirkecomb bőrrel, sült", "csirkemell sonka" to "Csirkemell sonka", "sonka" to "Gépsonka", "sonkás szendvics" to "Kész szendvics, sonkás", "szendvics" to "Kész szendvics, sonkás", "csirkés szendvics" to "Csirkés szendvics", "kávé" to "Kávé, fekete", "feketekávé" to "Kávé, fekete", "eszpresszó" to "Kávé, fekete", "presszókávé" to "Kávé, fekete",
        "kávé tejjel" to "Kávé tejjel", "tejeskávé" to "Kávé tejjel", "tejes kávé" to "Kávé tejjel", "latte" to "Latte macchiato", "kapucsínó" to "Cappuccino", "tej" to "Tej 1,5%", "sajt" to "Trappista sajt", "túró" to "Túró, félzsíros", "görög joghurt" to "Görög joghurt 10%", "joghurt" to "Natúr joghurt 3%", "kefir" to "Kefir 2,5%", "tejföl" to "Tejföl 12%",
        "tonhal" to "Tonhal sós lében, lecsöpögtetve", "tojás" to "Tojás, egész", "főtt tojás" to "Főtt tojás", "rántotta" to "Tojásrántotta zsiradékkal", "tojásrántotta" to "Tojásrántotta zsiradékkal", "zabkása" to "Zabpehely", "zab" to "Zabpehely", "rizs" to "Fehér rizs, főtt", "kenyér" to "Fehér kenyér", "barna kenyér" to "Félbarna kenyér", "pirítós" to "Pirítós (toast) kenyér",
        "toast" to "Pirítós (toast) kenyér", "krumpli" to "Burgonya, főtt", "burgonya" to "Burgonya, főtt", "főtt krumpli" to "Burgonya, főtt", "édesburgonya" to "Édesburgonya, nyers", "édeskrumpli" to "Édesburgonya, nyers", "hasábburgonya" to "Sült krumpli", "tészta" to "Tészta, főtt", "spagetti" to "Tészta, főtt", "bolognai" to "Bolognai spagetti", "paprika" to "Paprika, TV",
        "uborka" to "Kígyóuborka", "saláta" to "Fejes saláta", "hagyma" to "Vöröshagyma", "borsó" to "Zöldborsó, mirelit", "kukorica" to "Csemegekukorica, konzerv", "bab" to "Vörösbab, konzerv", "lencse" to "Lencse, főtt", "csoki" to "Tejcsokoládé", "csokoládé" to "Tejcsokoládé", "étcsoki" to "Étcsokoládé 70%", "fagyi" to "Vaníliafagylalt", "fagylalt" to "Vaníliafagylalt", "keksz" to "Háztartási keksz",
        "kóla" to "Cola", "kóla zéró" to "Cola zero", "zéró kóla" to "Cola zero", "cukormentes kóla" to "Cola zero", "sör" to "Világos sör 5%", "bor" to "Száraz vörösbor", "pálinka" to "Pálinka 40%", "narancslé" to "Narancslé 100%", "almalé" to "Almalé 100%", "rostos" to "Narancslé 100%", "víz" to "Víz", "ásványvíz" to "Víz", "tea" to "Tea, cukor nélkül", "fehérjepor" to "Tejsavófehérje por",
        "protein por" to "Tejsavófehérje por", "protein" to "Tejsavófehérje por", "fehérje" to "Tejsavófehérje por", "protein szelet" to "Fehérjeszelet", "protein turmix" to "Tejsavófehérje por", "proteinszelet" to "Fehérjeszelet", "nutella" to "Mogyorókrém", "müzli" to "Müzli, natúr", "müzliszelet" to "Müzliszelet", "palacsinta" to "Palacsinta, natúr", "pizza" to "Pizza, margherita", "sonkás pizza" to "Pizza, sonkás",
        "gyros" to "Gyros pitában", "gyros tál" to "Gyros tál", "lángos" to "Lángos, natúr", "sajtos tejfölös lángos" to "Lángos, sajtos-tejfölös", "bejgli" to "Diós bejgli", "chips" to "Burgonyachips", "mogyoró" to "Földimogyoró, pörkölt sós", "szalámi" to "Téliszalámi", "kolbász" to "Csabai kolbász", "virsli" to "Virsli, baromfi", "hal" to "Tőkehal, nyers", "lazac" to "Lazacfilé, nyers",
        "pörkölt" to "Sertéspörkölt", "rántott hús" to "Rántott sertéshús", "rántott csirke" to "Rántott csirkemell", "paprikás csirke" to "Csirkepaprikás tejföllel", "csirkepaprikás" to "Csirkepaprikás tejföllel", "töltött paprika" to "Töltött paprika szósszal", "spenót" to "Spenótfőzelék", "főzelék" to "Finomfőzelék", "bableves" to "Jókai bableves", "gombóc" to "Túrógombóc", "olaj" to "Napraforgóolaj",
        "lekváros kenyér" to "Lekvár", "banán" to "Banán", "gumi cukor" to "Gumicukor", "energia ital" to "Energiaital", "fehér rizs" to "Fehér rizs, főtt", "barna rizs" to "Barna rizs, nyers", "sushi" to "Sushi, maki", "nuggets" to "Csirkefalatok (nugget)", "big mac" to "Dupla húsos szendvics (Big Mac jellegű)", "bigmac" to "Dupla húsos szendvics (Big Mac jellegű)")

    /** Egy szó lehetséges szótövei: tárgyeset, -val/-vel, többes szám nélkül. */
    fun stems(word: String): Set<String> {
        val w = key(word); val out = linkedSetOf(w); ODD.forEach { (k, v) -> if (w == k || k.length > 4 && w.endsWith(k)) out += w.dropLast(k.length) + v }
        fun cut(vararg ends: String) = ends.forEach { e -> if (w.length - e.length >= 2 && w.endsWith(e)) out += w.dropLast(e.length) }
        cut("t", "ot", "et", "at", "k", "ok", "ek", "ak", "kat", "ket", "okat", "eket", "akat", "val", "vel")
        // -val/-vel hasonulva: „sonkával”, „sajttal”, „tejjel”; a kettőzött betűt a kulcs már összevonta
        if (w.length >= 4 && (w.endsWith("al") || w.endsWith("el"))) out += w.dropLast(2)
        return out
    }

    /** Egy ételnév összes alakja, ahogy legközelebb is felismerjük. */
    fun forms(name: String): Set<String> { val w = Regex("[\\p{L}]+|\\d+").findAll(name).map { it.value }.toList(); return if (w.isEmpty()) emptySet() else stems(w.last()).map { (w.dropLast(1).map(::key) + it).joinToString(" ") }.toSet() }

    /** Új étel neve tárgyrag nélkül: „két burritót” → „burritó”. */
    fun plain(name: String): String {
        val w = name.substringAfterLast(' '); if (w.length < 4 || !w.endsWith("t") || w.dropLast(1).last() !in "aeoöuüiáéóőúűí") return name
        val b = w.dropLast(1)
        val out = when (b.last()) { 'á' -> b.dropLast(1) + "a"; 'é' -> b.dropLast(1) + "e"; 'e', 'o', 'ö', 'a' -> if (b.length > 4) b.dropLast(1) else return name; else -> b }
        return name.dropLast(w.length) + out
    }

    private class Tok(val raw: String, val key: String, val stems: Set<String>, val sep: Boolean)
    private class Name(val food: MealFood, val main: List<String>, val all: List<String>) { val joined = main.joinToString("").let(::key); val whole = all.joinToString("").let(::key) }

    private fun names(foods: List<MealFood>) = foods.map { f ->
        fun words(s: String) = Regex("[\\p{L}]+|\\d+").findAll(s).map { key(it.value) }.toList()
        val m = words(f.name.substringBefore(',').replace(Regex("\\([^)]*\\)|\\d+([.,]\\d+)?\\s*%"), " ")); Name(f, m.ifEmpty { words(f.name) }, words(f.name))
    }

    private class Hit(val food: MealFood, val score: Double)

    /** learned: korábbi javításokból tanult nevek (kulcs → étel azonosítója). slotNow: ha nem hangzott el étkezés. */
    fun parse(text: String, foods: List<MealFood>, learned: Map<String, String> = emptyMap()): Meal {
        val names = names(foods); val byId = foods.associateBy { it.id }; val alias = ALIAS.entries.mapNotNull { (k, v) -> foods.firstOrNull { it.name == v }?.let { key(k) to it } }.toMap()
        // „két protein pudingot” – szám és mértékegység közé nem kell szóköz: „150g”
        val toks = WORD.findAll(text.replace(Regex("(\\d)(?=\\p{L})"), "$1 ").replace(Regex("(\\d)-(?=\\p{L})"), "$1 ")).map { m -> val s = m.value; val p = s.length == 1 && s[0] in ",;.!?"; Tok(s, key(s), if (p) emptySet() else stems(s), p) }.toList()

        fun phrase(i: Int, n: Int): Hit? {
            val q = toks.subList(i, i + n); val last = q.last()
            val forms = last.stems.map { l -> (q.dropLast(1).map { it.key } + l).joinToString(" ") }
            forms.firstNotNullOfOrNull { learned[it]?.let(byId::get) }?.let { return Hit(it, 3.0) }
            // a saját, sokszor naplózott étel előbbre való, mint a beépített alapértelmezés
            val best = names.mapNotNull { x ->
                val joined = forms.any { f -> f.replace(" ", "").let(::key).let { it == x.joined || it == x.whole } }
                var sum = 0.0; val hit = HashSet<String>()
                for (t in q) {
                    val e = x.all.filter { a -> a in t.stems }; if (e.isNotEmpty()) { sum += 1.0; hit += e; continue }
                    // összetett szavak: „csirkemellsonkás” ↔ „sonkás”, „joghurt” ↔ „gyümölcsjoghurt”
                    val p = x.all.filter { a -> t.stems.any { s -> s.length >= 4 && a.length >= 4 && (a.endsWith(s) || s.endsWith(a)) } }; if (p.isEmpty()) { if (!joined) return@mapNotNull null } else { sum += 0.6; hit += p }
                }
                val raw = if ("nyers" in x.all && q.none { "nyers" in it.stems }) 0.15 else 0.0
                val head = if (x.main.last() in last.stems) 0.25 else 0.0
                val s = (if (joined) 1.6 else 0.5 * sum / n + 0.35 * hit.count { it in x.main } / x.main.size + head) - raw + 0.2 * minOf(x.food.used, 4) + (if (x.food.own) 0.1 else 0.0)
                if (joined || sum / n >= 0.6) Hit(x.food, s) else null
            }.maxWithOrNull(compareBy({ it.score }, { -it.food.name.length }))
            val known = forms.firstNotNullOfOrNull { alias[it] ?: alias[it.replace(" ", "")] }?.let { Hit(it, 1.65 + 0.2 * minOf(it.used, 4)) }
            return listOfNotNull(best, known).maxByOrNull { it.score }
        }

        val parts = mutableListOf<MealPart>(); val usual = mutableListOf<Pair<String, String>>(); var slot: String? = null; var day = 0
        var i = 0; var extra = mutableListOf<Tok>(); var about = false
        var qty: Double? = null; var unit: String? = null; var vague = false; val qtyRaw = mutableListOf<String>()
        fun clear() { qty = null; unit = null; vague = false; qtyRaw.clear(); extra = mutableListOf(); about = false }

        /** Ami étel nélkül maradt: nem vész el, külön sorban jelenik meg. */
        fun flush() {
            val said = (qtyRaw + extra.map { it.raw }).joinToString(" ")
            if (extra.isNotEmpty()) {
                val name = extra.joinToString(" ") { it.raw }; val g = grams(qty, unit, null)
                parts += MealPart(said, name, null, g.first, g.second, g.third || about, true, slot)
            } else if (qtyRaw.isNotEmpty() && !(qtyRaw.size == 1 && key(qtyRaw[0]) == "egy")) parts += MealPart(said, said, null, 0.0, "", slot = slot, unclear = true)
            clear()
        }

        while (i < toks.size) {
            val t = toks[i]
            if (t.sep) { flush(); i++; continue }
            if (t.key == "tegnap" || t.key == "tegnapi") { day = -1; i++; continue }
            // a tagadott rész nem kerül a naplóba, de látszik
            if (t.key == "nem" || t.key == "sem") { flush(); val j = (i until toks.size).firstOrNull { toks[it].sep || it > i && toks[it].key in setOf("de", "hanem", "viszont", "csak") } ?: toks.size; val s = toks.subList(i, j).joinToString(" ") { it.raw }; parts += MealPart(s, s, null, 0.0, "", slot = slot, unclear = true); i = j; continue }
            if (t.key.startsWith("szokasos") || t.key == "ugyanaz" || t.key == "ugyanazt") {
                flush(); val j = (i + 1..minOf(i + 3, toks.size - 1)).firstOrNull { slotOf(toks[it].key) != null }
                val s = j?.let { slotOf(toks[it].key) } ?: slot.orEmpty(); val end = j ?: i
                usual += s to toks.subList(i, end + 1).joinToString(" ") { it.raw }; if (s.isNotEmpty()) slot = s; i = end + 1; continue
            }
            slotOf(t.key)?.let { s -> flush(); slot = s; i++; null } ?: if (slotOf(t.key) != null) continue else Unit
            // mennyiség
            val num = number(toks.map { it.key }, i)
            if (num != null) {
                val isFood = num.first == 1.0 && t.key == "egy"
                if (qty != null && unit == null && !isFood && extra.isEmpty()) flush() else if (extra.isNotEmpty() || qty != null && !isFood) flush()
                qty = num.first; vague = num.third; (i until num.second).forEach { qtyRaw += toks[it].raw }; i = num.second
                val u = toks.getOrNull(i)?.takeIf { !it.sep }?.let { x -> x.stems.firstOrNull { it in UNIT_G || it in UNIT_H } }
                // „két gombóc fagyi” mérték, „két túrógombóc” étel; a mérték után jönnie kell az ételnek, vagy előtte volt
                if (u != null) { unit = u; qtyRaw += toks[i].raw; i++ }
                continue
            }
            if (extra.isEmpty() && qty == null) t.stems.firstOrNull { it in UNIT_H && it !in setOf("gomboc", "tal", "csomag", "kocka", "szem") }?.takeIf { i + 1 < toks.size && !toks[i + 1].sep && phrase(i, 1) == null }?.let { u -> qty = 1.0; unit = u; qtyRaw += t.raw; i++ } ?: Unit
            if (i < toks.size && toks[i] !== t) continue
            // a leghosszabb, legjobban illő ételnév
            var hit: Hit? = null; var len = 0
            for (n in minOf(5, toks.size - i) downTo 1) {
                val seg = toks.subList(i, i + n)
                if (seg.any { it.sep } || seg.drop(1).any { it.key in BREAK || number(listOf(it.key), 0) != null || slotOf(it.key) != null } || seg[0].key in STOP) continue
                val h = phrase(i, n) ?: continue
                // hosszabb név csak akkor nyer, ha tényleg egy étel: „rizs csirkével” kettő
                if (hit == null || h.score > hit!!.score + 0.3) { hit = h; len = n }
            }
            val h = hit
            if (h != null && !(t.key.endsWith("bol") && t.key !in names.flatMap { it.all })) {
                val seg = toks.subList(i, i + len); val f = h.food; val a = grams(qty, unit, f); val name = (extra + seg).joinToString(" ") { it.raw }
                val before = extra.isNotEmpty()
                // a „tejjel” önmagában kevés tej, nem egy pohár
                val little = qty == null && !before && parts.isNotEmpty() && (seg.last().key.endsWith("el") || seg.last().key.endsWith("al")) && seg.last().stems.size > 1 && f.category in setOf("tejtermék", "szósz és fűszer", "olaj és zsiradék") && seg.last().key !in f.name.let(::key)
                val g = if (little) minOf(30.0, f.portion) else a.first
                parts += MealPart((qtyRaw + extra.map { it.raw } + seg.map { it.raw }).joinToString(" "), name, f.id, g, if (little) "egy kevés" else a.second, a.third || vague || about || little, before || h.score < 0.85, slot)
                i += len
                // „túrót 20 dekát”: a mennyiség az étel után is állhat
                if (qty == null) {
                    val n2 = if (i < toks.size && !toks[i].sep) number(toks.map { it.key }, i) else null
                    val u2 = n2?.let { x -> toks.getOrNull(x.second)?.stems?.firstOrNull { it in UNIT_G || it in UNIT_H } }
                    val after = n2?.let { x -> toks.getOrNull(x.second + 1) }
                    if (n2 != null && u2 != null && (after == null || after.sep || after.key in BREAK)) { val b = grams(n2.first, u2, f); val p = parts.removeAt(parts.size - 1); parts += p.copy(said = p.said + " " + toks.subList(i, n2.second + 1).joinToString(" ") { it.raw }, grams = b.first, amount = b.second, guessAmount = b.third || n2.third || about); i = n2.second + 1 }
                }
                clear(); continue
            }
            if (t.key in ABOUT) about = true
            if (t.key in STOP) { if (t.key in BREAK) flush(); i++; continue }
            extra += t; i++
        }
        flush()
        return Meal(parts, usual, day)
    }

    fun slotOf(w: String): String? = SLOTS.firstOrNull { (k, _) -> w.startsWith(k.dropLast(1)) && (w.startsWith(k) && w.drop(k.length) in SLOT_END) }?.second

    /** (szám, a következő szó helye, csak nagyjából-e) */
    private fun number(w: List<String>, i: Int): Triple<Double, Int, Boolean>? {
        val a = one(w[i]) ?: return VAGUE[w[i]]?.let { Triple(it, i + 1, true) }
        // „két és fél”, „2 és fél”
        if (w.getOrNull(i + 1) == "es" && w.getOrNull(i + 2) in setOf("fel", "negyed", "haromnegyed")) return Triple(a + one(w[i + 2])!!, i + 3, false)
        return Triple(a, i + 1, false)
    }

    private fun one(w: String): Double? = w.replace(',', '.').toDoubleOrNull() ?: when (w) { "fel" -> 0.5; "masfel" -> 1.5; "negyed" -> 0.25; "haromnegyed" -> 0.75; "dupla" -> 2.0; "ezer" -> 1000.0; else -> null }
        ?: NUMS[w] ?: HUNDRED.find(w)?.let { m -> val r = m.groupValues[2]; val rest = if (r.isEmpty()) 0.0 else NUMS[r] ?: return null; (DIGIT[m.groupValues[1]] ?: 1) * 100 + rest }

    /** Egy adag-név darabjai: „3 szelet” → (3, szelet). */
    private fun label(s: String?): Pair<Double, String>? = s?.let { Regex("^([\\d,./]+|fél)?\\s*(.+)$").find(it.trim()) }?.let { m ->
        val n = m.groupValues[1]; val x = when { n.isEmpty() -> 1.0; n == "fél" -> 0.5; '/' in n -> n.split('/').let { (it[0].toDoubleOrNull() ?: 1.0) / (it[1].toDoubleOrNull() ?: 1.0) }; else -> n.replace(',', '.').toDoubleOrNull() ?: 1.0 }
        x to key(m.groupValues[2])
    }

    private fun n(x: Double) = if (abs(x - Math.rint(x)) < 1e-9) x.toLong().toString() else x.toString().replace('.', ',')

    /** (gramm, olvasva, becslés-e) */
    fun grams(qty: Double?, unit: String?, f: MealFood?): Triple<Double, String, Boolean> {
        val q = qty ?: 1.0; val portion = f?.portion?.takeIf { it > 0 } ?: 100.0; val lab = label(f?.label)
        if (unit != null && unit in UNIT_G) return Triple(rnd(q * UNIT_G.getValue(unit), 1), "${n(q)} ${READ[unit] ?: unit}", false)
        if (unit != null) {
            val (name, std) = UNIT_H.getValue(unit)
            val own = lab?.takeIf { (_, l) -> l.split(' ', '.').any { w -> (SHORT[w] ?: w) == unit || unit == "kanal" && SHORT[w] == "evokanal" || unit == "darab" && w in setOf("darab", "tojas", "szelet", "gomboc") } || unit == "adag" }
            val per = if (own != null) (if (unit == "adag") portion else portion / own.first) else std ?: if (unit == "szelet") when (f?.category) { "gabona" -> 50.0; "felvágott" -> 15.0; "tejtermék" -> 20.0; "gyorsétterem", "bolti termék" -> 100.0; else -> portion } else portion
            return Triple(rnd(q * per, 1), "${n(q)} $name", own == null || f == null)
        }
        // darabszám mértékegység nélkül: az adag neve alapján egy darab, különben egy adag
        val one = lab?.takeIf { (k, l) -> k > 1 && l.split(' ')[0] in setOf("darab", "szelet", "szem", "karika", "fej", "gomboc", "rud", "szarny") }?.let { portion / it.first } ?: portion
        return if (qty == null) Triple(portion, f?.label ?: "1 adag", true) else Triple(rnd(q * one, 1), if (q == 1.0 && one == portion) f?.label ?: "1 adag" else "${n(q)} × ${n(rnd(one, 1))} g", f == null || q == 1.0 && one == portion && f.label == null)
    }
}
