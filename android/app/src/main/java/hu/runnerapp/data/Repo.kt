package hu.runnerapp.data

import android.content.Context
import androidx.room.withTransaction
import hu.runnerapp.core.*
import java.io.InputStream
import java.nio.ByteBuffer
import java.security.MessageDigest
import java.time.DayOfWeek
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.temporal.TemporalAdjusters
import java.util.UUID
import kotlin.math.max
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.builtins.serializer
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject

fun nowIso(): String = ISO_UTC.format(Instant.now())
fun today(): String = LocalDate.now().toString()
fun monday(date: String = today()): String = LocalDate.parse(date).with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY)).toString()
fun localDate(iso: String): String = if (iso.length <= 10) iso else parseInstant(iso).atZone(ZoneId.systemDefault()).toLocalDate().toString()
fun localDateTime(iso: String): LocalDateTime = parseInstant(iso).atZone(ZoneId.systemDefault()).toLocalDateTime()

/** UUIDv5 – ugyanaz a kulcs a telefonon és a PC-n ugyanazt az azonosítót adja (pl. egy nap naplója). */
fun uid(kind: String, key: String): String {
    val ns = UUID.fromString("6f6b6f73-7275-6e6e-6572-617070000001")
    val md = MessageDigest.getInstance("SHA-1")
    md.update(ByteBuffer.allocate(16).putLong(ns.mostSignificantBits).putLong(ns.leastSignificantBits).array())
    val h = md.digest("$kind:$key".toByteArray())
    h[6] = ((h[6].toInt() and 0x0f) or 0x50).toByte()
    h[8] = ((h[8].toInt() and 0x3f) or 0x80).toByte()
    val b = ByteBuffer.wrap(h)
    return UUID(b.long, b.long).toString()
}

fun strings(json: String): List<String> = if (json.isBlank()) emptyList() else runCatching { CoreJson.decodeFromString(ListSerializer(String.serializer()), json) }.getOrDefault(emptyList())
fun ints(json: String): List<Int> = if (json.isBlank()) emptyList() else runCatching { CoreJson.decodeFromString(ListSerializer(Int.serializer()), json) }.getOrDefault(emptyList())
inline fun <reified T> parse(json: String?): T? = if (json.isNullOrBlank()) null else runCatching { CoreJson.decodeFromString<T>(json) }.getOrNull()

fun Food.data() = FoodData(id, name, category, kcal_100g, protein_100g, carbs_100g, fat_100g, fiber_100g, salt_100g, portion_label, favorite, allowed)

@kotlinx.serialization.Serializable data class LastRun(val distanceM: Double, val durationS: Double, val avgHr: Double? = null)
@kotlinx.serialization.Serializable data class TargetEvent(val distanceM: Double, val date: String, val timeS: Int? = null)

class RunView(val run: Run, val points: List<Point>, val metrics: RunMetrics)

/** Az egész adatbázisból egyszer kiolvasott állapot a coach és a tervező számára. */
class Snapshot(
    val profile: ProfileRow?, val goal: Goal?, all: List<Run>, val metrics: Map<String, RunMetrics>, val sessions: List<WorkoutSession>, val sets: List<WorkoutSet>,
    val exercises: Map<String, Exercise>, val daily: List<Daily>,
) {
    /** A séta nem torzíthatja a futások átlagait, rekordjait és a tervet, ezért külön lista. */
    val runs = all.filter { it.run_type != "WALK" }
    val walks = all.filter { it.run_type == "WALK" }
    val maxHr get() = profile?.max_hr ?: profile?.takeIf { it.birth_year > 0 }?.let { Profile.estMaxHr(LocalDate.now().year - it.birth_year) } ?: 190
    val bounds get() = Profile.hrBounds(maxHr, profile?.resting_hr)
    val weight get() = daily.lastOrNull { (it.weight_kg ?: 0.0) > 0 }?.weight_kg ?: 75.0
    val setsBySession = sets.groupBy { it.session_id }
    fun metricsOf(r: Run): RunMetrics = metrics[r.id] ?: RunAnalysis.summaryOnly(max(1.0, r.distance_m), max(1.0, r.duration_s), r.moving_time_s, r.avg_hr, r.max_hr, r.avg_cadence, r.steps, r.elevation_gain_m, r.kcal)

    /** Futások időrendben. */
    val runsAsc = runs.sortedBy { it.start_time }

    fun loads(): List<LoadDay> = (walks + runsAsc).map { LoadDay(localDate(it.start_time), RunAnalysis.load(metricsOf(it).zonesS, it.duration_s, it.run_type)) } +
        sessions.mapNotNull { s -> setsBySession[s.id]?.size?.let { LoadDay(s.date, it * 4.0) } }

    fun workoutDays(): List<WorkoutDay> = sessions.mapNotNull { s -> setsBySession[s.id]?.let { ss -> WorkoutDay(s.date, ss.size, ss.sumOf { (it.reps ?: 0) * (it.weight_kg ?: 0.0) }) } }
    fun dailyData() = daily.map { DailyData(it.date, it.weight_kg, it.resting_hr, it.sleep_min, it.bloat_1_5, it.unwell) }
    fun unwellNow() = daily.any { it.unwell != 0 && daysBetween(it.date, today()) in 0..1 }

    /** Az 5 km-es becslés a legutóbbi jó adatból: az utóbbi 8 hét legjobbja, különben a profilban megadott futás. */
    fun est5k(): Double {
        val recent = runs.filter { daysBetween(localDate(it.start_time), today()) in 0..56 && it.distance_m >= 2000 }
            .map { Profile.est5k(it.distance_m, it.duration_s, it.avg_hr, maxHr, profile?.resting_hr) }.sorted()
        if (recent.isNotEmpty()) return recent[recent.size / 4] // nem a legjobb: egy hibás mérés ne torzítson
        val l = parse<LastRun>(profile?.last_run)
        return if (l != null && l.distanceM > 0 && l.durationS > 0) Profile.est5k(l.distanceM, l.durationS, l.avgHr, maxHr, profile?.resting_hr) else 1950.0
    }

    fun recent14() = sessions.filter { daysBetween(it.date, today()) in 0 until 14 }.flatMap { setsBySession[it.id].orEmpty() }.groupBy { it.exercise_id }
        .mapNotNull { (id, ss) -> exercises[id]?.let { MuscleItem(it.pattern, strings(it.primary_muscles), strings(it.secondary_muscles), ss.size.toDouble()) } }
}

class Repo(private val ctx: Context, val db: AppDb, val settings: Settings) {
    val dao = db.dao()
    private val planLock = Mutex()

    // --- írás ---
    suspend fun save(vararg rows: Row) = db.withTransaction {
        for (r in rows) {
            val n = nowIso()
            r.updated_at = if (n > r.updated_at) n else ISO_UTC.format(parseInstant(r.updated_at).plusNanos(1000)) // siető PC-óra esetén is a legújabb legyen
            r.dirty = 1
            db.upsert().putAny(r)
        }
    }

    suspend fun delete(vararg rows: Row) { rows.forEach { it.deleted = 1 }; save(*rows) }

    // --- seed ---
    suspend fun seed() = withContext(Dispatchers.IO) {
        if (settings.value.seedVersion >= SEED_VERSION) return@withContext
        for (f in listOf("exercises.json", "foods.json", "templates.json")) {
            val o = CoreJson.parseToJsonElement(ctx.assets.open(f).use(InputStream::readBytes).decodeToString()).jsonObject
            for ((t, rows) in o) db.writeRows(t, rows.jsonArray.map { it as JsonObject }, seed = true)
        }
        settings.update { it.copy(seedVersion = SEED_VERSION) }
    }

    suspend fun snapshot(): Snapshot = withContext(Dispatchers.Default) {
        val m = dao.reports().first().filter { it.scope == "RUN" }.mapNotNull { r -> r.ref_id?.let { id -> parse<RunMetrics>(r.metrics)?.let { id to it } } }.toMap()
        Snapshot(dao.profile().first(), dao.goal().first(), dao.runs().first(), m, dao.sessions().first(), dao.allSets().first(), dao.exercises().first().associateBy { it.id }, dao.daily().first())
    }

    // --- profil és cél ---
    fun computeTargets(sex: String, birthYear: Int, height: Double, weight: Double, sessions: Int, goal: String): Targets =
        Profile.targets(TargetInput(sex, LocalDate.now().year - birthYear, weight, height, sessions, goal))

    /** Cél mentése a belőle számolt zónákkal; utána a heti terv újragenerálódik. */
    suspend fun saveGoal(g: Goal) {
        val s = snapshot()
        save(g.copy(id = uid("goal", today()), valid_from = today(), hr_zones = CoreJson.encodeToString(s.bounds), pace_zones = CoreJson.encodeToString(Profile.paceZones(s.est5k()))))
        generateWeek()
    }

    suspend fun saveWeight(kg: Double, date: String = today()) = editDaily(date) { it.copy(weight_kg = kg) }

    suspend fun editDaily(date: String, f: (Daily) -> Daily) {
        val d = dao.daily().first().firstOrNull { it.date == date } ?: Daily(id = uid("daily", date), date = date)
        save(f(d))
    }

    // --- futás ---
    /** Elemzés, részidők, összesítők és Coach-jelentés újraszámolása egy futáshoz. */
    suspend fun processRun(runId: String, hr: List<hu.runnerapp.health.Sample> = emptyList()) = withContext(Dispatchers.Default) {
        val run = dao.run(runId).first() ?: return@withContext
        val pts = dao.points(runId)?.let { runCatching { RunAnalysis.unpack(it.data) }.getOrNull() }.orEmpty()
        val s = snapshot()
        val m = RunAnalysis.analyze(pts, s.bounds, s.weight, run.steps) ?: s.let {
            RunAnalysis.summaryOnly(max(1.0, run.distance_m), max(1.0, run.duration_s), run.moving_time_s, run.avg_hr, run.max_hr, run.avg_cadence, run.steps, run.elevation_gain_m, run.kcal).copy(zonesS = hu.runnerapp.health.HrMatch.zones(hr, it.bounds) ?: it.metrics[runId]?.zonesS)
        }
        val updated = if (pts.size < 2) run else run.copy(
            distance_m = m.distanceM, duration_s = m.durationS, moving_time_s = m.movingTimeS, avg_hr = m.avgHr ?: run.avg_hr, max_hr = m.maxHr ?: run.max_hr,
            avg_cadence = m.avgCadence ?: run.avg_cadence, elevation_gain_m = m.elevationGainM ?: run.elevation_gain_m, kcal = run.kcal ?: m.kcal)
        val date = localDate(run.start_time)
        val before = s.runsAsc.filter { it.start_time < run.start_time }
        val rep = Coach.runReport(RunReportInput(
            run.run_type, date, m, s.bounds, s.profile?.resting_hr, s.maxHr, before.map { PastRun(it.id, localDate(it.start_time), it.run_type, s.metricsOf(it)) },
            RunAnalysis.records(before.map { Triple(it.id, it.start_time, s.metricsOf(it)) }).filterKeys { it != "longest" }.mapValues { it.value.value },
            s.daily.any { it.unwell != 0 && daysBetween(it.date, date) in 0..1 },
            s.loads().filter { it.date <= date } .let { l -> if (before.size == s.runsAsc.size) l + LoadDay(date, RunAnalysis.load(m.zonesS, m.durationS, run.run_type)) else l }, s.goal?.primary_goal.orEmpty()))
        val old = dao.report(uid("report", "RUN:$runId")).first()
        save(updated, *m.splits.map { RunSplit(uid("split", "$runId:${it.km}"), runId, it.km, it.distanceM, it.durationS, it.avgHr, it.avgCadence) }.toTypedArray(),
            CoachReport(uid("report", "RUN:$runId"), date, "RUN", runId, CoreJson.encodeToString(m), CoreJson.encodeToString(rep), old?.ai_text, updated_at = old?.updated_at.orEmpty()))
        // a mért maximum felülírja a becslést, ha legalább két pontban elérte (egy kiugró érték ne)
        val peak = pts.mapNotNull { it.hr }.sortedDescending().getOrNull(1)
        val prof = s.profile
        if (peak != null && prof != null && peak > s.maxHr && peak <= 225) save(prof.copy(max_hr = rint(peak), max_hr_measured = 1))
    }

    suspend fun saveRun(run: Run, points: List<Point>, hr: List<hu.runnerapp.health.Sample> = emptyList()): String {
        if (points.size >= 2) save(run, RunPoint(uid("points", run.id), run.id, RunAnalysis.pack(points))) else save(run)
        processRun(run.id, hr)
        if (run.run_type != "WALK") markPlanDone(localDate(run.start_time), "RUN")
        return run.id
    }

    suspend fun runView(id: String): RunView? = withContext(Dispatchers.Default) {
        val run = dao.run(id).first() ?: return@withContext null
        val pts = dao.points(id)?.let { runCatching { RunAnalysis.unpack(it.data) }.getOrNull() }.orEmpty()
        val s = snapshot()
        RunView(run, pts, RunAnalysis.analyze(pts, s.bounds, s.weight, run.steps) ?: s.metricsOf(run))
    }

    suspend fun deleteRun(run: Run) {
        val rep = dao.report(uid("report", "RUN:${run.id}")).first()
        delete(*listOfNotNull(run, dao.points(run.id), rep).toTypedArray())
    }

    suspend fun importTrack(text: String): String {
        val t = withContext(Dispatchers.Default) { Gpx.parse(text) }
        val end = ISO_UTC.format(parseInstant(t.start).plusMillis((t.points.last().t * 1000).toLong()))
        val hasHr = t.points.any { it.hr != null }
        val overlap = dao.runs().first().any { it.start_time < end && it.end_time > t.start }
        require(!overlap) { "ez a futás (vagy egy vele átfedő) már megvan" }
        return saveRun(Run(start_time = t.start, end_time = end, run_type = "EASY", source = "GPX", hr_matched = if (hasHr) 1 else 0), t.points)
    }

    // --- edzés ---
    suspend fun startWorkout(templateId: String?): String {
        val s = WorkoutSession(date = today(), template_id = templateId, start_time = nowIso())
        save(s)
        return s.id
    }

    /** Korábbi alkalmak sorozatai gyakorlatonként, időrendben (a megadott alkalom előttiek). */
    fun history(s: Snapshot, exerciseId: String, before: WorkoutSession?): List<Pair<WorkoutSession, List<WorkoutSet>>> =
        s.sessions.filter { before == null || it.start_time < before.start_time }.sortedBy { it.start_time }
            .mapNotNull { x -> s.setsBySession[x.id]?.filter { it.exercise_id == exerciseId }?.sortedBy { it.set_no }?.takeIf { it.isNotEmpty() }?.let { x to it } }

    /** A legnehezebb elérhető kézisúlyzó a felszerelés megjegyzéséből (pl. „12 kg”), ha nincs rúd. */
    suspend fun maxWeight(): Double? {
        val eq = dao.equipment().first().filter { it.owned != 0 }
        if (eq.any { it.code in setOf("barbell", "machine", "cable", "kettlebell") }) return null
        return eq.firstOrNull { it.code == "dumbbell" }?.note?.let { Regex("(\\d+(?:[.,]\\d+)?)\\s*kg").findAll(it).map { m -> m.groupValues[1].replace(',', '.').toDouble() }.maxOrNull() }
    }

    suspend fun finishWorkout(sessionId: String): String? {
        val ses = dao.session(sessionId).first() ?: return null
        val sets = dao.sets(sessionId).first()
        if (sets.isEmpty()) { delete(ses); return null }
        val done = ses.copy(end_time = ses.end_time ?: nowIso())
        save(done)
        val s = snapshot()
        val items = ses.template_id?.let { dao.templateItems(it).first() }.orEmpty().associateBy { it.exercise_id }
        val inp = WorkoutInput(sets.groupBy { it.exercise_id }.mapNotNull { (id, ss) ->
            val e = s.exercises[id] ?: return@mapNotNull null
            ExerciseInput(id, e.name, strings(e.primary_muscles), strings(e.secondary_muscles), e.pattern, e.measure_type, ss.sortedBy { it.set_no }.map { it.core() },
                items[id]?.let { PlanItem(it.sets, it.rep_min, it.rep_max) }, history(s, id, done).map { (_, h) -> h.map { it.core() } })
        }, s.recent14(), maxWeight())
        val r = Strength.workoutReport(inp)
        val id = uid("report", "WORKOUT:$sessionId")
        save(CoachReport(id, ses.date, "WORKOUT", sessionId, CoreJson.encodeToString(r.metrics), CoreJson.encodeToString(r.findings), updated_at = dao.report(id).first()?.updated_at.orEmpty()))
        markPlanDone(ses.date, "WORKOUT", ses.template_id)
        return id
    }

    // --- terv ---
    /** A tervből a megfelelő típusú nap lesz kész: a mai, vagy ha ma más volt a terv, a legközelebbi hasonló a héten (hogy ne duplázódjon). */
    private suspend fun markPlanDone(date: String, type: String, templateId: String? = null) {
        val ws = monday(date)
        dao.planDays(ws, addDays(ws, 6)).first().filter { it.type == type && it.status != "done" && kotlin.math.abs(daysBetween(it.date, date)) <= 2 }
            .minWithOrNull(compareBy({ it.date != date }, { templateId != null && it.template_id != templateId }, { kotlin.math.abs(daysBetween(it.date, date)) }))?.let { save(it.copy(status = "done")) }
    }

    fun planHistory(s: Snapshot, weekStart: String, prev: List<PlanRow>): PlanHistory {
        val km = (4 downTo 1).map { w -> s.runs.filter { val d = localDate(it.start_time); d >= addDays(weekStart, -7 * w) && d < addDays(weekStart, -7 * (w - 1)) }.sumOf { it.distance_m } / 1000 }
        val recent = s.runsAsc.filter { daysBetween(localDate(it.start_time), weekStart) in 0..28 }
        val easy = recent.filter { it.run_type in setOf("EASY", "LONG") }.takeLast(3).mapNotNull { s.metricsOf(it).zonesS }.filter { it.sum() > 0 }
        val planned = prev.filter { it.type != "REST" }
        val trend = RunAnalysis.z2Trend(s.runs.map { DatedPace(localDate(it.start_time), s.metricsOf(it).z2Pace) }, weekStart)
        val first = s.runsAsc.firstOrNull()?.let { monday(localDate(it.start_time)) } ?: weekStart
        return PlanHistory(
            km, recent.lastOrNull()?.let { it.distance_m / 1000 } ?: parse<LastRun>(s.profile?.last_run)?.let { it.distanceM / 1000 }, recent.maxOfOrNull { it.distance_m / 1000 },
            if (planned.isEmpty()) 1.0 else planned.count { it.status == "done" } / planned.size.toDouble(),
            easy.size >= 2 && easy.count { it.drop(2).sum() / it.sum() > 0.5 } * 2 > easy.size, trend != null && trend <= -1, s.unwellNow(),
            Coach.acwr(s.loads(), today()).ratio, max(0, daysBetween(first, weekStart) / 7))
    }

    /** Heti terv generálása. A kézzel módosított és a már elvégzett napok megmaradnak. */
    suspend fun generateWeek(weekStart: String = monday()): WeekPlan? = planLock.withLock {
        val s = snapshot()
        val g = s.goal ?: return null
        val p = s.profile ?: return null
        val prev = dao.planDays(addDays(weekStart, -7), addDays(weekStart, -1)).first()
        val cur = dao.planDays(weekStart, addDays(weekStart, 6)).first()
        val keep = cur.filter { it.edited != 0 || it.status == "done" || it.status == "moved" || (it.date < today() && weekStart == monday()) }
        val templates = listOf("A", "B", "PUSH", "PULL", "LEGS", "UPPER", "LOWER").associateWith { uid("template", it) }
        val w = Planner.generate(PlanInput(weekStart, g.mode, g.primary_goal, ints(p.available_days), p.minutes_per_day.takeIf { it > 0 } ?: 60, Profile.paceZones(s.est5k()), s.bounds,
            planHistory(s, weekStart, prev), templates, keep.map { it.core() }))
        val kept = keep.map { it.date }.toSet()
        val byDate = cur.associateBy { it.date }
        val version = (dao.generatedPlans().first().firstOrNull { it.week_start == weekStart }?.version ?: 0) + 1
        save(*w.days.filter { it.date !in kept }.map { it.row(byDate[it.date], 0) }.toTypedArray(),
            GeneratedPlan(uid("generated_plan", weekStart), weekStart, CoreJson.encodeToString(mapOf("mode" to g.mode, "goal" to g.primary_goal)), CoreJson.encodeToString(w), version,
                updated_at = dao.generatedPlans().first().firstOrNull { it.week_start == weekStart }?.updated_at.orEmpty()))
        w
    }

    suspend fun setPlanDay(day: PlanDay, edited: Boolean = true) {
        val old = dao.planDays(day.date, day.date).first().firstOrNull()
        save(day.row(old, if (edited) 1 else 0))
    }

    private fun PlanDay.row(old: PlanRow?, edited: Int) = PlanRow(uid("plan_day", date), date, type, templateId, runPlan?.let { CoreJson.encodeToString(it) }, "", edited, updated_at = old?.updated_at.orEmpty())

    /** App indításakor: új hét terve, kimaradt edzések átütemezése, lezárt hét/hónap jelentése. */
    suspend fun dailyMaintenance() {
        if (dao.goal().first() == null) return
        val ws = monday()
        if (dao.generatedPlans().first().none { it.week_start == ws }) generateWeek(ws)
        planLock.withLock {
            val rows = dao.planDays(ws, addDays(ws, 6)).first()
            if (rows.size == 7 && !snapshot().unwellNow()) {
                val r = Planner.reschedule(rows.map { it.core() }, today(), rows.filter { it.status == "done" }.map { it.date }, ints(dao.profile().first()?.available_days.orEmpty()).ifEmpty { (1..7).toList() })
                val byDate = rows.associateBy { it.date }
                for (m in r.moved) {
                    val to = r.days.first { it.date == m.to }
                    save(to.row(byDate[m.to], 0).copy(status = "moved"), PlanDay(m.from, "REST").row(byDate[m.from], 0).copy(status = "missed"))
                }
            }
        }
        val lastSunday = addDays(ws, -1)
        periodReport("WEEK", lastSunday, onlyIfMissing = true)
        periodReport("MONTH", LocalDate.now().withDayOfMonth(1).minusDays(1).toString(), onlyIfMissing = true)
    }

    // --- jelentések ---
    suspend fun periodReport(scope: String, end: String, onlyIfMissing: Boolean = false): PeriodReport? {
        val id = uid("report", "$scope:$end")
        val old = dao.report(id).first()
        if (onlyIfMissing && old != null) return null
        val s = snapshot()
        val g = s.goal ?: return null
        val n = if (scope == "WEEK") 7 else 30
        val food = foodDays(addDays(end, -n + 1)).filter { it.date <= end }
        val rep = withContext(Dispatchers.Default) {
            Coach.periodReport(PeriodInput(end, n, s.runsAsc.map { PeriodRun(localDate(it.start_time), it.run_type, it.distance_m, it.duration_s, s.metricsOf(it).zonesS) }, s.workoutDays(), s.loads(),
                s.dailyData(), food, GoalTargets(g.primary_goal, g.kcal_train, g.kcal_rest, g.protein_g)))
        }
        if (onlyIfMissing && rep.metrics.runs == 0 && rep.metrics.workouts == 0 && food.isEmpty()) return null
        save(CoachReport(id, end, scope, null, CoreJson.encodeToString(rep.metrics), CoreJson.encodeToString(rep), old?.ai_text, updated_at = old?.updated_at.orEmpty()))
        return rep
    }

    /** Naponkénti kalória és fehérje a naplóból. */
    suspend fun foodDays(from: String): List<FoodDay> {
        val lookup = foodLookup()
        return dao.foodLogs(from).first().groupBy { it.date }.map { (d, ls) -> Nutrition.total(ls.mapNotNull { lookup(it) }).let { FoodDay(d, it.kcal, it.protein) } }.sortedBy { it.date }
    }

    suspend fun foodLookup(): (FoodLog) -> FoodAmount? = resolver(dao.foods().first(), dao.recipes().first(), dao.recipeItems().first())

    /** A mai tanácsok; ami ma új, bekerül a naplóba, hogy egy hétig ne ismétlődjön. */
    suspend fun advice(): List<Finding> {
        val s = snapshot()
        val t = today()
        val log = dao.adviceLog(addDays(t, -7))
        val fs = withContext(Dispatchers.Default) {
            Coach.dailyAdvice(AdviceInput(t, s.runsAsc.map { r -> val m = s.metricsOf(r); AdviceRun(r.id, localDate(r.start_time), r.run_type, r.distance_m, m.avgCadence, m.avgHr, m.z2Pace) },
                s.workoutDays(), s.dailyData(), s.loads(), log.map { LogEntry(it.date, it.rule_id) }))
        }
        for (f in fs) if (log.none { it.date == t && it.rule_id == f.rule }) save(AdviceLog(uid("advice", "$t:${f.rule}"), t, f.rule, f.text))
        return fs
    }

    companion object { const val SEED_VERSION = 1 }
}

fun WorkoutSet.core() = SetData(reps, weight_kg, duration_s, distance_m, rir)
fun PlanRow.core() = PlanDay(date, type, null, template_id, parse<RunPlan>(run_plan))

/** Naplósor → étel és gramm; a receptet 100 g-ra számolt ételként kezeli. */
fun resolver(foods: List<Food>, recipes: List<Recipe>, items: List<RecipeItem>): (FoodLog) -> FoodAmount? {
    val fs = foods.associateBy { it.id }
    val rs = recipes.associate { r -> r.id to recipeFood(r, items, fs) }
    return { l -> (l.food_id?.let { fs[it]?.data() } ?: l.recipe_id?.let { rs[it] })?.let { FoodAmount(it, l.grams) } }
}

fun recipeFood(r: Recipe, items: List<RecipeItem>, foods: Map<String, Food>): FoodData {
    val p = Nutrition.recipePer100(items.filter { it.recipe_id == r.id }.mapNotNull { i -> foods[i.food_id]?.let { FoodAmount(it.data(), i.grams) } })
    return FoodData(r.id, r.name, "recept", p.kcal, p.protein, p.carbs, p.fat, p.fiber, p.salt, portionLabel = "${rint(p.totalG / max(1.0, r.servings))} g adag")
}
