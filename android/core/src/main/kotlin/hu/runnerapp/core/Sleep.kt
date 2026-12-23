package hu.runnerapp.core

import kotlin.math.max
import kotlin.math.min
import kotlinx.serialization.Serializable

/** a, b: percek a lefekvéstől; s: awake, rem, light, deep, vagy sleep, ha az óra nem adott szakaszt */
@Serializable data class SleepStage(val a: Int, val b: Int, val s: String)

/** Egy éjszaka az óráról; start, end: helyi idő (2026-12-22T23:10) */
@Serializable data class SleepData(val start: String, val end: String, val minutes: Int, val stages: List<SleepStage> = emptyList())
@Serializable data class SleepDay(val date: String = "", val sleepMin: Int? = null, val sleep: SleepData? = null)
@Serializable data class SleepPart(val name: String, val points: Int, val max: Int, val text: String)
@Serializable
data class SleepNight(
    val minutes: Int? = null, val start: String? = null, val end: String? = null, val inBed: Int? = null, val awake: Int? = null, val rem: Int? = null, val light: Int? = null, val deep: Int? = null,
    val wakes: Int? = null, val eff: Int? = null, val nap: Int? = null, val score: Int? = null, val label: String? = null, val parts: List<SleepPart> = emptyList(),
)
@Serializable data class SleepIn(val date: String, val days: List<SleepDay>)
@Serializable data class SleepTip(val severity: String, val text: String)
@Serializable data class SleepSummary(val nights: Int, val avg: Int?, val score: Int?, val bed: String?, val wake: String?, val spread: Int?, val tips: List<SleepTip>)

/** Alvás: egy éjszaka szakaszai és minősége, valamint a két hét tanulsága. A pontszám a program sajátja, nem az óráé. */
object Sleep {
    private val LABELS = listOf(85 to "Nagyon jó", 70 to "Jó", 55 to "Közepes", 0 to "Gyengébb éjszaka")
    private const val LONG_WAKE = 5 // ennyi perctől számít külön ébredésnek

    fun hm(x: Double): String = rint(x).let { m -> if (m < 60) "$m p" else if (m % 60 == 0) "${m / 60} óra" else "${m / 60} ó ${m % 60} p" }
    private fun minute(t: String) = t.substring(11, 13).toInt() * 60 + t.substring(14, 16).toInt()

    fun night(d: SleepDay): SleepNight {
        val m = d.sleepMin.takeIf { it != 0 } ?: return SleepNight(d.sleepMin)
        val goal = Conf.v("sleep_goal_min"); val z = d.sleep
        val parts = mutableListOf(SleepPart("Elég hosszú volt?", rint(50 * min(1.0, m / goal)), 50, "${hm(m.toDouble())} alvás, a célod ${hm(goal)}."))
        var out = SleepNight(m)
        if (z != null) {
            val st = z.stages; val bed = z.minutes
            fun tot(k: String) = st.filter { it.s == k }.sumOf { it.b - it.a }
            out = out.copy(start = z.start.substring(11, 16), end = z.end.substring(11, 16), inBed = bed)
            if (st.isNotEmpty() && bed > 0) {
                val asleep = bed - tot("awake"); val first = st.indexOfFirst { it.s != "awake" }; val last = st.indexOfLast { it.s != "awake" }
                val wakes = st.withIndex().count { (n, x) -> x.s == "awake" && x.b - x.a >= LONG_WAKE && n > first && n < last }
                val eff = rint(asleep.toDouble() / bed * 100); val good = Conf.v("sleep_eff_pct")
                out = out.copy(awake = tot("awake"), wakes = wakes, eff = eff, nap = (m - asleep).takeIf { it >= 10 })
                parts += SleepPart("Nyugodt volt?", rint(25 * min(1.0, max(0.0, (eff - good + 25) / 25))), 25, "Az ágyban töltött idő $eff%-át aludtad át, " + if (wakes > 0) "$wakes hosszabb ébredéssel." else "hosszabb ébredés nélkül.")
                if (tot("deep") + tot("rem") > 0 && asleep > 0) {
                    val share = rint((tot("deep") + tot("rem")).toDouble() / asleep * 100); val want = Conf.v("sleep_deep_pct")
                    out = out.copy(rem = tot("rem"), light = tot("light"), deep = tot("deep"))
                    parts += SleepPart("Elég mély volt?", rint(25 * min(1.0, share / want)), 25, "Mély és REM alvás együtt $share%, a jó arány legalább ${rint(want)}%.")
                }
            }
        }
        // csupán az időből nem mondunk minőséget
        val score = if (parts.size > 1) rint(parts.sumOf { it.points }.toDouble() / parts.sumOf { it.max } * 100) else null
        return out.copy(parts = parts, score = score, label = score?.let { s -> LABELS.first { s >= it.first }.second })
    }

    /** A date napig tartó két hét átlagai és a tanácsok. */
    fun summary(i: SleepIn): SleepSummary {
        val ds = i.days.filter { it.date >= addDays(i.date, -13) && it.date <= i.date && (it.sleepMin ?: 0) != 0 }
        val ns = ds.map(::night)
        fun two(n: Int) = n.toString().padStart(2, '0')
        fun clock(xs: List<Double>): String? = mean(xs)?.let { val m = rint(it) + 720; "${two(m / 60 % 24)}:${two(m % 60)}" }
        fun noon(t: String) = (minute(t) - 720).mod(1440).toDouble() // déltől számolva, hogy az éjfél ne törje ketté
        val beds = ds.mapNotNull { it.sleep }.map { noon(it.start) }; val ends = ds.mapNotNull { it.sleep }.map { noon(it.end) }
        val effs = ns.mapNotNull { it.eff?.toDouble() }; val avg = mean(ds.map { it.sleepMin!!.toDouble() }); val goal = Conf.v("sleep_goal_min")
        val spread = if (beds.size >= 3) rint(sd(beds)) else null; val bed = clock(beds)
        val tips = buildList {
            if (ds.size < 3 || avg == null) { add(SleepTip("info", "Három éjszaka után itt látod majd, min érdemes változtatni.")); return@buildList }
            add(if (avg >= goal) SleepTip("good", "Átlagosan ${hm(avg)} az alvásod, ezzel megvan a célod. Így tovább!")
                else SleepTip("info", "Átlagosan ${hm(avg)} az alvásod, a célod ${hm(goal)}. " + if (goal - avg <= 45) "Már ${rint(goal - avg)} perccel korábbi lefekvés elég hozzá." else "Kezdd azzal, hogy ma fél órával korábban fekszel le."))
            if (spread != null) add(if (spread > Conf.v("sleep_shift_min")) SleepTip("info", "A lefekvésed ideje nagyjából $spread perccel ingadozik. Egy állandó időpont, például $bed, sokat segíthet.") else SleepTip("good", "Rendszeres időben fekszel le, általában $bed körül."))
            if (effs.size >= 3 && mean(effs)!! < Conf.v("sleep_eff_pct")) add(SleepTip("info", "Éjjel sokat vagy ébren. Segíthet a hűvösebb, sötét szoba, és ha lefekvés előtt fél órával leteszed a telefont."))
        }
        return SleepSummary(ds.size, avg?.let(::rint), mean(ns.mapNotNull { it.score?.toDouble() })?.let(::rint), bed, clock(ends), spread, tips)
    }
}
