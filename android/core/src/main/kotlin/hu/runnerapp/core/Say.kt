package hu.runnerapp.core

import kotlinx.serialization.Serializable

@Serializable data class Spoken(val words: String, val speak: List<String>)

/** Magyar szöveg kimondva: számok és rövidítések szavakkal, majd kiejtés (IPA) az Imre hangnak. Párja: say.py */
object Say {
    private val ONES = listOf("nulla", "egy", "kettő", "három", "négy", "öt", "hat", "hét", "nyolc", "kilenc")
    private val TENS = listOf("", "tizen", "huszon", "harminc", "negyven", "ötven", "hatvan", "hetven", "nyolcvan", "kilencven")
    private val ROUND = mapOf(10 to "tíz", 20 to "húsz")
    private val ORD = linkedMapOf("egy" to "egyedik", "kettő" to "kettedik", "három" to "harmadik", "négy" to "negyedik", "öt" to "ötödik", "hat" to "hatodik", "hét" to "hetedik", "nyolc" to "nyolcadik", "kilenc" to "kilencedik", "tíz" to "tizedik", "húsz" to "huszadik", "harminc" to "harmincadik")
    private val MONTHS = linkedMapOf("jan" to "január", "febr" to "február", "márc" to "március", "ápr" to "április", "máj" to "május", "jún" to "június", "júl" to "július", "aug" to "augusztus", "szept" to "szeptember", "okt" to "október", "nov" to "november", "dec" to "december")
    private val UNITS = linkedMapOf("km/h" to "kilométer per óra", "/km" to " kilométerenként", "km" to "kilométer", "kcal" to "kilokalória", "kg" to "kilogramm", "bpm" to "ütés per perc", "%" to "százalék", "°C" to "fok", "°" to "fok", "cm" to "centiméter", "mm" to "milliméter", "g" to "gramm", "m" to "méter", "mp" to "másodperc")
    private const val ABC = "a-zA-ZáéíóöőúüűÁÉÍÓÖŐÚÜŰ"
    private fun any(xs: Collection<String>) = xs.joinToString("|") { "[${it[0].uppercaseChar()}${it[0]}]${it.drop(1)}" }
    private val SHORT = any(MONTHS.keys)
    private val NAMES = any(MONTHS.values)

    fun number(n: Int): String {
        for ((unit, name) in listOf(1000 to "ezer", 100 to "száz")) if (n >= unit) {
            val k = n / unit; val r = n % unit
            return (if (k == 1) "" else number(k).replace("kettő", "két")) + name + (if (r == 0) "" else (if (unit == 1000) " " else "") + number(r))
        }
        return ROUND[n] ?: (TENS[n / 10] + if (n % 10 != 0 || n == 0) ONES[n % 10] else "")
    }

    fun ordinal(n: Int): String {
        if (n == 1) return "első"
        if (n == 2) return "második"
        val w = number(n)
        return ORD.keys.sortedByDescending { it.length }.firstOrNull { w.endsWith(it) }?.let { w.dropLast(it.length) + ORD[it] } ?: (w + "adik")
    }

    private fun String.sub(p: String, f: (List<String>) -> String) = Regex(p).replace(this) { f(it.groupValues) }
    private fun n(x: String) = number(x.toInt())

    /** Számok, órák, dátumok és mértékegységek kiírva, ahogy kimondjuk. */
    fun words(text: String): String {
        var t = text.replace('\u00a0', ' ')
            .sub("(?<=[0-9]) (?=[0-9]{3}(?![0-9]))") { "" }
            .sub("([0-9]+):([0-9]{2})(?=(?:–[0-9]+:[0-9]{2})? ?/km)") { "${n(it[1])} perc" + if (it[2].toInt() != 0) " ${n(it[2])}" else "" }
            .sub("([0-9]{1,2}):([0-9]{2})") { "${n(it[1])} óra" + if (it[2].toInt() != 0) " ${n(it[2])} perc" else "" }
            .sub("(?<![$ABC])($SHORT)\\.") { MONTHS[it[1].lowercase()]!! }
            .sub("([0-9]{4})\\. (?=$NAMES)") { n(it[1]) + " " }
            .sub("(?<![$ABC])($NAMES) ([0-9]{1,2})(?![0-9])(?:-([a-záéíóöőúüű]+)|\\.)?") { "${it[1]} ${day(it[2].toInt(), it[3])}" }
            .sub("([0-9]{1,2})-(?=(?:[éáe]n|[ea]|i|ei|ig|t[őó]l)(?![$ABC]))") { ordinal(it[1].toInt()) }
        for (u in UNITS.keys.sortedByDescending { it.length }) {
            val after = if (u in setOf("/km", "%", "°C", "°")) ABC else ""
            t = t.sub("(?<=[0-9$after]) ?$u(?![0-9$ABC])") { " " + UNITS[u] }
        }
        t = t.sub("([0-9]+)[,.]([0-9]+)") { "${n(it[1])} egész ${n(it[2])} " + when (it[2].length) { 1 -> "tized"; 2 -> "század"; else -> "ezred" } }
            .sub("(?<![^ ])[-−](?=[0-9])") { "mínusz " }
            .sub("([0-9]+)\\.(?= [a-záéíóöőúüű])") { ordinal(it[1].toInt()) }
            .sub("([0-9]+) ?× ?(?=[0-9])") { n(it[1]) + "szor " }
            .sub("[0-9]+") { if (it[0].length < 7) n(it[0]) else it[0].toList().joinToString(" ") { c -> n("$c") } }
            .sub("kettő (?=[a-záéíóöőúüű])(?!és |vagy |egész )") { "két " }
            .sub("(?<=[$ABC])-(?=[$ABC])") { "" }
        for ((a, b) in listOf(" + " to " és ", "·" to ",", "–" to ", ", "„" to "", "”" to "", "(" to ", ", ")" to "")) t = t.replace(a, b)
        return t.sub("[ \n\t]+") { " " }.sub(" (?=[,.!?])") { "" }.trim()
    }

    /** A hónap napja: „huszonnegyedike”, raggal „huszonnegyedikén”. */
    private fun day(n: Int, end: String): String {
        val w = when (n) { 1 -> "elsej"; 2 -> "második"; else -> ordinal(n) }; val back = n != 1 && (w.endsWith("adik") || w.endsWith("odik"))
        val long = if (back) "á" else "é"
        return when {
            end.isEmpty() -> w + if (back) "a" else "e"
            end[0] in "éáea" && end.length > 1 -> w + long + end.drop(1)
            end in setOf("a", "e", "i") -> w + end
            else -> w + long + end
        }
    }

    private val VOWELS = mapOf("a" to "ɑ", "á" to "aː", "e" to "ɛ", "é" to "eː", "i" to "i", "í" to "iː", "o" to "o", "ó" to "oː", "ö" to "ø", "ő" to "øː", "u" to "u", "ú" to "uː", "ü" to "y", "ű" to "yː")
    private val CONS = mapOf("dzs" to "dʒ", "cs" to "tʃ", "dz" to "dz", "gy" to "ɟ", "ly" to "j", "ny" to "ɲ", "sz" to "s", "ty" to "c", "zs" to "ʒ", "b" to "b", "c" to "ts", "d" to "d", "f" to "f", "g" to "ɡ", "h" to "h", "j" to "j", "k" to "k", "l" to "l", "m" to "m", "n" to "n", "p" to "p", "q" to "k", "r" to "r", "s" to "ʃ", "t" to "t", "v" to "v", "w" to "v", "x" to "ks", "y" to "i", "z" to "z")
    private val LONG = mapOf("ccs" to "cs", "ddzs" to "dzs", "ddz" to "dz", "ggy" to "gy", "lly" to "ly", "nny" to "ny", "ssz" to "sz", "tty" to "ty", "zzs" to "zs")
    private val TWICE = setOf("f", "s", "l", "ʃ", "n", "z", "ɲ", "j", "m", "v", "ʒ") // hosszan ejtve kétszer írjuk, a zárhangokat hosszúsággal
    private val MERGE = mapOf("t" to "ʃ" to "tʃ", "t" to "s" to "ts", "t" to "j" to "c", "d" to "j" to "ɟ", "d" to "ʃ" to "tʃ", "d" to "s" to "ts", "n" to "j" to "ɲ", "ɟ" to "j" to "ɟ", "c" to "j" to "c", "ɲ" to "j" to "ɲ", "t" to "ts" to "ts", "t" to "tʃ" to "tʃ", "ɡ" to "k" to "k", "k" to "ɡ" to "ɡ", "d" to "t" to "t", "t" to "d" to "d", "b" to "p" to "p")

    // összetett szavak határa és néhány szokásos hasonulás; a | csak elválaszt
    private val FIX = listOf("szség" to "ség", "zság" to "sság", "zség" to "sség", "zkod" to "szkod", "ztsz" to "z|tsz", "öttség" to "öt|ség")
    private val SPLIT = Regex("(?<=[sztlkg])(?=(?:szám|szint|szerk|szakasz|színek|gomb|sor)(?!ít))")
    private val LONG_GY = Regex("^egy(?=ütt|ik|ált|ért|ez|ensúly)")
    private val PLAIN = setOf("a", "az", "és", "is", "hogy", "ha", "de", "vagy", "mert") // gyenge hangsúlyú szavak

    private class Sound(var p: String, var n: Int)
    private fun vowel(p: String) = p.isNotEmpty() && p[0] in "ɑaɛeioøuy"

    /** Egy szó kiejtése; a hangsúly mindig az első magánhangzón. */
    fun word(word: String): String {
        val w = LONG_GY.replace(SPLIT.replace(FIX.fold(word) { x, (a, b) -> x.replace(a, b) }, "|"), "eggy")
        val out = mutableListOf<Sound>(); var i = 0
        while (i < w.length) {
            fun at(n: Int) = if (i + n <= w.length) w.substring(i, i + n) else ""
            val long = listOf(4, 3).firstOrNull { at(it) in LONG }; val cons = listOf(3, 2, 1).firstOrNull { at(it) in CONS }
            if (long != null) { out += Sound(CONS[LONG[at(long)]]!!, 2); i += long }
            else if (cons != null) { out += Sound(CONS[at(cons)]!!, 1); i += cons }
            else { VOWELS[at(1)]?.let { out += Sound(it, 1) }; if (w[i] == '|') out += Sound("", 1); i++ }
        }
        for (k in 0 until out.size - 1) if (out[k].p == "z" && out[k + 1].p == "t") out[k].p = "s"
        val res = mutableListOf<Sound>()
        for (x in out) {
            val last = res.lastOrNull(); val before = res.getOrNull(res.size - 2)
            if (last != null && x.p.isNotEmpty() && !vowel(x.p)) {
                if (last.p == x.p) { last.n = 2; continue }
                if (last.p == "n" && x.p == "l" && before?.p == "aː") { last.p = "l"; last.n = 2; continue }
                val m = MERGE[last.p to x.p]
                if (last.n == 1 && m != null) { last.p = m; last.n = if (before == null || vowel(before.p)) 2 else 1; continue }
                if (last.p == "l" && x.p == "j") last.p = "ʎ"
            }
            res += Sound(x.p, x.n)
        }
        val s = StringBuilder(); var stressed = false
        res.forEachIndexed { k, x ->
            if (vowel(x.p) && !stressed) { s.append("ˈ"); stressed = true }
            val n = if (x.p == "dz" && k > 0 && vowel(res[k - 1].p)) 2 else x.n
            val side = k + 1 < res.size && !vowel(res[k + 1].p) // mássalhangzó előtt megrövidül
            s.append(if (n == 1 || side || x.p == "r") x.p else if (x.p in TWICE) x.p + x.p else x.p + "ː")
        }
        return s.toString()
    }

    private val TOKEN = Regex("[$ABC]+|[.,!?;:]")

    /** Mondatonként a kiejtés; ezt kapja a hang. */
    fun speak(text: String): List<String> = words(text).split(Regex("(?<=[.!?])[ ]+")).mapNotNull { s ->
        var t = ""
        for (x in TOKEN.findAll(s).map { it.value }) {
            if (x in ".,!?;:") { if (t.isNotEmpty()) t = t.trimEnd('.', ',', '!', '?', ';', ':', ' ') + x }
            else { val low = x.lowercase(); val w = word(low); t += (if (t.isEmpty()) "" else " ") + if (low in PLAIN) w.replace("ˈ", "ˌ") else w }
        }
        t.takeIf { it.any(Char::isLetter) }?.let { if (it.last() in ".!?") it else it.trimEnd(',', ';', ':') + "." }
    }
}
