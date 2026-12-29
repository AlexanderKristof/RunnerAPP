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
@Serializable data class SummaryIn(val data: PlanFileData, val today: String)
@Serializable data class SheetsIn(val sheets: List<SheetData>)
@Serializable data class MatchIn(val name: String, val exercises: List<ExerciseName>)

class SharedCasesTest {
    @Serializable data class HrIn(val maxHr: Int, val restingHr: Double? = null)
    @Serializable data class PaceIn(val distanceM: Double, val durationS: Double, val avgHr: Double? = null, val maxHr: Int, val restingHr: Double? = null)
    @Serializable data class AnalyzeIn(val points: String, val bounds: List<Int>, val weightKg: Double = 75.0, val steps: Int? = null, val sport: String = "run")
    @Serializable data class Efforts(val efforts: Map<String, Double>)
    @Serializable data class Routes(val a: String, val b: String)
    @Serializable data class Trend(val runs: List<DatedPace>, val today: String)
    @Serializable data class LoadIn(val metrics: RunMetrics, val type: String)
    @Serializable data class AcwrIn(val loads: List<LoadDay>, val today: String)
    @Serializable data class ProgIn(val item: PlanItem, val last: List<SetData>, val measure: String, val maxWeight: Double? = null)
    @Serializable data class ReschedIn(val days: List<PlanDay>, val today: String, val done: List<String>, val available: List<Int>)
    @Serializable data class Items(val items: List<FoodAmount>)
    @Serializable data class DayIn(val foods: List<FoodData>, val kcal: Double, val protein: Double, val seed: Long, val fixed: List<FixedItem>? = null)
    @Serializable data class Span(val from: String, val to: String)
    @Serializable data class IdeaIn(val foods: List<FoodData>, val slot: String = "", val kcal: Double, val protein: Double = 0.0, val seed: Long, val exclude: List<String> = emptyList())
    @Serializable data class GpxIn(val text: String)

    private inline fun <reified I, reified O> f(crossinline g: (I) -> O): (JsonElement) -> JsonElement = { CoreJson.encodeToJsonElement(g(CoreJson.decodeFromJsonElement<I>(it))) }

    private fun withMetrics(e: JsonElement): Obj {
        val i = e.obj()
        val p = i.str("points") ?: return i
        return i + ("metrics" to RunAnalysis.analyze(RunAnalysis.unpack(p), i.nums("bounds")!!.map { it.toInt() }, i.nz("weight_kg") ?: 75.0, sport = Conf.sport(i.s("type")!!))!!.toObj())
    }

    /** Felülírt beállításokkal futtatva. */
    private fun configured(e: JsonElement, g: (JsonElement) -> JsonElement): JsonElement {
        Conf.apply(e.obj()["config"] as? Map<String, Any?>)
        return try { g(e) } finally { Conf.apply() }
    }

    private val calls = mapOf<String, (JsonElement) -> JsonElement>(
        "targets" to f<TargetInput, Targets> { Profile.targets(it) },
        "hr_bounds" to f<HrIn, List<Int>> { Profile.hrBounds(it.maxHr, it.restingHr) },
        "pace_zones" to f<PaceIn, Map<String, List<Int>>> { Profile.paceZones(Profile.est5k(it.distanceM, it.durationS, it.avgHr, it.maxHr, it.restingHr)) },
        "analyze" to f<AnalyzeIn, RunMetrics?> { RunAnalysis.analyze(RunAnalysis.unpack(it.points), it.bounds, it.weightKg, it.steps, sport = it.sport) },
        "proof" to f<JsonElement, Proof?> { RunAnalysis.proof(CoreJson.decodeFromJsonElement<ProofIn>(it), it.obj().str("points")?.let { p -> RunAnalysis.unpack(p) }.orEmpty()) },
        "predict" to f<Efforts, Map<String, Double>> { RunAnalysis.predict(it.efforts) },
        "same_route" to f<Routes, Boolean> { RunAnalysis.sameRoute(RunAnalysis.unpack(it.a), RunAnalysis.unpack(it.b)) },
        "z2_trend" to f<Trend, Double?> { RunAnalysis.z2Trend(it.runs, it.today) },
        "load" to f<LoadIn, Double> { RunAnalysis.load(it.metrics.zonesS, it.metrics.durationS, it.type) },
        "run_report" to { e -> configured(e) { CoreJson.encodeToJsonElement(Coach.runReport(withMetrics(it))) } },
        "run_facts" to { e -> toJson(RunFacts.facts(withMetrics(e)) - "hist") },
        "rule_engine" to { e ->
            val f = e.obj().o("facts")!!
            toJson((e.obj()["exprs"] as List<*>).map { Rules.ev(Rules.parse(it as String), f) } + (e.obj()["templates"] as List<*>).map { Rules.render(it as String, f) })
        },
        "config" to { e -> configured(toJson(mapOf("config" to e))) { toJson(mapOf("values" to Conf.values(), "lists" to Conf.specLists.keys.associateWith(Conf::items))) } },
        "food_report" to { e -> CoreJson.encodeToJsonElement(Coach.foodReport(e.obj())) },
        "food_week" to { e -> CoreJson.encodeToJsonElement(Coach.foodWeek(e.obj())) },
        "acwr" to f<AcwrIn, Acwr> { Coach.acwr(it.loads, it.today) },
        "daily_advice" to { e -> CoreJson.encodeToJsonElement(Coach.dailyAdvice(e.obj())) },
        "period_report" to { e -> CoreJson.encodeToJsonElement(Coach.periodReport(e.obj())) },
        "workout_report" to f<WorkoutInput, WorkoutReport> { Strength.workoutReport(it) },
        "progression" to f<ProgIn, Progression> { Strength.progression(it.item, it.last, it.measure, it.maxWeight) },
        "generate_plan" to f<PlanInput, WeekPlan> { Planner.generate(it) },
        "reschedule" to f<ReschedIn, Rescheduled> { Planner.reschedule(it.days, it.today, it.done, it.available) },
        "food_total" to f<Items, Macros> { Nutrition.total(it.items) },
        "recipe" to f<Items, Per100> { Nutrition.recipePer100(it.items) },
        "generate_day" to f<DayIn, DayMenu?> { Nutrition.generateDay(it.foods, it.kcal, it.protein, it.seed, it.fixed.orEmpty()) },
        "shopping" to f<Items, List<ShoppingItem>> { Nutrition.shopping(it.items) },
        "holidays" to f<Span, List<Holiday>> { Life.holidays(it.from, it.to) },
        "weather_at" to { e -> CoreJson.encodeToJsonElement(Life.weatherAt(e.obj().o("hourly")!!, e.obj().d("t")!!)) },
        "say" to { e -> val t = e.obj().s("text").orEmpty(); CoreJson.encodeToJsonElement(Spoken(Say.words(t), Say.speak(t))) },
        "day_weather" to { e -> CoreJson.encodeToJsonElement(Life.dayWeather(e.obj().o("hourly")!!, e.obj().d("t")!!, e.obj().d("offset")!!.toLong())) },
        "outfit" to f<OutfitInput, Outfit> { Life.outfit(it) },
        "meal_idea" to f<IdeaIn, MealIdea?> { Life.mealIdea(it.foods, it.slot, it.kcal, it.seed, it.exclude) },
        "day_ideas" to f<IdeaIn, IdeaDay?> { Life.dayIdeas(it.foods, it.kcal, it.protein, it.seed) },
        "shoe" to f<ShoeInput, ShoeStats> { Life.shoe(it) },
        "sleep_night" to f<SleepDay, SleepNight> { Sleep.night(it) },
        "sleep_summary" to f<SleepIn, SleepSummary> { Sleep.summary(it) },
        "plan_file" to f<SheetsIn, PlanFileData> { PlanFile.parse(it.sheets) },
        "plan_summary" to f<SummaryIn, List<String>> { PlanFile.summary(it.data, it.today) },
        "work_talk" to f<WorkIn, Worked> { WorkTalk.parse(it) },
        "work_planned" to f<PlannedIn, List<WorkSet>> { WorkTalk.planned(it) },
        "time_need" to f<NeedIn, TimeNeed?> { WorkTalk.need(it) },
        "match_exercise" to f<MatchIn, String?> { PlanFile.matchExercise(it.name, it.exercises) },
        "questions" to f<QuestionInput, List<Question>> { Life.questions(it) },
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
        val files = File(System.getProperty("shared.dir"), "testdata").listFiles { f -> f.extension == "json" && !f.name.startsWith("run_2") }!!.sorted()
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

    /** Az arany teszteset: a várt megállapítások és tények a Kotlin-oldalon is. */
    @Test fun goldenRun() {
        val raw = CoreJson.parseToJsonElement(File(System.getProperty("shared.dir"), "testdata/run_2026-12-22.json").readText())
        val g = raw.obj()
        val rep = Coach.runReport(g.o("input")!!)
        for (e in g.list("expected_findings")) {
            val t = rep.findings.firstOrNull { it.rule == e.s("rule") }?.text ?: throw AssertionError("nincs meg: ${e.s("what")}")
            for (c in e["contains"] as List<*>) assertTrue("${e.s("what")}: $t", c as String in t)
        }
        val f = RunFacts.facts(g.o("input")!!)
        for ((k, x) in g.o("expected_facts")!!) {
            val v = Rules.lookup(f, k.split("."))
            if (x is Double) assertEquals(k, x, (v as Number).toDouble(), 0.6) else assertEquals(k, x, v)
        }
        assertEquals(At(2.0, 325.0, 634.0), rep.findings.first { it.rule == "R_START_FAST" }.at)
        // a tárolt jelentés oda-vissza ugyanaz, a tipizált bemenet pedig ugyanazt adja, mint a nyers
        assertEquals(rep, CoreJson.decodeFromString(RunReport.serializer(), CoreJson.encodeToString(RunReport.serializer(), rep)))
        assertEquals(rep, Coach.runReport(CoreJson.decodeFromJsonElement<RunReportInput>(raw.jsonObject.getValue("input"))))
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
