package hu.runnerapp.core

import java.time.DayOfWeek
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.temporal.TemporalAdjusters

/** Amit egy kimondott vagy beírt mondatból értettünk. A hiányzó rész null: azt a következő mondat pótolhatja. */
data class Ask(
    /** remind, rest (csak pihenőnap), plan, list, run, meal (étkezés naplózása), day, advice, food, weather, sleep, how, week (kérdések), yes, no vagy "" (nem értettük) */ val kind: String = "",
    val text: String? = null, val date: String? = null, /** perc éjféltől */ val at: Int? = null, /** ismétlődés: 1 = hétfő … 7 = vasárnap */ val days: List<Int>? = null,
    val ring: Boolean? = null, val calendar: Boolean? = null, /** Ezen a napon elmarad az edzés. */ val rest: String? = null, /** A pihenő csak a nap egy részére szólt. */ val partial: Boolean = false,
    /** Ha a napszak nem derült ki: a másik lehetséges időpont. */ val other: Int? = null,
)

/** Magyar mondatból emlékeztető, ébresztő vagy naptárbejegyzés. Szabályokkal dolgozik, internet nélkül. */
object Assistant {
    private val UNITS = listOf("egy", "kettő", "három", "négy", "öt", "hat", "hét", "nyolc", "kilenc")
    internal val NUM: Map<String, Int> = buildMap {
        UNITS.forEachIndexed { i, u -> put(u, i + 1); put("tizen$u", i + 11); put("huszon$u", i + 21); put("harminc$u", i + 31); put("negyven$u", i + 41); put("ötven$u", i + 51) }
        put("két", 2); put("tizenkét", 12); put("huszonkét", 22); put("tíz", 10); put("húsz", 20); put("harminc", 30); put("negyven", 40); put("ötven", 50); put("hatvan", 60)
    }
    private val N = "(\\d{1,3}|" + NUM.keys.sortedByDescending { it.length }.joinToString("|") + ")"
    private val MONTHS = listOf("január", "február", "március", "április", "május", "június", "július", "augusztus", "szeptember", "október", "november", "december")
    private val MONTH = "(" + MONTHS.joinToString("|") + "|jan|febr|feb|márc|ápr|máj|jún|júl|aug|szept|okt|nov|dec)"
    private val WEEKDAYS = listOf("hétfő", "kedd", "szerda", "csütörtök", "péntek", "szombat", "vasárnap")
    private const val WD = "(hétfő|kedd|szerdá|szerda|csütörtök|péntek|szombat|vasárnap)"
    private const val L = "[a-záéíóöőúüű]"
    private const val B = "(?<![a-záéíóöőúüű0-9:])"; private const val E = "(?![a-záéíóöőúüű0-9])"

    private val REL = Regex("$B(fél|$N)\\s+(perc|óra|nap|hét|hónap|év)\\s+múlva$E")
    private val ON_DATE = Regex("$B$MONTH\\.?\\s*(\\d{1,2})(?:\\.|-?$L+)?(?![0-9:])")
    private val ON_DAY = Regex("$B(\\d{1,2})-?(?:[aáeé]n|[aáeé]r[ae])$E")
    private val WEEKDAY = Regex("$B(?:(jövő)\\s+(?:hét(?:en)?\\s+)?)?$WD(n|en|on|ön|re|ra|i|nként|enként|onként|önként)?$E")
    private val DAILY = Regex("$B(minden\\s?nap|naponta|mindennap)$E")
    private val EVERY_PART = Regex("${B}minden\\s+(?=reggel|délelőtt|délután|este|hajnal)")
    private val WORKDAYS = Regex("$B(?:minden\\s+)?hétköznap$L*")
    private val WEEKENDS = Regex("$B(minden\\s+)?hétvég$L*")
    private val HM = Regex("$B(\\d{1,2}):(\\d{2})(?:-?$L+)?")
    private val H_M = Regex("$B$N\\s*óra\\s+$N(?:\\s*perc$L*|-?(?:kor|ra|re))?$E")
    private val PART_H = Regex("$B(fél|negyed|háromnegyed)\\s+$N(?:-?(?:kor|ra|re))?(?:\\s*ór$L*)?$E")
    private val H = Regex("$B$N(?:\\s*(?:órára|órakor|órás|órától|óra)|-?(?:kor|ra|re|tól|től))$E")
    private val NOON = Regex("${B}(délben|délre)$E"); private val MIDNIGHT = Regex("${B}éjfél(kor|re)?$E")
    private val PART = Regex("$B(hajnal|reggel|délelőtt|délután|este|éjjel|éjszaka)(i|ban|re|ra)?$E")
    private val QUIET = Regex("$B(?:ne\\s+(?:cseng|csörög|csörög)$L*|csengés nélkül|csendes$L*|csendben|némán|hang nélkül)$E")
    private val RING = Regex("$B(?:ébreszt$L*|ébressz$L*|kelts$L*|cseng$L*|csörög$L*|csörg$L*|riaszt$L*)$E")
    private val CAL = Regex("$B(?:(?:a\\s+)?google\\s+)?naptár$L*$E")
    private val REST = Regex("$B(?:nem\\s+(?:$L+\\s+){0,2}?(?:edz|fut|sportol)$L*|(?:kihagyom|elmarad|hagyjuk)\\s+(?:$L+\\s+){0,2}?(?:edzés|futás)$L*|(?:edzés|futás)$L*\\s+(?:kihagyom|elmarad|nem lesz)|pihenőnap$L*|pihenni fogok|pihenek)$E")
    private val SAY = Regex("$B(?:emlékeztess|emlékeztető|emlékeztetőt|emlékeztetsz|értesítőt?|értesítést?|értesíts|szólj|szóljál|szóljon|szólsz|jegyezd|jegyezz|rakj|rakjál|rakd|tegyél|tegyed|tedd|állíts|állítsd|állítsál|írj|írd|írjál|vedd|vegyél|csinálj|legyen|kérek|kérlek|szeretnék|akarok|tudnál|tudsz|nekem|engem|légy szíves|be|fel|inkább|jelezz|mit tudom én|mondjuk)$E")
    private val YES = Regex("^(?:igen|jó|jó lesz|rendben|oké|ok|okés|mehet|jöhet|persze|biztos|biztosan|úgy van|igen mehet|igen biztos)$")
    private val NO = Regex("^(?:nem|ne|mégse|mégsem|nem kell|nem jó|hagyd|hagyjuk|töröld|vissza|nem biztos)$")
    private val EDGE = setOf("a", "az", "egy", "és", "hogy", "hanem", "de", "akkor", "meg", "is", "majd", "arra", "arról", "ezt", "azt", "ja", "na", "hé", "szóval", "már", "még", "rá", "erre", "vagyis", "-")

    private fun n(s: String) = s.toIntOrNull() ?: NUM.getValue(s)

    /** prev: az előző, még jóvá nem hagyott kérés: „legyen inkább 6-kor”, „csengős legyen”. */
    fun parse(input: String, now: LocalDateTime, prev: Ask? = null): Ask {
        val s = input.trim().replace(Regex("^(?:(?:hé|na)[ ,]+)?figyelsz[ ,.?!]+", RegexOption.IGNORE_CASE), "").replace(Regex("\\s+"), " "); val low = s.lowercase(); val bare = low.trim(' ', '.', '!', ',', '?').replace(",", "")
        if (YES.matches(bare)) return Ask("yes"); if (NO.matches(bare)) return Ask("no")
        val used = BooleanArray(s.length); val today = now.toLocalDate()
        fun free(r: IntRange) = r.none { used[it] }
        fun take(r: IntRange) = r.forEach { used[it] = true }
        fun find(re: Regex) = re.findAll(low).firstOrNull { free(it.range) }
        fun use(re: Regex) = find(re)?.also { take(it.range) }

        if (prev == null || prev.kind.isEmpty()) question(low)?.let { return it }

        var date: LocalDate? = null; var at: Int? = null; var other: Int? = null; var days: List<Int>? = null
        var timeAt = -1 // hol állt az óra a mondatban
        // a tagadott tagmondat külön szól: „reggel nem fogok edzeni, hanem 5-kor szólj”
        val off = REST.find(low); val clause = off?.let { m ->
            val from = low.lastIndexOfAny(charArrayOf(',', ';', '.'), m.range.first).let { i -> if (i >= 0 && low.getOrNull(i - 1)?.isDigit() == true) 0 else i + 1 }
            val to = (m.range.last + 1 until low.length).firstOrNull { low[it] in ",;." || low.startsWith(" hanem ", it) || low.startsWith(" de ", it) || low.startsWith(" és ", it) } ?: low.length
            from until to
        }

        use(REL)?.let { m ->
            val unit = m.groupValues[3]; val half = m.groupValues[1] == "fél"; val k = if (half) 0 else n(m.groupValues[1])
            when {
                unit == "perc" || unit.startsWith("ór") -> { val t = now.plusMinutes(if (unit == "perc") k.toLong() else if (half) 30L else k * 60L); date = t.toLocalDate(); at = t.hour * 60 + t.minute; timeAt = m.range.first }
                half -> date = if (unit == "év") today.plusMonths(6) else today.plusDays(if (unit == "hónap") 15 else 3)
                else -> date = when (unit) { "nap" -> today.plusDays(k.toLong()); "hét" -> today.plusWeeks(k.toLong()); "hónap" -> today.plusMonths(k.toLong()); else -> today.plusYears(k.toLong()) }
            }
        }
        if (use(DAILY) != null || use(EVERY_PART) != null) days = (1..7).toList()
        if (days == null) use(WORKDAYS)?.let { days = (1..5).toList() }
        if (days == null) use(WEEKENDS)?.let { m -> if (m.groupValues[1].isNotEmpty() || m.value.endsWith("nként")) days = listOf(6, 7) else date = today.with(TemporalAdjusters.nextOrSame(DayOfWeek.SATURDAY)) }
        if (days == null && date == null) {
            use(ON_DATE)?.let { m -> val mo = MONTHS.indexOfFirst { it.startsWith(m.groupValues[1].take(3)) } + 1; date = day(today, mo, m.groupValues[2].toInt()) }
            if (date == null) use(Regex("${B}holnapután$L*"))?.let { date = today.plusDays(2) }
            if (date == null) use(Regex("${B}holnap(ra|i)?$E"))?.let { date = today.plusDays(1) }
            if (date == null) use(Regex("$B(ma|mára|mai)$E"))?.let { date = today }
            if (date == null) use(ON_DAY)?.let { m -> val d = m.groupValues[1].toInt(); date = (0L..12L).firstNotNullOfOrNull { k -> runCatching { today.withDayOfMonth(1).plusMonths(k).withDayOfMonth(d) }.getOrNull()?.takeIf { it >= today } } }
            if (date == null) weekdays(low, ::free, ::take, today).let { (ds, d) -> days = ds; date = d }
        }
        val part = PART.findAll(low).filter { free(it.range) }.toList()
        if (at == null) {
            val hm = use(HM); val h2 = if (hm == null) use(H_M) else null; val hp = if (hm == null && h2 == null) use(PART_H) else null; val h1 = if (hm == null && h2 == null && hp == null) use(H) else null
            var h = -1; var m = 0; var sure = false
            when {
                hm != null -> { h = hm.groupValues[1].toInt(); m = hm.groupValues[2].toInt(); sure = hm.groupValues[1].startsWith("0") }
                h2 != null -> { h = n(h2.groupValues[1]); m = n(h2.groupValues[2]) }
                hp != null -> { h = n(hp.groupValues[2]) - 1; m = when (hp.groupValues[1]) { "fél" -> 30; "negyed" -> 15; else -> 45 }; if (h == 0) h = 12 }
                h1 != null -> h = n(h1.groupValues[1])
            }
            val hit = hm ?: h2 ?: hp ?: h1
            if (hit != null && h in 0..24 && m in 0..59) {
                timeAt = hit.range.first
                val mine = part.firstOrNull { clause == null || (it.range.first in clause) == (timeAt in clause) }?.groupValues?.get(1)
                if (h == 24) h = 0
                when {
                    mine == "délután" || mine == "este" -> if (h in 1..11) h += 12 else if (h == 12 && mine == "este") h = 0
                    mine == "éjjel" || mine == "éjszaka" -> if (h in 8..11) h += 12 else if (h == 12) h = 0
                    mine != null || sure || h !in 1..11 -> Unit
                    else -> { // nem mondta, délelőtt vagy délután: a valószínűbb, a másikat felajánljuk
                        val ringing = RING.containsMatchIn(low) || prev?.ring == true
                        val late = !ringing && h < 7; val a = h * 60 + m; val b = a + 720; var pick = if (late) b else a
                        val d = date ?: prev?.date?.let(LocalDate::parse); val t = now.hour * 60 + now.minute
                        if ((d == null || d == today) && days == null && prev?.days == null && !WEEKDAY.containsMatchIn(low) && pick <= t && b > t) pick = b
                        other = if (pick == a) b else a; h = pick / 60; m = pick % 60
                    }
                }
                at = h * 60 + m
            } else if (use(NOON) != null) at = 720
            else if (use(MIDNIGHT) != null) { at = 0; if (days == null) date = (date ?: today).plusDays(1) }
            else part.firstOrNull { clause == null || it.range.first !in clause }?.let { at = when (it.groupValues[1]) { "hajnal" -> 300; "reggel" -> 420; "délelőtt" -> 600; "délután" -> 900; "este" -> 1140; else -> 1320 }; timeAt = it.range.first }
        }
        val partial = clause != null && part.any { it.range.first in clause }
        part.forEach { take(it.range) }
        val quiet = use(QUIET) != null; var rings = false; while (use(RING) != null) rings = true
        val cal = use(CAL) != null; val say = SAY.containsMatchIn(low)
        if (clause != null) { take(clause); Regex("$B(?:mert|mivel)\\s[^,;]*").find(low, clause.last)?.let { take(it.range) } } // az indoklás nem a teendő
        if (prev != null) use(Regex("^(?:nem jó|nem|mégsem?|jó|rendben)\\s*,"))
        val text = title(s, low, used)

        val rest = if (off != null) (date ?: prev?.date?.let(LocalDate::parse) ?: today).toString() else null
        val any = at != null || date != null || days != null || rings || quiet || cal || rest != null
        val follow = prev != null && prev.kind in setOf("remind", "rest")
        if (!any && !follow && !say) return Ask()
        // csak a pihenőnapról volt szó
        if (rest != null && at == null && !rings && !cal && !say && prev?.at == null) return Ask("rest", date = rest, rest = rest, partial = partial)
        val base = if (follow) prev else null
        val fullAt = at ?: base?.at; val fullDays = if (date != null) null else days ?: base?.days
        var fullDate = date?.toString() ?: if (days != null) null else base?.date
        if (fullAt != null && fullDays == null && (fullDate == null || base != null && date == null && at != null && fullDate == today.toString() && fullAt <= now.hour * 60 + now.minute))
            fullDate = (if (fullAt > now.hour * 60 + now.minute) today else today.plusDays(1)).toString()
        // ha csak hétköznapot mondott, és az ma már elmúlt, a jövő heti kell
        if (date != null && date == today && fullAt != null && fullAt <= now.hour * 60 + now.minute && WEEKDAY.containsMatchIn(low)) fullDate = today.plusDays(7).toString()
        return Ask("remind", text.ifEmpty { null } ?: base?.text, fullDate, fullAt, fullDays, if (quiet) false else if (rings) true else base?.ring, if (cal) true else base?.calendar, rest ?: base?.rest, if (rest != null) partial else base?.partial == true, if (at != null) other else base?.other)
    }

    private fun question(low: String): Ask? {
        fun has(r: String) = Regex(r).containsMatchIn(low)
        val asks = has("^(mi|mit|mik|milyen|mennyi|mennyit|hogy|hogyan|mutasd|mutass|jelenítsd|nyisd|van|mondd|olvasd)$E") || low.endsWith("?")
        val order = has("emlékeztess|emlékeztetőt|értesíts|szólj|ébressz|jegyezd|naptár")
        if (!order && has("$B(?:meg)?(?:ettem|ittam)$E|szokásos (?:reggeli|tízórai|ebéd|uzsonn|vacsor)|^(?:naplózd|írd be).*(?:reggeli|ebéd|vacsor|uzsonn|tízórai)") && !low.endsWith("?") && !has("^(?:mi|mit|mennyi|hány|hogy)")) return Ask("meal")
        if (!order && !has("$B\\d")) {
            val q = asks || has("$B(?:mi|mit|mennyi|mennyit|milyen|hány|hogy|hogyan|kell|lehet|fér)$E")
            when {
                has("${B}(?:meddig|mennyi ideig|mennyi időt|mennyi idő|hány perc|hány óra)$L*$E") && has("${B}(?:edz|fut|tart|igénybe)$L*") && !has("${B}(?:futottam|edzettem|alud)$L*") -> return Ask("time")
                q && has("${B}(?:időjárás|idő van|idő lesz|eső|esik|esni|havazik|fok van|meleg|hideg|fújni|szél)$L*") -> return Ask("weather")
                q && has("${B}(?:alud|alvás)$L*") -> return Ask("sleep")
                q && has("${B}(?:mai napom|mai program|programom|napi program|vár ma rám)$L*|^mi (?:lesz|van) ma$E") -> return Ask("day")
                q && has("${B}(?:kalóri|fehérj|ehetek|egyek|enni|ettem|kaj)$L*") -> return Ask("food")
                q && has("${B}(?:sikerült|ment|volt)$E.*${B}fut$L*|${B}fut$L*.*${B}(?:sikerült|ment|milyen volt)$E") -> return Ask("how")
                q && has("${B}(?:futottam|kilométer$L*|futás$L*)$E") && has("${B}(?:héten|heti)$E") -> return Ask("week")
                has("${B}(?:javasol|tanácsol|tanács|ajánl|mire figyelj|mit csinálj|hogy állok|formában)$L*") -> return Ask("advice")
            }
        }
        // véleményt, magyarázatot kérő mondat: nem emlékeztető és nem a napi terv, a helyi modell felel rá
        val open = !order && has("$B(?:miért|szerinted|mesélj|magyarázd|mit gondolsz|mennyire|halad|haladok|haladtam|menjek|fáradt vagyok|érdemes|elég)$E|^(?:hogyan|melyik|mikor|mennyi|mennyit|mit|mi|milyen|mire|hány)$E")
        val why = open && has("$B(?:miért|szerinted|mesélj|magyarázd|mit gondolsz|mennyire|haladok|haladtam|menjek|fáradt vagyok|érdemes|elég)$E")
        return when {
            why -> Ask()
            !asks -> null
            has("${B}(leg)?(utolsó|utóbbi|utolsó|utóbb)$L*\\s.*fut|tegnapi fut|legutóbbi fut") -> Ask("run")
            has("emlékeztető|ébresztő|teendő") && !has("$B\\d") -> Ask("list")
            has("$B(terv|edzés|edzeni|eddz|futni|futás|fussak)") && !has("emlékeztess|szólj") -> Ask("plan", date = if (has("${B}holnap(ra|i)?$E")) "+1" else "+0")
            open -> Ask()
            else -> null
        }
    }

    private fun day(today: LocalDate, month: Int, d: Int): LocalDate? = runCatching { LocalDate.of(today.year, month, d) }.getOrNull()?.let { if (it < today) it.plusYears(1) else it }

    private fun weekdays(low: String, free: (IntRange) -> Boolean, take: (IntRange) -> Unit, today: LocalDate): Pair<List<Int>?, LocalDate?> {
        val all = WEEKDAY.findAll(low).filter { free(it.range) }.toList(); if (all.isEmpty()) return null to null
        val every = Regex("${B}minden\\s+$WD").find(low)
        fun idx(m: MatchResult) = WEEKDAYS.indexOfFirst { it.take(4) == m.groupValues[2].take(4) } + 1
        val each = every != null || all.any { it.groupValues[3].endsWith("nként") }
        all.forEach { take(it.range) }
        if (each) { every?.let { take(it.range) }; return all.map(::idx).distinct().sorted() to null }
        val m = all.first(); val i = idx(m)
        return null to if (m.groupValues[1].isNotEmpty()) today.with(TemporalAdjusters.next(DayOfWeek.MONDAY)).plusDays(i - 1L) else today.with(TemporalAdjusters.nextOrSame(DayOfWeek.of(i)))
    }

    /** Ami az időpont és a kérés szavai után marad: erről kell szólni. */
    private fun title(s: String, low: String, used: BooleanArray): String {
        val that = Regex("${B}hogy$E").findAll(low).firstOrNull { m -> m.range.none { used[it] } && SAY.containsMatchIn(low.substring(0, m.range.first)) }
        val from = that?.let { it.range.last + 1 } ?: 0
        if (that == null) SAY.findAll(low).forEach { m -> m.range.forEach { used[it] = true } }
        val words = buildString { for (i in from until s.length) append(if (used[i]) ' ' else s[i]) }.split(Regex("[\\s,;.!?]+")).filter { it.isNotEmpty() }.toMutableList()
        while (words.isNotEmpty() && words.first().lowercase() in EDGE) words.removeAt(0)
        while (words.isNotEmpty() && words.last().lowercase() in EDGE) words.removeAt(words.lastIndex)
        return words.joinToString(" ").replaceFirstChar { it.uppercase() }.take(120)
    }

    fun part(at: Int) = when (at / 60) { in 0..3 -> "éjjel"; 4, 5 -> "hajnali"; in 6..8 -> "reggel"; in 9..11 -> "délelőtt"; 12 -> "délben"; in 13..17 -> "délután"; in 18..21 -> "este"; else -> "éjjel" }
    /** Kimondva: „délután 5 óra 30 perc”. */
    fun spoken(at: Int): String { val h = at / 60; val m = at % 60; return if (at == 720) "délben" else "${part(at).replace("délben", "déli")} ${if (h > 12) h - 12 else if (h == 0) 12 else h} óra" + if (m > 0) " $m perc" else "" }
}
