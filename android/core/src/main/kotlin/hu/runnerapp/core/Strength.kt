package hu.runnerapp.core

import kotlin.math.max
import kotlin.math.min
import kotlinx.serialization.Serializable

@Serializable
data class SetData(val reps: Int? = null, val weightKg: Double? = null, val durationS: Int? = null, val distanceM: Double? = null, val rir: Int? = null)

@Serializable
data class PlanItem(val sets: Int, val repMin: Int, val repMax: Int)

@Serializable
data class SetStats(val sets: Int, val totalReps: Int, val bestReps: Int, val bestWeight: Double, val volumeKg: Double, val e1rm: Double?, val score: Double, val best: Double)

@Serializable
data class Progression(val action: String, val weightKg: Double?, val target: Int, val text: String, val why: String)

@Serializable
data class MuscleItem(val pattern: String = "", val primary: List<String> = emptyList(), val secondary: List<String> = emptyList(), val sets: Double = 0.0)

@Serializable
data class ExerciseInput(
    val id: String, val name: String, val primary: List<String>, val secondary: List<String>, val pattern: String, val measure: String,
    val sets: List<SetData>, val item: PlanItem? = null, val history: List<List<SetData>> = emptyList(),
)

@Serializable
data class WorkoutInput(
    val exercises: List<ExerciseInput>, val recent: List<MuscleItem> = emptyList(), val maxWeight: Double? = null, val date: String? = null, val title: String? = null, val past: List<PastWorkout> = emptyList(),
    val durationS: Double? = null, val unwell: Boolean = false, val weightKg: Double? = null, val runTomorrow: String? = null,
)

/** Ugyanennek az edzésnek egy korábbi alkalma. */
@Serializable
data class PastWorkout(val sets: Int, val volumeKg: Double)

@Serializable
data class Compare(val exerciseId: String, val name: String, val score: Double, val prev: Double, val pct: Double?)

@Serializable
data class Suggestion(val exerciseId: String, val name: String, val action: String, val weightKg: Double?, val target: Int, val text: String, val why: String)

@Serializable
data class WorkoutMetrics(val totalSets: Int, val volumeKg: Double, val prs: Int, val load: Double, val muscleSets: Map<String, Double>, val compare: List<Compare>, val suggestions: List<Suggestion>)

@Serializable
data class WorkoutReport(val metrics: WorkoutMetrics, val title: String = "", val numbers: List<Fact> = emptyList(), val findings: List<Finding>)

object Strength {
    val PUSH = listOf("h_push", "v_push")
    val PULL = listOf("h_pull", "v_pull")

    /** Epley. */
    fun e1rm(weight: Double?, reps: Int?): Double? {
        val w = weight.nz() ?: return null
        if (reps == null || reps == 0) return null
        return rnd(if (reps > 1) w * (1 + reps / 30.0) else w, 1)
    }

    fun stats(sets: List<SetData>, measure: String): SetStats {
        val vol = rnd(sets.sumOf { (it.reps ?: 0) * (it.weightKg ?: 0.0) }, 1)
        val rm = sets.maxOfOrNull { e1rm(it.weightKg, it.reps) ?: 0.0 } ?: 0.0
        val total = sets.sumOf { it.reps ?: 0 }
        val bestReps = sets.maxOfOrNull { it.reps ?: 0 } ?: 0
        val (score, best) = when {
            measure == "time" -> sets.sumOf { it.durationS ?: 0 }.toDouble() to (sets.maxOfOrNull { it.durationS ?: 0 } ?: 0).toDouble()
            measure == "distance" -> sets.sumOf { it.distanceM ?: 0.0 } to (sets.maxOfOrNull { it.distanceM ?: 0.0 } ?: 0.0)
            measure == "weight" && vol > 0 -> vol to rm
            else -> total.toDouble() to bestReps.toDouble()
        }
        return SetStats(sets.size, total, bestReps, sets.maxOfOrNull { it.weightKg ?: 0.0 } ?: 0.0, vol, rm.takeIf { it > 0 }, score, best)
    }

    /** Kettős progresszió: ha minden sorozat elérte a tartomány tetejét, több súly vagy ismétlés jön. */
    fun progression(item: PlanItem, last: List<SetData>, measure: String, maxWeight: Double? = null): Progression {
        val lo = item.repMin
        val hi = item.repMax
        val timed = measure == "time"
        val unit = if (timed) "mp" else "ismétlés"
        val vals = last.map { (if (timed) it.durationS else it.reps) ?: 0 }
        val weight = last.maxOfOrNull { it.weightKg ?: 0.0 } ?: 0.0
        val shown = vals.joinToString("/")
        if (vals.isEmpty()) return Progression("start", null, lo, "Első alkalom: ${item.sets}×$lo $unit, tartalékkal.", "Nincs korábbi adat.")
        if (vals.size >= item.sets && vals.min() >= hi) {
            val why = "Legutóbb $shown $unit: minden sorozat elérte a tartomány tetejét ($hi)."
            if (weight > 0) {
                val step = if (weight < 10) 1.0 else if (weight < 30) 2.0 else 2.5
                if (maxWeight.nz() != null && weight + step > maxWeight!!) {
                    val t = vals.min() + if (timed) 5 else 2
                    return Progression("reps", weight, t, "Maradj ${num(weight)} kg-nál, de menj $t ${if (timed) "mp-ig" else "ismétlésig"}, vagy engedd le 3–4 mp alatt.", "$why Nehezebb súlyod nincs beállítva.")
                }
                return Progression("weight", weight + step, lo, "Emelj ${num(weight + step)} kg-ra, és kezdd újra $lo ismétléssel.", why)
            }
            val t = vals.min() + if (timed) 5 else 1
            return Progression("reps", null, t, if (timed) "Célozz sorozatonként $t mp-et, vagy válts nehezebb változatra." else "Célozz sorozatonként $t ismétlést, vagy válts nehezebb változatra.", why)
        }
        if (vals[0] < lo) {
            val why = "Legutóbb $shown $unit: az első sorozat a tartomány alja ($lo) alatt maradt."
            if (weight > 0) {
                val w = rnd(weight * 0.9 * 2) / 2
                return Progression("reduce", w, lo, "Vegyél vissza ${num(w)} kg-ra, és érj el legalább $lo ismétlést.", why)
            }
            return Progression("reduce", null, lo, "Válassz könnyebb változatot, amíg megvan legalább $lo $unit.", why)
        }
        val t = min(vals.min() + if (timed) 5 else 1, hi)
        return Progression("reps", weight.takeIf { it > 0 }, t, if (timed) "Célozz legalább $t mp-et minden sorozatban." else "Ugyanezzel a terheléssel célozz legalább $t ismétlést minden sorozatban.", "Legutóbb $shown $unit, a tartomány $lo–$hi.")
    }

    /** Sorozatok izomcsoportonként; a másodlagos izom fél sorozatot kap. */
    fun muscleSets(items: List<MuscleItem>): Map<String, Double> {
        val out = sortedMapOf<String, Double>()
        for (i in items) {
            for (m in i.primary) out[m] = (out[m] ?: 0.0) + i.sets
            for (m in i.secondary) out[m] = (out[m] ?: 0.0) + 0.5 * i.sets
        }
        return out
    }

    /** Egyensúly-figyelés az utóbbi hetek sorozataiból. */
    fun balance(items: List<MuscleItem>): List<Finding> = Rules.run("workout", mapOf("w" to DayFacts.workout(mapOf("recent" to items.map { it.toObj() }), emptyList()))).filter { it.rule == "W_PULL" || it.rule == "W_HAM" }

    fun workoutReport(inp: WorkoutInput): WorkoutReport {
        val stall = Conf.n("stall_n")
        val compare = mutableListOf<Compare>()
        val suggestions = mutableListOf<Suggestion>()
        val ex = inp.exercises.map { e ->
            val cur = stats(e.sets, e.measure)
            val hist = e.history.map { stats(it, e.measure) }
            val unit = when (e.measure) { "time" -> "mp"; "distance" -> "m"; else -> if (e.measure == "weight" && cur.volumeKg > 0) "kg" else "ismétlés" }
            val prev = hist.lastOrNull()
            val old = hist.maxOfOrNull { it.best } ?: 0.0
            val pct = prev?.takeIf { it.score > 0 }?.let { rnd((cur.score - it.score) / it.score * 100, 1) }
            if (prev != null) compare += Compare(e.id, e.name, cur.score, prev.score, pct)
            val tail = hist.takeLast(stall).map { it.score }
            e.item?.let { val p = progression(it, e.sets, e.measure, inp.maxWeight); suggestions += Suggestion(e.id, e.name, p.action, p.weightKg, p.target, p.text, p.why) }
            mapOf(
                "name" to e.name, "unit" to unit, "primary" to e.primary, "sets" to cur.sets, "volume_kg" to cur.volumeKg, "planned" to (e.item?.sets ?: 0), "rirs" to e.sets.mapNotNull { it.rir?.toDouble() }, "n" to hist.size, "pct" to pct, "best" to cur.best, "old_best" to old,
                "pr" to (hist.isNotEmpty() && cur.best > old), "what" to if (unit == "kg") "becsült 1RM" else "legjobb sorozat", "stall" to (tail.size == stall && max(cur.score, tail.drop(1).maxOrNull() ?: cur.score) <= tail[0]), "stall_from" to tail.firstOrNull(),
                "trail" to (tail.drop(1) + cur.score).joinToString(" → ") { num(it) } + " " + unit,
            )
        }
        val f = DayFacts.workout(inp.copy(exercises = emptyList()).toObj(), ex)
        val r = Rules.split(Rules.run("workout", mapOf("w" to f), inp.date?.let(Coach::seedOf) ?: 0))
        val total = inp.exercises.sumOf { it.sets.size }
        val muscles = muscleSets(inp.exercises.map { MuscleItem(it.pattern, it.primary, it.secondary, it.sets.size.toDouble()) })
        return WorkoutReport(WorkoutMetrics(total, rnd(f.d("volume")!!, 1), f.list("prs").size, rnd(total * Conf.v("set_load"), 1), muscles, compare, suggestions), r.title, r.numbers, r.findings)
    }
}
