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
import kotlinx.coroutines.flow.MutableStateFlow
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
import kotlinx.serialization.json.jsonPrimitive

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

class RunView(val run: Run, val points: List<Point>, val metrics: RunMetrics, val report: RunReport)

/** Az egész adatbázisból egyszer kiolvasott állapot a coach és a tervező számára. */
class Snapshot(
    val profile: ProfileRow?, val goal: Goal?, all: List<Run>, val metrics: Map<String, RunMetrics>, val sessions: List<WorkoutSession>, val sets: List<WorkoutSet>,
    val exercises: Map<String, Exercise>, val daily: List<Daily>,
) {
    /** Más mozgás és hibás mérés nem torzíthatja a futások átlagait, rekordjait és a tervet, ezért külön listák. */
    val runs = all.filter { counts(it) }
    val walks = all.filter { Conf.isWalk(it.run_type) }
    /** Kerékpár, úszás, táv nélküli futópad és a futásnak túl gyors mérés. */
    val others = all.filter { !counts(it) && !Conf.isWalk(it.run_type) }

    /** Futásnak számít-e: kinti futás vagy megadott sebességű futópad, hihető tempóval. */
    fun counts(r: Run) = Conf.isRun(r.run_type) && metrics[r.id]?.odd != true && (Conf.sport(r.run_type) == "run" || r.distance_m >= 10)
    val maxHr get() = profile?.max_hr ?: profile?.takeIf { it.birth_year > 0 }?.let { Profile.estMaxHr(LocalDate.now().year - it.birth_year) } ?: Conf.n("default_max_hr")
    val bounds get() = Profile.hrBounds(maxHr, profile?.resting_hr)
    val weight get() = daily.lastOrNull { (it.weight_kg ?: 0.0) > 0 }?.weight_kg ?: Conf.v("default_weight")
    val setsBySession = sets.groupBy { it.session_id }
    fun metricsOf(r: Run): RunMetrics = metrics[r.id] ?: RunAnalysis.summaryOnly(max(1.0, r.distance_m), max(1.0, r.duration_s), r.moving_time_s, r.avg_hr, r.max_hr, r.avg_cadence, r.steps, r.elevation_gain_m, r.kcal)

    /** Amilyennek az elemzés felismerte a futást; amíg nincs elemzés, a mentett típus. */
    fun actual(r: Run): String = metrics[r.id]?.actualType ?: r.run_type

    /** Futások időrendben. */
    val runsAsc = runs.sortedBy { it.start_time }

    fun loads(): List<LoadDay> = (others + walks + runsAsc).map { LoadDay(localDate(it.start_time), RunAnalysis.load(metricsOf(it).zonesS, metricsOf(it).durationS, actual(it))) } +
        sessions.mapNotNull { s -> setsBySession[s.id]?.size?.let { LoadDay(s.date, it * Conf.v("set_load")) } }

    fun workoutDays(): List<WorkoutDay> = sessions.mapNotNull { s -> setsBySession[s.id]?.let { ss -> WorkoutDay(s.date, ss.size, ss.sumOf { (it.reps ?: 0) * (it.weight_kg ?: 0.0) }) } }
    fun dailyData() = daily.map { DailyData(it.date, it.weight_kg, it.resting_hr, it.sleep_min, it.bloat_1_5, it.unwell, it.steps) }
    fun unwell(date: String = today()) = daily.any { it.unwell != 0 && daysBetween(it.date, date) in 0..1 }

    /** Az 5 km-es becslés a legutóbbi jó adatból: az utóbbi 8 hét legjobbja, különben a profilban megadott futás. */
    fun est5k(): Double {
        val recent = runs.filter { daysBetween(localDate(it.start_time), today()) in 0..Conf.n("baseline_days") && it.distance_m >= 2000 }
            .map { Profile.est5k(it.distance_m, it.duration_s, it.avg_hr, maxHr, profile?.resting_hr) }.sorted()
        if (recent.isNotEmpty()) return recent[recent.size / 4] // nem a legjobb: egy hibás mérés ne torzítson
        val l = parse<LastRun>(profile?.last_run)
        return if (l != null && l.distanceM > 0 && l.durationS > 0) Profile.est5k(l.distanceM, l.durationS, l.avgHr, maxHr, profile?.resting_hr) else Conf.v("default_5k_s")
    }

    /** Az utóbbi hetek sorozatai gyakorlatonként, a megadott napig. */
    fun recentMuscles(date: String = today()) = sessions.filter { val a = daysBetween(it.date, date); a >= 0 && a < Conf.v("balance_days") }.flatMap { setsBySession[it.id].orEmpty() }.groupBy { it.exercise_id }
        .mapNotNull { (id, ss) -> exercises[id]?.let { MuscleItem(it.pattern, strings(it.primary_muscles), strings(it.secondary_muscles), ss.size.toDouble()) } }

    /** Séták közvetlenül a futás előtt vagy után. */
    fun walksNear(r: Run): List<NearWalk> = if (r.end_time.isEmpty()) emptyList() else walks.filter { it.end_time.isNotEmpty() && it.id != r.id }.flatMap { w ->
        fun gap(a: String, b: String) = java.time.Duration.between(parseInstant(a), parseInstant(b)).toMillis() / 1000.0
        listOf("before" to gap(w.end_time, r.start_time), "after" to gap(r.end_time, w.start_time)).filter { it.second >= -60 && it.second <= Conf.v("walk_gap_min") * 60 }
            .map { (role, g) -> NearWalk(role, max(0.0, g / 60), w.distance_m, w.duration_s, w.avg_hr, w.avg_cadence, w.kcal) }
    }
}

class Repo(private val ctx: Context, val db: AppDb, val settings: Settings) {
    val dao = db.dao()
    internal val planLock = Mutex()

    /** Minden változásnál nő: a képernyők ebből tudják, hogy a küszöbök vagy a listák módosultak. */
    val config = MutableStateFlow(0)
    private var applied: List<Pair<String, String>>? = null

    // --- beállítások: soronként egy felülírt küszöb (v:kulcs) vagy lista (l:név), így két eszköz módosítása nem írja felül egymást ---
    fun applyConfig(rows: List<SettingRow>) = synchronized(config) {
        val now = rows.map { it.key to it.value }
        if (now == applied) return@synchronized
        fun part(kind: String) = rows.filter { it.key.startsWith(kind) }.associate { r -> r.key.drop(2) to runCatching { CoreJson.parseToJsonElement(r.value).plain() }.getOrNull() }
        Conf.apply(mapOf("values" to part("v:"), "lists" to part("l:")))
        applied = now
        config.value++
    }

    /** kind: v (küszöb) vagy l (lista); null: vissza az alapértékre. */
    suspend fun setConfig(kind: String, key: String, value: Any?) {
        val row = SettingRow(uid("setting", "$kind:$key"), "$kind:$key", toJson(value).toString(), updated_at = dao.overrides().first().firstOrNull { it.key == "$kind:$key" }?.updated_at.orEmpty())
        if (value == null) delete(row) else save(row)
        applyConfig(dao.overrides().first())
    }

    suspend fun resetConfig() {
        delete(*dao.overrides().first().filter { it.key.startsWith("v:") || it.key.startsWith("l:") }.toTypedArray())
        applyConfig(dao.overrides().first())
    }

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
            // a régi, semmitmondó gyári nevek cseréje; amit átneveztél, az marad
            o["workout_templates"]?.jsonArray?.forEach { r -> fun x(k: String) = (r as JsonObject).getValue(k).jsonPrimitive.content
                db.openHelper.writableDatabase.execSQL("UPDATE workout_templates SET name=?, note=? WHERE id=? AND name IN ('A edzés','B edzés','Push','Pull','Legs','Felsőtest','Alsótest')", arrayOf(x("name"), x("note"), x("id"))) }
        }
        settings.update { it.copy(seedVersion = SEED_VERSION) }
    }

    suspend fun snapshot(): Snapshot = withContext(Dispatchers.Default) {
        applyConfig(dao.overrides().first())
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
    class Analysis(val run: Run, val metrics: RunMetrics, val report: RunReport, val points: List<Point>)

    /** Futás, mérőszámok és jelentés a mostani adatokból, mentés nélkül. Hiányzó adatnál is elkészül. */
    suspend fun buildReport(runId: String, s: Snapshot, hr: List<hu.runnerapp.health.Sample> = emptyList()): Analysis? = withContext(Dispatchers.Default) {
        val old = dao.run(runId).first() ?: return@withContext null
        val kind = Conf.sport(old.run_type)
        val pts = if (kind == "treadmill") emptyList() else points(runId) // futópadon a GPS csak zajt mér
        var m = RunAnalysis.analyze(pts, s.bounds, s.weight, old.steps, Conf.runType(old.run_type).d("kcal")!!, kind)
        val run = (if (m == null) old else old.copy(
            distance_m = m.distanceM, duration_s = m.durationS, moving_time_s = m.movingTimeS, avg_hr = m.avgHr ?: old.avg_hr, max_hr = m.maxHr ?: old.max_hr,
            avg_cadence = m.avgCadence ?: old.avg_cadence, elevation_gain_m = m.elevationGainM ?: old.elevation_gain_m.takeIf { _ -> !m!!.altBad }, kcal = old.kcal ?: m.kcal)
            // itt a pulzus csak a pontokból jöhet: a korábbi töredékes átlag ne maradjon
            .let { if (m!!.avgHr == null && old.source in setOf("APP_GPS", "GPX")) it.copy(avg_hr = null, max_hr = null) else it })
            .let { it.copy(avg_cadence = RunAnalysis.realCadence(it.distance_m, it.moving_time_s.takeIf { t -> t > 0 } ?: it.duration_s, it.avg_cadence)) }
        // a részletes adatot már töröltük: a mentett elemzés számai érvényesek
        val kept = if (m == null && dao.points(runId)?.data == "") s.metrics[runId]?.takeIf { it.bestEfforts.isNotEmpty() || it.splits.isNotEmpty() } else null
        if (m == null) m = kept ?: summary(old).copy(zonesS = if (old.avg_hr == null) null else hu.runnerapp.health.HrMatch.zones(hr, s.bounds) ?: s.metrics[runId]?.zonesS)
        if (kept == null) m = m.copy(proof = RunAnalysis.proof(ProofIn(kind, run.source, run.distance_m, run.duration_s, run.steps, run.avg_hr, run.hr_matched, s.bounds[0], run.source_id == "mock", m.odd), pts))
        m = m.copy(kcal = run.kcal ?: m.kcal) // amit az óra mért, az az igazság
        val date = localDate(run.start_time)
        val walk = !Conf.isRun(run.run_type) || m.odd || (kind == "treadmill" && m.distanceM < 10)
        val before = s.runsAsc.filter { it.start_time < run.start_time }
        val past = if (m.odd) emptyList() else if (walk) (if (kind == "walk") s.walks else s.others.filter { it.run_type == run.run_type }).filter { it.start_time < run.start_time }.sortedBy { it.start_time } else before
        val days = dao.planDays(date, addDays(date, 7)).first()
        val main = s.runs.filter { localDate(it.start_time) == date }.maxByOrNull { it.distance_m }?.id ?: runId
        val g = s.goal
        val food = g?.let {
            val kt = kcalTarget(it, days.firstOrNull { d -> d.date == date })
            val f = foodDays(date).firstOrNull { d -> d.date == date }
            FoodState(kt.toDouble(), it.protein_g.toDouble(), if (kt == it.kcal_train) max(0, it.kcal_train - it.kcal_rest).toDouble() else 0.0, f?.kcal, f?.protein)
        }
        val loads = s.loads().filter { it.date <= date }
        val rep = Coach.runReport(RunReportInput(
            run.run_type, date, m, s.bounds, s.profile?.resting_hr, s.maxHr, past.map { x -> PastRun(x.id, localDate(x.start_time), s.actual(x), s.metricsOf(x).copy(segments = emptyList(), pauses = emptyList(), intervals = emptyList())) },
            if (walk) emptyMap() else RunAnalysis.records(before.map { Triple(it.id, it.start_time, s.metricsOf(it)) }).filterKeys { it != "longest" && it != "top" }.mapValues { it.value.value },
            s.unwell(date), if (s.runs.any { it.id == runId } || walk) loads else loads + LoadDay(date, RunAnalysis.load(m.zonesS, m.durationS, run.run_type)), g?.primary_goal.orEmpty(),
            days.firstOrNull { it.date == date && it.type == "RUN" }?.takeIf { !walk && main == runId }?.core()?.runPlan, days.filter { it.date > date }.map { PlannedDay(it.date, it.type, it.core().runPlan, it.status == "done") },
            if (walk) emptyList() else s.walksNear(run), food, s.weight, s.dailyData().filter { it.date <= date }, if (s.runs.isNotEmpty() || !s.profile?.last_run.isNullOrBlank()) Profile.paceZones(s.est5k()) else null, pts.size > 1 || kept != null,
            localDateTime(run.start_time).let { it.hour * 60 + it.minute }))
        Analysis(run, m.copy(actualType = rep.actual), rep, pts)
    }

    private fun summary(r: Run) = RunAnalysis.summaryOnly(max(1.0, r.distance_m), max(1.0, r.duration_s), r.moving_time_s, r.avg_hr, r.max_hr, r.avg_cadence, r.steps, r.elevation_gain_m, r.kcal)

    suspend fun points(runId: String): List<Point> = dao.points(runId)?.let { runCatching { RunAnalysis.unpack(it.data) }.getOrNull() }.orEmpty()

    private suspend fun reportRow(a: Analysis): CoachReport {
        val id = uid("report", "RUN:${a.run.id}")
        val old = dao.report(id).first()
        return CoachReport(id, localDate(a.run.start_time), "RUN", a.run.id, CoreJson.encodeToString(a.metrics), CoreJson.encodeToString(a.report), old?.ai_text, updated_at = old?.updated_at.orEmpty())
    }

    /** Elemzés, részidők, összesítők és Coach-jelentés újraszámolása egy futáshoz. */
    suspend fun processRun(runId: String, hr: List<hu.runnerapp.health.Sample> = emptyList(), around: Boolean = true) {
        val s = snapshot()
        val a = buildReport(runId, s, hr) ?: return
        save(a.run, *a.metrics.splits.map { RunSplit(uid("split", "$runId:${it.km}"), runId, it.km, it.distanceM, it.durationS, it.avgHr, it.avgCadence) }.toTypedArray(), reportRow(a))
        // a mért maximum felülírja a becslést, ha legalább két pontban elérte (egy kiugró érték ne)
        val peak = a.points.mapNotNull { it.hr }.sortedDescending().getOrNull(1)
        val prof = s.profile
        if (peak != null && prof != null && peak > s.maxHr && peak <= 225) save(prof.copy(max_hr = rint(peak), max_hr_measured = 1))
        if (around && Conf.isWalk(a.run.run_type)) { // a séta a mellette lévő futás bemelegítése vagy levezetése is lehet
            val n = snapshot()
            val d = localDate(a.run.start_time)
            n.runs.filter { kotlin.math.abs(daysBetween(localDate(it.start_time), d)) <= 1 && n.walksNear(it).isNotEmpty() }.forEach { freshReport(it.id) }
        }
    }

    /** A jelentés a mostani adatokkal és beállításokkal; csak akkor ment, ha változott. */
    suspend fun freshReport(runId: String): Analysis? {
        val a = buildReport(runId, snapshot()) ?: return null
        if (parse<RunReport>(dao.report(uid("report", "RUN:$runId")).first()?.findings) != a.report) save(reportRow(a))
        return a
    }

    /** A régebbi változat által írt futásjelentések újraszámolása, a legrégebbi futástól. */
    suspend fun upgradeReports() {
        val known = dao.reports().first().filter { it.scope == "RUN" }.associate { it.ref_id to (parse<RunReport>(it.findings)?.v ?: 0) }
        dao.runs().first().sortedBy { it.start_time }.filter { (known[it.id] ?: 0) < Coach.VERSION }.forEach { processRun(it.id, around = false) }
    }

    /** A Coach javaslatának átvezetése a heti tervbe; visszaadja a megváltozott napot. */
    suspend fun applyChange(runId: String): String? {
        val c = buildReport(runId, snapshot())?.report?.change ?: return null
        val extra = dao.planDays(c.date, c.date).first().firstOrNull()?.takeIf { it.type == "RUN" && c.toType != "REST" }?.template_id  // a futás melletti edzés marad
        setPlanDay(PlanDay(c.date, c.toType.takeIf { it == "REST" } ?: "RUN", templateId = extra, runPlan = c.runPlan))
        return c.date
    }

    suspend fun saveRun(run: Run, points: List<Point>, hr: List<hu.runnerapp.health.Sample> = emptyList()): String {
        if (points.size >= 2) save(run, RunPoint(uid("points", run.id), run.id, RunAnalysis.pack(points))) else save(run)
        val kind = Conf.sport(run.run_type)
        if (kind != "bike" && kind != "swim") lastShoe()?.takeIf { dao.runInfo(uid("run_info", run.id)).first() == null }?.let { id -> editRunInfo(run.id) { it.copy(shoe_id = id) } }
        processRun(run.id, hr)
        if (Conf.isRun(run.run_type) && (kind == "treadmill" || snapshot().runs.any { it.id == run.id })) markPlanDone(localDate(run.start_time), "RUN")
        return run.id
    }

    suspend fun beltKcal(type: String, distanceM: Double) = rnd(Conf.runType(type).d("kcal")!! * snapshot().weight * distanceM / 1000).takeIf { it > 0 }

    /** A futópad beállított sebességéből a megtett táv. */
    suspend fun setBelt(runId: String, kmh: Double) {
        val r = dao.run(runId).first() ?: return
        val d = Belt.distance(kmh, r.duration_s)
        save(r.copy(distance_m = d, moving_time_s = r.duration_s, kcal = r.kcal.takeIf { r.source == "HEALTH_CONNECT" } ?: beltKcal(r.run_type, d)))
        processRun(runId)
    }

    suspend fun setType(runId: String, type: String) { dao.run(runId).first()?.let { save(it.copy(run_type = type)); processRun(runId) } }

    suspend fun runView(id: String): RunView? = freshReport(id)?.let { RunView(it.run, it.points, it.metrics, it.report) }

    suspend fun deleteRun(run: Run) {
        val rep = dao.report(uid("report", "RUN:${run.id}")).first()
        delete(*listOfNotNull(run, dao.points(run.id), rep, dao.runInfo(uid("run_info", run.id)).first()).toTypedArray())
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
        if (eq.any { it.code in setOf("barbell", "machine", "cable") }) return null
        return eq.firstOrNull { it.code == "dumbbell" }?.note?.let { Regex("(\\d+(?:[.,]\\d+)?)\\s*kg").findAll(it).map { m -> m.groupValues[1].replace(',', '.').toDouble() }.maxOrNull() }
    }

    suspend fun finishWorkout(sessionId: String, /** Elvégzettnek jelölje-e a terv edzését. */ mark: Boolean = true): String? {
        val ses = dao.session(sessionId).first() ?: return null
        val sets = dao.sets(sessionId).first()
        if (sets.isEmpty()) { delete(ses); return null }
        val done = ses.copy(end_time = ses.end_time ?: nowIso())
        save(done)
        val r = workoutReport(sessionId) ?: return null
        val id = uid("report", "WORKOUT:$sessionId")
        save(CoachReport(id, ses.date, "WORKOUT", sessionId, CoreJson.encodeToString(r.metrics), CoreJson.encodeToString(r.findings), updated_at = dao.report(id).first()?.updated_at.orEmpty()))
        if (mark) markPlanDone(ses.date, "WORKOUT", ses.template_id)
        return id
    }

    /** Az edzés jelentése a mostani adatokból. */
    suspend fun workoutReport(sessionId: String): WorkoutReport? {
        val s = snapshot()
        val ses = s.sessions.firstOrNull { it.id == sessionId } ?: return null
        val sets = s.setsBySession[sessionId]?.sortedBy { it.set_no } ?: return null
        val items = ses.template_id?.let { dao.templateItems(it).first() }.orEmpty().associateBy { it.exercise_id }
        val ex = sets.groupBy { it.exercise_id }.map { (id, ss) ->
            val e = s.exercises[id] ?: Exercise(id, name = "Törölt gyakorlat", measure_type = "reps")
            ExerciseInput(id, e.name, strings(e.primary_muscles), strings(e.secondary_muscles), e.pattern, e.measure_type, ss.map { it.core() },
                items[id]?.takeIf { it.sets > 0 && it.rep_max > 0 }?.let { PlanItem(it.sets, it.rep_min, it.rep_max) }, history(s, id, ses).map { (_, h) -> h.map { it.core() } })
        }
        val past = s.sessions.filter { it.template_id != null && it.template_id == ses.template_id && it.start_time < ses.start_time && it.id in s.setsBySession }.sortedBy { it.start_time }
            .map { x -> s.setsBySession.getValue(x.id).let { ss -> PastWorkout(ss.size, ss.sumOf { (it.reps ?: 0) * (it.weight_kg ?: 0.0) }) } }
        val tomorrow = dao.planDays(addDays(ses.date, 1), addDays(ses.date, 1)).first().firstOrNull { it.type == "RUN" }
        val dur = ses.end_time?.let { java.time.Duration.between(parseInstant(ses.start_time), parseInstant(it)).toMillis() / 1000.0 }?.takeIf { it >= 60 } // bemondott edzésnél az idő hiányozhat
        return withContext(Dispatchers.Default) {
            Strength.workoutReport(WorkoutInput(ex, s.recentMuscles(ses.date), maxWeight(), ses.date, ses.template_id?.let { dao.template(it).first()?.name }, past, dur, s.unwell(ses.date), s.weight, tomorrow?.let { it.core().runPlan?.kind ?: "EASY" }))
        }
    }

    // --- terv ---
    /** A tervből a megfelelő típusú nap lesz kész: a mai, vagy ha ma más volt a terv, a legközelebbi hasonló a héten (hogy ne duplázódjon). */
    private suspend fun markPlanDone(date: String, type: String, templateId: String? = null) {
        val ws = monday(date)
        // a futás melletti edzés: a napot a futás teszi késszé, másik nap edzését pedig nem pipálja ki
        if (type == "WORKOUT" && templateId != null && dao.planDays(date, date).first().any { it.type == "RUN" && it.template_id == templateId }) return
        dao.planDays(ws, addDays(ws, 6)).first().filter { it.type == type && it.status != "done" && kotlin.math.abs(daysBetween(it.date, date)) <= 2 }
            .minWithOrNull(compareBy({ it.date != date }, { templateId != null && it.template_id != templateId }, { kotlin.math.abs(daysBetween(it.date, date)) }))?.let { save(it.copy(status = "done")) }
    }

    fun planHistory(s: Snapshot, weekStart: String, prev: List<PlanRow>): PlanHistory {
        val km = (4 downTo 1).map { w -> s.runs.filter { val d = localDate(it.start_time); d >= addDays(weekStart, -7 * w) && d < addDays(weekStart, -7 * (w - 1)) }.sumOf { it.distance_m } / 1000 }
        val recent = s.runsAsc.filter { daysBetween(localDate(it.start_time), weekStart) in 0..28 }
        val easy = recent.filter { val t = Conf.runType(s.actual(it)); t.b("steady") && !t.b("hard") }.takeLast(3).mapNotNull { s.metricsOf(it).zonesS }.filter { it.sum() > 0 }
        val planned = prev.filter { it.type != "REST" }
        val trend = RunAnalysis.z2Trend(s.runs.map { DatedPace(localDate(it.start_time), s.metricsOf(it).z2Pace) }, weekStart)
        val first = s.runsAsc.firstOrNull()?.let { monday(localDate(it.start_time)) } ?: weekStart
        return PlanHistory(
            km, recent.lastOrNull()?.let { it.distance_m / 1000 } ?: parse<LastRun>(s.profile?.last_run)?.let { it.distanceM / 1000 }, recent.maxOfOrNull { it.distance_m / 1000 },
            if (planned.isEmpty()) 1.0 else planned.count { it.status == "done" } / planned.size.toDouble(),
            easy.size >= 2 && easy.count { it.drop(2).sum() / it.sum() > Conf.v("zone_high_share") / 100 } * 2 > easy.size, trend != null && trend <= -1, s.unwell(),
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
        // a felosztásokban szereplő kódok sablonjai: beépített kód vagy a saját sablon neve
        val all = dao.templates().first()
        val templates = Conf.items("strength_splits").flatMap { it.s("codes")!!.split(",") }.map { it.trim() }.filter { it.isNotEmpty() }.distinct()
            .mapNotNull { c -> (all.firstOrNull { it.name == c } ?: all.firstOrNull { it.id == uid("template", c) })?.let { c to it.id } }.toMap()
        val w = Planner.generate(PlanInput(weekStart, g.mode, g.primary_goal, ints(p.available_days), p.minutes_per_day.takeIf { it > 0 } ?: 60, Profile.paceZones(s.est5k()), s.bounds,
            planHistory(s, weekStart, prev), templates, keep.map { it.core() }, breaks()))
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

    /** Kézi módosítás a naptárban; az elvégzett nap kész marad. */
    suspend fun editPlanDay(day: PlanDay) {
        val old = dao.planDays(day.date, day.date).first().firstOrNull()
        save(day.row(old, 1).copy(status = if (old?.status == "done" && old.type == day.type) "done" else ""))
    }

    internal fun PlanDay.row(old: PlanRow?, edited: Int) = PlanRow(uid("plan_day", date), date, type, templateId, runPlan?.let { CoreJson.encodeToString(it) }, "", edited, updated_at = old?.updated_at.orEmpty())

    /** App indításakor: új hét terve, lezárt hét/hónap jelentése. */
    suspend fun dailyMaintenance() {
        if (dao.goal().first() == null) return
        val ws = monday()
        if (dao.generatedPlans().first().none { it.week_start == ws }) generateWeek(ws)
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
        val n = Conf.n(if (scope == "WEEK") "week_days" else "month_days")
        val food = foodDays(addDays(end, -n + 1)).filter { it.date <= end }
        val rep = withContext(Dispatchers.Default) {
            fun row(r: Run) = PeriodRun(localDate(r.start_time), s.actual(r), r.distance_m, r.duration_s, s.metricsOf(r).zonesS, s.metricsOf(r).z2Pace)
            Coach.periodReport(PeriodInput(end, n, s.runsAsc.map(::row), s.workoutDays(), s.loads(), s.dailyData(), food, GoalTargets(g.primary_goal, g.kcal_train, g.kcal_rest, g.protein_g), s.walks.map(::row),
                dao.planDays(addDays(end, -n + 1), end).first().map { PlannedDay(it.date, it.type, null, it.status == "done") }))
        }
        if (onlyIfMissing && rep.metrics.runs == 0 && rep.metrics.workouts == 0 && food.isEmpty()) return null
        save(CoachReport(id, end, scope, null, CoreJson.encodeToString(rep.metrics), CoreJson.encodeToString(rep), old?.ai_text, updated_at = old?.updated_at.orEmpty()))
        return rep
    }

    /** Naponkénti kalória és makrók a naplóból. */
    suspend fun foodDays(from: String): List<FoodDay> {
        val lookup = foodLookup()
        return dao.foodLogs(from).first().groupBy { it.date }.map { (d, ls) -> Nutrition.total(ls.mapNotNull { lookup(it) }).let { FoodDay(d, it.kcal, it.protein, it.carbs, it.fat, it.fiber, it.salt) } }.sortedBy { it.date }
    }

    /** Edzésnapon a magasabb, pihenőnapon az alacsonyabb cél. */
    fun kcalTarget(g: Goal, day: PlanRow?): Int = if (day?.type == "RUN" || day?.type == "WORKOUT") g.kcal_train else g.kcal_rest

    /** Egy nap étrendjének értékelése étkezésenként. */
    suspend fun foodReport(date: String): List<Finding> {
        val s = snapshot()
        val look = foodLookup()
        val by = dao.foodLogs(date).first().filter { it.date == date }.mapNotNull { l -> look(l)?.let { l.slot to it } }.groupBy({ it.first }) { it.second }
        val known = Conf.items("meal_slots")
        fun slot(code: String, name: String, main: Boolean) = Nutrition.total(by[code].orEmpty()).let { SlotTotal(code, name, main, it.kcal, it.protein, by[code].orEmpty().size) }
        val slots = known.map { slot(it.s("code")!!, it.s("name")!!, it.b("main")) } + (by.keys - known.map { it.s("code")!! }.toSet()).map { slot(it, "egyéb", false) }
        val g = s.goal
        val burn = (s.runs + s.walks + s.others).filter { localDate(it.start_time) == date }.sumOf { it.kcal ?: 0.0 }
        return Coach.foodReport(FoodInput(date, slots, Nutrition.total(by.values.flatten()), g?.let { kcalTarget(it, dao.planDays(date, date).first().firstOrNull()).toDouble() }, g?.protein_g?.toDouble(), g?.primary_goal.orEmpty(), burn.takeIf { it > 0 }))
    }

    /** Az utóbbi hét étrendje. */
    suspend fun foodWeek(date: String): List<Finding> {
        val s = snapshot()
        val g = s.goal
        val from = addDays(date, -6)
        val days = foodDays(from).filter { it.date <= date && it.kcal > 0 }
        val plan = dao.planDays(from, date).first().associateBy { it.date }
        return Coach.foodWeek(FoodWeekInput(date, days, s.daily.map { DatedWeight(it.date, it.weight_kg) }, g?.let { x -> mean(days.map { kcalTarget(x, plan[it.date]).toDouble() }) }, g?.protein_g?.toDouble(), g?.primary_goal.orEmpty()))
    }

    suspend fun foodLookup(): (FoodLog) -> FoodAmount? = resolver(dao.foods().first(), dao.recipes().first(), dao.recipeItems().first())

    /** A mai tanácsok; ami ma új, bekerül a naplóba, hogy egy hétig ne ismétlődjön. */
    suspend fun advice(): List<Finding> {
        val s = snapshot()
        val t = today()
        val log = dao.adviceLog(addDays(t, -Conf.n("repeat_days")))
        val food = foodDays(addDays(t, -3))
        val plan = dao.planDays(t, t).first().firstOrNull()?.let { PlannedDay(it.date, it.type, it.core().runPlan) }
        val fs = withContext(Dispatchers.Default) {
            Coach.dailyAdvice(AdviceInput(t, s.runsAsc.map { r -> val m = s.metricsOf(r); AdviceRun(r.id, localDate(r.start_time), s.actual(r), r.distance_m, m.avgCadence, m.avgHr, m.z2Pace) },
                s.workoutDays(), s.dailyData(), s.loads(), log.map { LogEntry(it.date, it.rule_id) }, food, s.goal?.protein_g?.toDouble(), s.goal?.primary_goal.orEmpty(), plan))
        }
        for (f in fs) if (f.section != "missing" && log.none { it.date == t && it.rule_id == f.rule }) save(AdviceLog(uid("advice", "$t:${f.rule}"), t, f.rule, f.text))
        return fs
    }

    companion object { const val SEED_VERSION = 3 }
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
