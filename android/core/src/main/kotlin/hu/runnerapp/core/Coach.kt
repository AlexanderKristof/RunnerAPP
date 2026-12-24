package hu.runnerapp.core

import kotlin.math.max
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

@Serializable data class LoadDay(val date: String, val load: Double)
@Serializable data class Acwr(val acute: Double, val chronic: Double, val ratio: Double?)
@Serializable data class PastRun(val id: String, val date: String, val type: String, val metrics: RunMetrics)

/** Egy tervnap a jelentéshez. */
@Serializable data class PlannedDay(val date: String, val type: String, val runPlan: RunPlan? = null, val done: Boolean = false)
/** Séta közvetlenül a futás előtt vagy után. role: before / after */
@Serializable data class NearWalk(val role: String, val gapMin: Double, val distanceM: Double, val durationS: Double, val avgHr: Double? = null, val avgCadence: Double? = null, val kcal: Double? = null)
/** A nap céljai és az addig megevett mennyiség; trainBonus: az edzésnapi cél ennyi mozgást már tartalmaz. */
@Serializable data class FoodState(val kcalTarget: Double? = null, val proteinTarget: Double? = null, val trainBonus: Double = 0.0, val kcal: Double? = null, val protein: Double? = null)

@Serializable
data class RunReportInput(
    val type: String, val date: String, val metrics: RunMetrics, val bounds: List<Int>, val restingHr: Double? = null, val maxHr: Int, val history: List<PastRun> = emptyList(), val records: Map<String, Double> = emptyMap(), val unwell: Boolean = false,
    val loads: List<LoadDay> = emptyList(), val goal: String = "", val plan: RunPlan? = null, val planDays: List<PlannedDay> = emptyList(), val walks: List<NearWalk> = emptyList(), val food: FoodState? = null, val weightKg: Double? = null,
    val daily: List<DailyData> = emptyList(), val zones: Map<String, List<Int>>? = null, val hasRoute: Boolean = true, val startMin: Int? = null, val tempC: Double? = null,
)

@Serializable data class NextRun(val type: String, val distanceKm: Double?, val pace: List<Int>?, val hr: List<Int>?)
/** Javasolt tervmódosítás, egy gombbal alkalmazható. */
@Serializable data class PlanChange(val date: String, val fromType: String, val toType: String, val runPlan: RunPlan? = null, val tomorrow: Boolean = false)

@Serializable
data class RunReport(val v: Int = 0, val title: String = "", val numbers: List<Fact> = emptyList(), val findings: List<Finding> = emptyList(), val actual: String? = null, val change: PlanChange? = null, val next: NextRun? = null)

@Serializable
data class AdviceRun(val id: String = "", val date: String, val type: String, val distanceM: Double, val avgCadence: Double? = null, val avgHr: Double? = null, val z2Pace: Double? = null)

@Serializable data class WorkoutDay(val date: String, val sets: Int, val volumeKg: Double = 0.0)

@Serializable
data class DailyData(
    val date: String, val weightKg: Double? = null, val restingHr: Double? = null, val sleepMin: Int? = null, @SerialName("bloat_1_5") val bloat: Int? = null, val unwell: Int? = null, val steps: Int? = null,
)

@Serializable data class LogEntry(val date: String, val ruleId: String)

@Serializable
data class AdviceInput(
    val today: String, val runs: List<AdviceRun>, val workouts: List<WorkoutDay>, val daily: List<DailyData>, val loads: List<LoadDay>, val log: List<LogEntry>,
    val food: List<FoodDay> = emptyList(), val proteinTarget: Double? = null, val goal: String = "", val plan: PlannedDay? = null,
)

@Serializable data class PeriodRun(val date: String, val type: String, val distanceM: Double, val durationS: Double, val zonesS: List<Double>? = null, val z2Pace: Double? = null)
@Serializable data class FoodDay(val date: String, val kcal: Double, val protein: Double, val carbs: Double = 0.0, val fat: Double = 0.0, val fiber: Double? = null, val salt: Double? = null)
@Serializable data class GoalTargets(val primaryGoal: String, val kcalTrain: Int, val kcalRest: Int, val proteinG: Int)

@Serializable
data class PeriodInput(
    val date: String, val days: Int, val runs: List<PeriodRun>, val workouts: List<WorkoutDay>, val loads: List<LoadDay>, val daily: List<DailyData>, val food: List<FoodDay>, val goal: GoalTargets,
    val walks: List<PeriodRun> = emptyList(), val plan: List<PlannedDay> = emptyList(),
)

@Serializable
data class PeriodMetrics(
    val runs: Int, val km: Double, val kmPrev: Double, val zonesS: List<Double>, val workouts: Int, val volumeKg: Double, val acwr: Acwr,
    val weightAvg: Double?, val weightChangeWeek: Double?, val kcalAvg: Double?, val proteinAvg: Double?, val restingHr: Double?, val sleepMin: Double?, val bloat: Double?,
)

@Serializable data class PeriodReport(val metrics: PeriodMetrics, val title: String = "", val findings: List<Finding>, val todo: List<String>)

@Serializable data class SlotTotal(val code: String, val name: String, val main: Boolean, val kcal: Double, val protein: Double, val n: Int)
@Serializable data class FoodInput(val date: String, val slots: List<SlotTotal>, val totals: Macros, val kcalTarget: Double? = null, val proteinTarget: Double? = null, val goal: String = "", val burn: Double? = null)
@Serializable data class DatedWeight(val date: String, val weightKg: Double?)
@Serializable data class FoodWeekInput(val date: String, val days: List<FoodDay>, val weights: List<DatedWeight>, val kcalTarget: Double? = null, val proteinTarget: Double? = null, val goal: String = "")

/** Performance Coach: a tényeket a RunFacts/DayFacts számolja, a megállapításokat a közös szabálymotor adja, rangsorolva; minden tételnél ott a miért. */
object Coach {
    const val VERSION = 5 // ennél régebbi tárolt jelentést az app újraszámol

    fun seedOf(date: String) = daysBetween("2020-01-01", date)

    /** Akut (7 nap) / krónikus (28 nap heti átlaga) terhelés; rövid múltból nincs arány. */
    fun acwr(loads: List<LoadDay>, today: String): Acwr {
        var acute = 0.0
        var chronic = 0.0
        var first = -1
        for (x in loads) {
            val a = daysBetween(x.date, today)
            if (a < 0) continue
            first = max(first, a)
            if (a < 7) acute += x.load
            if (a < 28) chronic += x.load
        }
        return Acwr(rnd(acute, 1), rnd(chronic / 4, 1), if (first >= 0 && first >= Conf.v("acwr_days") && chronic > 0) rnd(acute / (chronic / 4), 2) else null)
    }

    fun runReport(inp: RunReportInput): RunReport = runReport(inp.toObj())

    fun runReport(i: Obj): RunReport {
        val f = RunFacts.facts(i)
        val type = i.s("type")!!
        val bare = Conf.sport(type) == "treadmill" && i.o("metrics")!!.d("distance_m")!! < 10 // futópad, aminek még nem tudjuk a sebességét
        val other = f.o("m")!!.b("odd") || bare || !(Conf.isWalk(type) || Conf.isRun(type)) // kerékpár, úszás vagy autós mérés: a futás tanácsai itt félrevezetnének
        val walk = other || Conf.isWalk(type)
        val r = Rules.split(Rules.run(if (other) "sport" else if (walk) "walk" else "run", f, seedOf(i.s("date")!!)))
        val n = f.o("next")!!
        fun pair(a: String, b: String) = n.d("km")?.let { listOf(n.d(a)!!.toInt(), n.d(b)!!.toInt()) }
        val change = if (walk) null else f.o("week")?.o("change")?.let { CoreJson.decodeFromJsonElement(PlanChange.serializer(), toJson(it)) }
        return RunReport(VERSION, r.title, r.numbers, r.findings, f.o("type")!!.s("actual"), change, if (walk) null else NextRun(n.s("type")!!, n.d("km"), pair("pace_lo", "pace_hi"), pair("hr_lo", "hr_hi")))
    }

    fun dailyAdvice(inp: AdviceInput): List<Finding> = dailyAdvice(inp.toObj())

    /** Ugyanazt pár napon belül nem ismétli, kivéve a biztonsági és az összegző sorokat. */
    fun dailyAdvice(i: Obj): List<Finding> {
        val today = i.s("today")!!
        val keep = Rules.all.filter { it.s("severity") == "alert" || it.b("repeat") }.map { it.s("id") }.toSet()
        val said = i.list("log").filter { daysBetween(it.s("date")!!, today).let { a -> a > 0 && a < Conf.v("repeat_days") } }.map { it.s("rule_id")!! }.toSet() - keep
        return Rules.run("daily", mapOf("d" to DayFacts.daily(i)), seedOf(today), said.filterNotNull().toSet())
    }

    /** Egy nap étrendje. */
    fun foodReport(i: Obj): List<Finding> = Rules.run("food", mapOf("f" to DayFacts.foodDay(i)), seedOf(i.s("date")!!))
    fun foodReport(inp: FoodInput) = foodReport(inp.toObj())

    /** Az utóbbi hét étrendje. */
    fun foodWeek(i: Obj): List<Finding> = Rules.run("foodweek", mapOf("f" to DayFacts.foodWeek(i)), seedOf(i.s("date")!!))
    fun foodWeek(inp: FoodWeekInput) = foodWeek(inp.toObj())

    fun periodReport(inp: PeriodInput): PeriodReport = periodReport(inp.toObj())

    /** Heti vagy havi jelentés. */
    fun periodReport(i: Obj): PeriodReport {
        val p = DayFacts.period(i)
        val r = Rules.split(Rules.run("period", mapOf("p" to p), seedOf(i.s("date")!!)))
        fun n(k: String, d: Int) = rndN(p.d(k), d)
        return PeriodReport(
            PeriodMetrics(p.d("runs")!!.toInt(), n("km", 2)!!, n("km_prev", 2)!!, p.nums("zones")!!.map { rnd(it, 1) }, p.d("workouts")!!.toInt(), n("volume", 1)!!, p["acwr"] as Acwr, n("w1", 2), n("dw", 2), n("kcal", 0), n("protein", 1), n("rhr", 1), n("sleep", 0), n("bloat", 1)),
            r.title, r.findings, r.findings.mapNotNull { it.todo?.takeIf(String::isNotEmpty) }.take(3),
        )
    }
}
