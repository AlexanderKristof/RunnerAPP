package hu.runnerapp.core

import kotlin.math.max
import kotlin.math.min
import kotlinx.serialization.Serializable

@Serializable data class IntervalSet(val reps: Int, val distanceM: Int, val restS: Int)

@Serializable
data class RunPlan(val kind: String, val distanceKm: Double, val hr: List<Int>, val pace: List<Int>, val sets: IntervalSet? = null, val strides: Int = 0, val note: String = "")

@Serializable
data class PlanDay(val date: String, val type: String, val template: String? = null, val templateId: String? = null, val runPlan: RunPlan? = null)

@Serializable
data class PlanHistory(
    val weeksKm: List<Double>, val lastRunKm: Double? = null, val longestKm: Double? = null, val completion: Double = 1.0, val easyTooHard: Boolean = false,
    val improving: Boolean = false, val unwell: Boolean = false, val acwr: Double? = null, val weekIndex: Int = 0,
)

@Serializable
data class PlanInput(
    val weekStart: String, val mode: String, val goal: String, val availableDays: List<Int>, val minutes: Int, val zones: Map<String, List<Int>>, val bounds: List<Int>,
    val history: PlanHistory, val templates: Map<String, String> = emptyMap(), val edited: List<PlanDay> = emptyList(), val breaks: List<BreakSpan> = emptyList(),
)

@Serializable data class WeekPlan(val days: List<PlanDay>, val weeklyKm: Double, val notes: List<String>)
@Serializable data class Moved(val from: String, val to: String)
@Serializable data class Rescheduled(val days: List<PlanDay>, val moved: List<Moved>, val dropped: List<String>)

object Planner {
    fun quality(goal: String) = Conf.find("goals", goal)?.b("quality") == true

    private fun counts(mode: String, goal: String, n: Int): Pair<Int, Int> {
        if (n == 0) return 0 to 0
        if (mode == "RUN") return min(n, 5) to 0
        if (mode == "STRENGTH") return 0 to min(n, 5)
        val share = Conf.goal(goal).d("run_share")!!
        if (n == 1) return if (share >= 0.6) 1 to 0 else 0 to 1
        val r = min(n - 1, max(1, if (share > 0.5) rint(n * share) else (n * share).toInt()))
        return r to n - r
    }

    private fun weeklyKm(h: PlanHistory, runs: Int, soft: Boolean): Pair<Double, String> {
        val past = h.weeksKm.filter { it > 0 }
        if (past.isEmpty()) return rnd(max(2.0, min(h.lastRunKm.nz() ?: 4.0, 8.0)) * 0.9 * runs, 1) to "Kezdő mennyiség a jelenlegi szintedből."
        val last = h.weeksKm.last().nz() ?: past.last()
        val avg = past.takeLast(4).let { it.sum() / it.size }
        val base = max(min(last, 1.15 * avg), 0.7 * avg)
        val ratio = h.acwr.nz() ?: 1.0
        val (f, why) = when {
            h.unwell && !soft -> 0.5 to "Nem voltál jól: fele mennyiség, csak könnyű futás."
            ratio > Conf.v("acwr_high") -> 0.85 to "A terhelési arány ${num(ratio, 2)}, ezért 15%-kal kevesebb."
            h.completion < 0.5 -> 0.9 to "A múlt heti terv kevesebb mint fele készült el: visszaveszünk, nem pótlunk."
            h.weekIndex.mod(Conf.n("cutback_every")) == Conf.n("cutback_every") - 1 && past.size >= 3 -> 1 - Conf.v("cutback_pct") / 100 to "Minden ${num(Conf.v("cutback_every"), 0)}. hét könnyebb, hogy regenerálódj."
            h.easyTooHard -> 1.0 to "A könnyű futásaid túl magas pulzuson mentek: most nem emelünk, több Z2 jön."
            h.improving -> 1 + Conf.v("grow_pct") / 100 to "Jól haladsz: +${num(Conf.v("grow_pct"), 0)}%."
            else -> 1 + Conf.v("grow_slow_pct") / 100 to "Óvatos emelés: +${num(Conf.v("grow_slow_pct"), 0)}%."
        }
        return rnd(base * f, 1) to why
    }

    fun buildRun(kind: String, km: Double, zones: Map<String, List<Int>>, b: List<Int>, wi: Int = 0, strides: Int = 0, goal: String = "", maxKm: Double = 99.0): RunPlan {
        val z = zones[Conf.runType(kind).s("pace")] ?: zones.getValue("easy")
        val hr = Profile.hrBand(kind, b)
        val d = max(2.0, rnd(km * 2) / 2)
        return when {
            kind == "INTERVAL" && goal == "sport" -> RunPlan(kind, 5.0, hr, z, IntervalSet(10, 100, 30), strides, "2 km bemelegítés, 10×100 m gyors futás irányváltással, 30 mp pihenő, levezetés")
            kind == "INTERVAL" -> {
                val x = Conf.items("intervals").let { it[wi.mod(it.size)] }
                fun int(k: String) = max(1, x.d(k)!!.toInt())
                val m = int("distance_m")
                val rest = int("rest_s")
                val n = min(int("reps"), max(3, rint((maxKm - 3) / (m / 1000.0 * 1.3)))) // kis heti kilométernél kevesebb ismétlés
                RunPlan(kind, rnd((3 + n * m / 1000.0 * 1.3) * 2) / 2, hr, if (m <= 400) zones.getValue("rep") else z, IntervalSet(n, m, rest), strides, "2 km bemelegítés, $n×$m m, köztük $rest mp kocogás, 1–2 km levezetés")
            }
            kind == "TEMPO" -> {
                val core = max(2.0, rnd(d * 0.55 * 2) / 2)
                RunPlan(kind, max(d, core + 2), hr, z, null, strides, "1–2 km bemelegítés, ${num(core)} km tempóban, levezetés")
            }
            strides > 0 -> RunPlan(kind, d, hr, z, null, strides, "A végén $strides×20 mp laza gyorsítás")
            else -> RunPlan(kind, d, hr, z, null, strides, if (kind == "LONG") "Végig beszélgetős tempóban" else "")
        }
    }

    private fun runTypes(goal: String, n: Int, h: PlanHistory, total: Double): List<String> {
        if (h.unwell) return List(n) { "EASY" }
        if (n == 0) return emptyList()
        val calm = h.easyTooHard || (h.acwr.nz() ?: 1.0) > Conf.v("acwr_high") || h.weeksKm.none { it > 0 }
        val wi = h.weekIndex
        val q = if (calm) null else if (quality(goal)) (if (wi.mod(2) == 0 || n >= 4) "INTERVAL" else "TEMPO") else if (wi.mod(2) == 1) "TEMPO" else null
        if (n == 1) return listOf("EASY")
        val out = (listOf(q ?: "EASY") + List(n - 2) { "EASY" } + "LONG").toMutableList()
        if (n >= 4 && q != null && quality(goal) && total >= 25) out[2] = "TEMPO"
        return out
    }

    fun generate(inp: PlanInput): WeekPlan {
        val goal = inp.goal
        val wanted = inp.availableDays.ifEmpty { listOf(1, 3, 6) }
        val notes = mutableListOf<String>()
        val modes = (1..7).associateWith { Life.dayFactor(addDays(inp.weekStart, it - 1), inp.breaks) }
        val avail = (1..7).filter { modes.getValue(it).first.let { m -> m != "OFF" && (it in wanted || m == "MORE") } }.toMutableList()
        val f = if (avail.isEmpty()) 0.0 else avail.sumOf { modes.getValue(it).second } / avail.size
        val soft = avail.count { modes.getValue(it).first in Life.SOFT } * 2 >= max(1, avail.size)
        val h = if (soft) inp.history.copy(unwell = true) else inp.history // csak könnyű futás, de a mennyiséget a szünet szorzója adja
        if (avail.size == 7) {
            avail.remove(5)
            notes += "Heti egy pihenőnap mindig marad."
        }
        var (nRun, nStr) = counts(inp.mode, goal, avail.size)
        var total = 0.0
        var why = ""
        if (nRun > 0) {
            weeklyKm(h, max(1, nRun), soft && !inp.history.unwell).let { total = it.first; why = it.second }
            if (f != 1.0) {
                total = rnd(total * f, 1)
                why = "A megadott időszak miatt a szokásos mennyiség ${num(f * 100, 0)}%-a${if (soft) ", csak könnyű futásokkal" else ""}."
            }
            nRun = max(1, min(nRun, (total / 2.5).toInt())) // futásonként legalább 2,5 km jusson
        }
        val types = runTypes(goal, nRun, h, total)
        // hosszú futás hétvégére (vagy az utolsó napra), minőségi edzés attól a legtávolabb
        val slots = linkedMapOf<Int, String>()
        val free = avail.toMutableList()
        var longDay: Int? = null
        if ("LONG" in types) {
            val d = if (6 in free) 6 else if (7 in free) 7 else free.last()
            slots[d] = "LONG"
            free.remove(d)
            longDay = d
        }
        fun gap(a: Int, b: Int) = min((a - b).mod(7), (b - a).mod(7))
        for (t in types.filter { it != "LONG" }.sortedBy { it == "EASY" }) {
            val best = free.maxWith(compareBy({ d -> slots.keys.minOfOrNull { gap(d, it) } ?: 9 }, { d -> longDay?.let { gap(d, it) } ?: 0 }, { d -> -d }))
            slots[best] = t
            free.remove(best)
        }
        val split = Conf.items("strength_splits").sortedBy { it.d("max_days") }
        val codes = (split.firstOrNull { nStr <= it.d("max_days")!! } ?: split.last()).s("codes")!!.split(",").map { it.trim() }.filter { it.isNotEmpty() }.ifEmpty { listOf("A") }
        val strength = (if (free.size == nStr) free.toList() else spread(free, nStr)).sorted()
            .mapIndexed { i, d -> d to codes[(i + if (nStr % codes.size != 0) h.weekIndex * nStr else 0).mod(codes.size)] }.toMap()
        // előbb a minőségi edzések kapnak távot, a maradék oszlik el a hosszú és a könnyű futások között
        val lim = max(5.0, 0.3 * total)
        val runs = listOf("INTERVAL", "TEMPO").filter { it in types }.associateWith { buildRun(it, max(4.0, 0.28 * total), inp.zones, inp.bounds, h.weekIndex, 0, goal, lim) }
        val left = max(0.0, total - runs.values.sumOf { it.distanceKm })
        val nEasy = types.count { it == "EASY" }
        val longF = if ("LONG" !in types) 0.0 else mapOf(0 to 1.0, 1 to 0.6, 2 to 0.45)[nEasy] ?: 0.38
        val easyF = if (nEasy > 0) (1 - longF) / nEasy else 0.0
        val cap = inp.minutes * 60 / (inp.zones.getValue("easy").sum() / 2.0)
        val longest = h.longestKm ?: 0.0
        val days = MutableList(7) { i ->
            val wd = i + 1
            val date = addDays(inp.weekStart, i)
            val t = slots[wd]
            when {
                t != null -> PlanDay(date, "RUN", runPlan = runs[t] ?: run {
                    var km = min(left * (if (t == "LONG") longF else easyF), if (t == "LONG") cap * 1.5 else cap)
                    if (t == "LONG" && longest > 0) km = min(km, longest * 1.15)
                    val strides = if (t == "EASY" && quality(goal) && !h.unwell && wd != slots.keys.min()) 4 else 0
                    buildRun(t, km, inp.zones, inp.bounds, h.weekIndex, strides, goal)
                })
                wd in strength -> PlanDay(date, "WORKOUT", strength[wd], inp.templates[strength[wd]])
                else -> PlanDay(date, "REST")
            }
        }
        for (e in inp.edited) {
            val i = daysBetween(inp.weekStart, e.date)
            if (i in 0..6) days[i] = PlanDay(e.date, e.type, null, e.templateId, e.runPlan)
        }
        val km = rnd(days.sumOf { it.runPlan?.distanceKm ?: 0.0 }, 1)
        val off = modes.values.count { it.first == "OFF" }
        if (off > 0) notes += if (off == 7) "Ezen a héten szünetet tartasz." else "$off nap szünet: azokra nem kerül edzés."
        if (nRun > 0) {
            notes += "Heti terv: ${num(km)} km. $why"
            if (km < 0.9 * total && inp.edited.isEmpty()) notes += "Az emelés cél szerint ${num(total)} km lenne, de egy futás sem nőhet hirtelen, ezért a terv kevesebb."
        }
        if (inp.edited.isNotEmpty()) notes += "A kézzel módosított napokat megtartottam."
        return WeekPlan(days, km, notes)
    }

    private fun spread(free: List<Int>, n: Int) = if (n <= 0) emptyList() else List(n) { free[min(free.size - 1, it * free.size / n)] }

    /** Kimaradt edzések átütemezése a hét hátralévő szabad napjaira. Nem dupláz: ami nem fér el, kimarad. */
    fun reschedule(days: List<PlanDay>, today: String, done: Collection<String>, available: Collection<Int>): Rescheduled {
        fun prio(d: PlanDay) = if (d.type == "RUN" && d.runPlan?.kind in setOf("LONG", "INTERVAL", "TEMPO")) 0 else if (d.type == "WORKOUT") 1 else 2
        val out = days.toMutableList()
        val moved = mutableListOf<Moved>()
        val dropped = mutableListOf<String>()
        for (m in days.filter { it.date < today && it.type != "REST" && it.date !in done }.sortedWith(compareBy({ prio(it) }, { it.date }))) {
            val i = out.indices.firstOrNull { out[it].date >= today && out[it].type == "REST" && out[it].date !in done && it + 1 in available }
            if (i == null) { dropped += m.date; continue }
            out[i] = m.copy(date = out[i].date)
            out[out.indexOfFirst { it.date == m.date }] = PlanDay(m.date, "REST")
            moved += Moved(m.date, out[i].date)
        }
        return Rescheduled(out, moved.sortedBy { it.from }, dropped.sorted())
    }
}
