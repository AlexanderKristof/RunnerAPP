package hu.runnerapp.core

import java.io.File
import kotlin.math.abs
import kotlin.math.max
import kotlinx.serialization.KSerializer
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.decodeFromJsonElement
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.encodeToJsonElement
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

/** A Python-maggal közös esetek (shared/testdata). */
class SharedCasesTest {
    @Serializable data class HrIn(val maxHr: Int, val restingHr: Double? = null)
    @Serializable data class PaceIn(val distanceM: Double, val durationS: Double, val avgHr: Double? = null, val maxHr: Int, val restingHr: Double? = null)
    @Serializable data class AnalyzeIn(val points: String, val bounds: List<Int>, val weightKg: Double = 75.0, val steps: Int? = null)
    @Serializable data class Efforts(val efforts: Map<String, Double>)
    @Serializable data class Routes(val a: String, val b: String)
    @Serializable data class Trend(val runs: List<DatedPace>, val today: String)
    @Serializable data class LoadIn(val metrics: RunMetrics, val type: String)
    @Serializable data class AcwrIn(val loads: List<LoadDay>, val today: String)
    @Serializable data class ProgIn(val item: PlanItem, val last: List<SetData>, val measure: String, val maxWeight: Double? = null)
    @Serializable data class ReschedIn(val days: List<PlanDay>, val today: String, val done: List<String>, val available: List<Int>)
    @Serializable data class Items(val items: List<FoodAmount>)
    @Serializable data class DayIn(val foods: List<FoodData>, val kcal: Double, val protein: Double, val seed: Long, val fixed: List<FixedItem>? = null)
    @Serializable data class GpxIn(val text: String)

    private inline fun <reified I, reified O> f(crossinline g: (I) -> O): (JsonElement) -> JsonElement = { CoreJson.encodeToJsonElement(g(CoreJson.decodeFromJsonElement<I>(it))) }

    private val calls = mapOf(
        "targets" to f<TargetInput, Targets> { Profile.targets(it) },
        "hr_bounds" to f<HrIn, List<Int>> { Profile.hrBounds(it.maxHr, it.restingHr) },
        "pace_zones" to f<PaceIn, Map<String, List<Int>>> { Profile.paceZones(Profile.est5k(it.distanceM, it.durationS, it.avgHr, it.maxHr, it.restingHr)) },
        "analyze" to f<AnalyzeIn, RunMetrics?> { RunAnalysis.analyze(RunAnalysis.unpack(it.points), it.bounds, it.weightKg, it.steps) },
        "predict" to f<Efforts, Map<String, Double>> { RunAnalysis.predict(it.efforts) },
        "same_route" to f<Routes, Boolean> { RunAnalysis.sameRoute(RunAnalysis.unpack(it.a), RunAnalysis.unpack(it.b)) },
        "z2_trend" to f<Trend, Double?> { RunAnalysis.z2Trend(it.runs, it.today) },
        "load" to f<LoadIn, Double> { RunAnalysis.load(it.metrics.zonesS, it.metrics.durationS, it.type) },
        "run_report" to { e: JsonElement ->
            val i = CoreJson.decodeFromJsonElement<RunReportInput>(e)
            val m = RunAnalysis.analyze(RunAnalysis.unpack(e.jsonObject["points"]!!.jsonPrimitive.content), i.bounds)!!
            CoreJson.encodeToJsonElement(Coach.runReport(i.copy(metrics = m)))
        },
        "acwr" to f<AcwrIn, Acwr> { Coach.acwr(it.loads, it.today) },
        "daily_advice" to f<AdviceInput, List<Finding>> { Coach.dailyAdvice(it) },
        "period_report" to f<PeriodInput, PeriodReport> { Coach.periodReport(it) },
        "workout_report" to f<WorkoutInput, WorkoutReport> { Strength.workoutReport(it) },
        "progression" to f<ProgIn, Progression> { Strength.progression(it.item, it.last, it.measure, it.maxWeight) },
        "generate_plan" to f<PlanInput, WeekPlan> { Planner.generate(it) },
        "reschedule" to f<ReschedIn, Rescheduled> { Planner.reschedule(it.days, it.today, it.done, it.available) },
        "food_total" to f<Items, Macros> { Nutrition.total(it.items) },
        "recipe" to f<Items, Per100> { Nutrition.recipePer100(it.items) },
        "generate_day" to f<DayIn, DayMenu?> { Nutrition.generateDay(it.foods, it.kcal, it.protein, it.seed, it.fixed.orEmpty()) },
        "shopping" to f<Items, List<ShoppingItem>> { Nutrition.shopping(it.items) },
        "gpx_parse" to f<GpxIn, ParsedTrack> { Gpx.parse(it.text) },
    )

    private fun diff(e: JsonElement, a: JsonElement, path: String): String? = when {
        e is JsonObject && a is JsonObject -> if (e.keys != a.keys) "$path kulcsok: ${e.keys - a.keys} / ${a.keys - e.keys}" else e.keys.firstNotNullOfOrNull { diff(e.getValue(it), a.getValue(it), "$path.$it") }
        e is JsonArray && a is JsonArray -> if (e.size != a.size) "$path méret ${e.size} != ${a.size}" else e.indices.firstNotNullOfOrNull { diff(e[it], a[it], "$path[$it]") }
        e is JsonPrimitive && a is JsonPrimitive && !e.isString && !a.isString && e.doubleOrNull != null && a.doubleOrNull != null -> {
            val x = e.jsonPrimitive.content.toDouble()
            val y = a.jsonPrimitive.content.toDouble()
            if (abs(x - y) <= max(1e-6, 1e-9 * abs(x))) null else "$path: $x != $y"
        }
        else -> if (e == a) null else "$path: $e != $a"
    }

    @Test fun sharedCases() {
        val files = File(System.getProperty("shared.dir"), "testdata").listFiles { f -> f.extension == "json" }!!.sorted()
        assertEquals(calls.keys, files.map { it.nameWithoutExtension }.toSet())
        val errors = mutableListOf<String>()
        var n = 0
        for (file in files) for (c in CoreJson.parseToJsonElement(file.readText()).jsonArray) {
            val name = "${file.nameWithoutExtension}/${c.jsonObject["name"]!!.jsonPrimitive.content}"
            n++
            val actual = runCatching { calls.getValue(file.nameWithoutExtension)(c.jsonObject["input"]!!) }
            actual.fold({ diff(c.jsonObject["expected"]!!, it, name)?.let(errors::add) }, { errors += "$name: $it" })
        }
        if (errors.isNotEmpty()) fail(errors.joinToString("\n"))
        assertTrue("legalább 60 eset", n >= 60)
    }

    @Test fun packRoundtrip() {
        val p = listOf(Point(0.0, 47.5, 19.0, null, 120.0, null, 0), Point(1.0, 47.50001, 19.0, 101.5, null, 164.0, 1))
        assertEquals(p, RunAnalysis.unpack(RunAnalysis.pack(p)))
    }

    @Test fun gpxRoundtrip() {
        val p = List(5) { Point(it * 1.0, 47.5 + it * 1e-5, 19.0, 100.0 + it, 140.0, 166.0, if (it < 3) 0 else 1) }
        val r = Gpx.parse(Gpx.export("2026-06-26T06:00:00.000000Z", p, "A & B"))
        assertEquals("2026-06-26T06:00:00.000000Z", r.start)
        assertEquals(p, r.points)
    }

    @Test(expected = IllegalArgumentException::class) fun gpxRejectsOtherFiles() { Gpx.parse("<html></html>") }
}
