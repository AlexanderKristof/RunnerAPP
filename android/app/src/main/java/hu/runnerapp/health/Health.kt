package hu.runnerapp.health

import android.content.Context
import androidx.health.connect.client.HealthConnectClient
import androidx.health.connect.client.HealthConnectFeatures
import androidx.health.connect.client.permission.HealthPermission
import androidx.health.connect.client.records.*
import androidx.health.connect.client.records.metadata.DataOrigin
import androidx.health.connect.client.request.AggregateRequest
import androidx.health.connect.client.request.ReadRecordsRequest
import androidx.health.connect.client.time.TimeRangeFilter
import hu.runnerapp.core.*
import hu.runnerapp.data.*
import java.time.Duration
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.encodeToString

class HealthResult(val matched: Int = 0, val imported: Int = 0, val text: String, val days: Int = 0)

/** Health Connect: a Fit3 adatai a Samsung Healthen át ide érkeznek. */
class Health(private val ctx: Context, private val repo: Repo, private val recording: () -> Boolean = { false }) {
    private val lock = Mutex()
    private val zone get() = ZoneId.systemDefault()

    /** ok / update (frissíteni vagy telepíteni kell) / none */
    fun status(): String = when (HealthConnectClient.getSdkStatus(ctx)) { HealthConnectClient.SDK_AVAILABLE -> "ok"; HealthConnectClient.SDK_UNAVAILABLE_PROVIDER_UPDATE_REQUIRED -> "update"; else -> "none" }

    private val client by lazy { HealthConnectClient.getOrCreate(ctx) }
    private fun feature(f: Int) = client.features.getFeatureStatus(f) == HealthConnectFeatures.FEATURE_STATUS_AVAILABLE

    fun permissions(): Set<String> = BASE + listOfNotNull(
        HealthPermission.PERMISSION_READ_HEALTH_DATA_IN_BACKGROUND.takeIf { feature(HealthConnectFeatures.FEATURE_READ_HEALTH_DATA_IN_BACKGROUND) },
        HealthPermission.PERMISSION_READ_HEALTH_DATA_HISTORY.takeIf { feature(HealthConnectFeatures.FEATURE_READ_HEALTH_DATA_HISTORY) })

    suspend fun granted(): Set<String> = if (status() == "ok") client.permissionController.getGrantedPermissions() else emptySet()
    suspend fun ready() = HR in granted()

    private suspend inline fun <reified T : Record> read(a: Instant, b: Instant, origin: Set<DataOrigin> = emptySet()): List<T> {
        val out = mutableListOf<T>()
        var token: String? = null
        do {
            val r = client.readRecords(ReadRecordsRequest(T::class, TimeRangeFilter.between(a, b), origin, pageToken = token))
            out += r.records
            token = r.pageToken
        } while (token != null)
        return out
    }

    private class Body(val hr: List<Sample>, val cad: List<Sample>, val steps: Int?)

    private suspend fun body(a: Instant, b: Instant): Body {
        fun t(i: Instant) = Duration.between(a, i).toMillis() / 1000.0
        val g = granted()
        val hr = if (HR !in g) emptyList() else read<HeartRateRecord>(a.minusSeconds(120), b.plusSeconds(120)).flatMap { it.samples }.map { Sample(t(it.time), it.beatsPerMinute.toDouble()) }.sortedBy { it.t }
        if (STEPS !in g) return Body(hr, emptyList(), null)
        var cad = read<StepsCadenceRecord>(a, b).flatMap { it.samples }.map { Sample(t(it.time), it.rate) }.sortedBy { it.t }
        if (cad.size < 5) {
            // több forrásból (telefon, óra) ugyanaz a lépés kétszer jönne: egyet választunk, a Samsung Healtht előnyben
            val by = read<StepsRecord>(a, b).groupBy { it.metadata.dataOrigin.packageName }
            val src = by[SAMSUNG] ?: by.values.maxByOrNull { it.size }.orEmpty()
            cad = HrMatch.cadence(src.map { Steps(t(it.startTime), t(it.endTime), it.count) })
        }
        val steps = client.aggregate(AggregateRequest(setOf(StepsRecord.COUNT_TOTAL), TimeRangeFilter.between(a, b)))[StepsRecord.COUNT_TOTAL]
        return Body(hr, cad, steps?.toInt()?.takeIf { it > 0 })
    }

    /** Pulzus és kadencia hozzápárosítása egy saját GPS-futáshoz. true, ha a futás nagy részéhez megvan a pulzus. */
    suspend fun match(run: Run): Boolean = lock.withLock {
        if (!ready()) return false
        val pts = repo.dao.points(run.id)?.let { RunAnalysis.unpack(it.data) } ?: return false
        val b = body(parseInstant(run.start_time), parseInstant(run.end_time))
        if (b.hr.isEmpty() && b.cad.isEmpty()) return false
        val merged = HrMatch.merge(pts, b.hr, b.cad, keep = true)
        val ok = HrMatch.coverage(merged) >= 0.8
        val steps = maxOf(b.steps ?: 0, run.steps ?: 0).takeIf { it > 0 }
        if (merged != pts || steps != run.steps || ok) {
            repo.save(RunPoint(uid("points", run.id), run.id, RunAnalysis.pack(merged), updated_at = repo.dao.points(run.id)?.updated_at.orEmpty()), run.copy(steps = steps, hr_matched = if (ok) 1 else 0))
            repo.processRun(run.id)
        }
        ok
    }

    /** A még pulzus nélküli friss futások párosítása. */
    suspend fun matchRecent(): Int {
        if (status() != "ok" || !ready()) return 0
        val from = ISO_UTC.format(Instant.now().minus(Duration.ofDays(2)))
        return repo.dao.runs().first().filter { it.source == "APP_GPS" && it.hr_matched == 0 && it.start_time >= from }.count { match(it) }
    }

    /** Az óra adatai részletekben is érkezhetnek: a friss, átvett futások hiányzó pulzusát és lépéseit utólag pótolja. */
    suspend fun completeRuns(): Int = lock.withLock {
        if (!ready()) return 0
        val from = ISO_UTC.format(Instant.now().minus(Duration.ofDays(7)))
        repo.dao.runs().first().filter { (it.source == "HEALTH_CONNECT" || (it.source == "MANUAL" && it.avg_hr == null)) && it.start_time >= from && (it.hr_matched == 0 || it.avg_cadence == null) }.count { r ->
            val x = body(parseInstant(r.start_time), parseInstant(r.end_time)); val hr = HrMatch.inside(x.hr, r.duration_s); val new = HrMatch.fill(r, hr, x.steps)
            val better = new.avg_hr != r.avg_hr || new.steps != r.steps
            if (better) {
                val pts = repo.points(r.id)
                if (pts.size >= 2) repo.save(RunPoint(uid("points", r.id), r.id, RunAnalysis.pack(HrMatch.merge(pts, hr, x.cad)), updated_at = repo.dao.points(r.id)?.updated_at.orEmpty()))
                repo.save(new); repo.processRun(r.id, hr)
            }
            better
        }
    }

    /** Az órán rögzített futások és séták átvétele; amit az app maga vett fel, vagy már megvan, kimarad. */
    suspend fun importRuns(days: Long = 90): Int = lock.withLock {
        val g = granted()
        if (EXERCISE !in g || recording()) return 0 // épp rögzítjük: mentés után a sajátunk marad meg, ne legyen kétszer
        val end = Instant.now()
        val back = if (HealthPermission.PERMISSION_READ_HEALTH_DATA_HISTORY in g) days else minOf(days, 29)
        var n = 0
        for (e in read<ExerciseSessionRecord>(end.minus(Duration.ofDays(back)), end)) {
            val type = runType(e.exerciseType) ?: continue
            val a = ISO_UTC.format(e.startTime); val b = ISO_UTC.format(e.endTime)
            if (repo.dao.runBySource(e.metadata.id) != null || repo.dao.runs().first().any { it.start_time < b && it.end_time > a }) continue
            val x = body(e.startTime, e.endTime)
            val agg = client.aggregate(AggregateRequest(listOfNotNull(DistanceRecord.DISTANCE_TOTAL.takeIf { DISTANCE in g }, TotalCaloriesBurnedRecord.ENERGY_TOTAL.takeIf { KCAL in g }).toSet().ifEmpty { continue }, TimeRangeFilter.between(e.startTime, e.endTime)))
            val route = (e.exerciseRouteResult as? ExerciseRouteResult.Data)?.exerciseRoute
            val pts = route?.let { points(it, e.startTime, x) }.orEmpty()
            val dist = agg[DistanceRecord.DISTANCE_TOTAL]?.inMeters ?: 0.0
            val dur = Duration.between(e.startTime, e.endTime).seconds.toDouble()
            // futópadnál, szobakerékpárnál és úszásnál gyakran nincs táv: ott az idő számít
            if (pts.size < 2 && dist < 200 && (Conf.sport(type).let { it == "run" || it == "walk" } || dur < 300)) continue
            val hr = HrMatch.inside(x.hr, dur)
            repo.saveRun(HrMatch.fill(Run(start_time = a, end_time = b, distance_m = dist, duration_s = dur, moving_time_s = dur,
                kcal = agg[TotalCaloriesBurnedRecord.ENERGY_TOTAL]?.inKilocalories?.let { rnd(it) }, run_type = type, source = "HEALTH_CONNECT", source_id = e.metadata.id, hr_matched = 0, note = e.title.orEmpty()), hr, x.steps), pts, hr)
            n++
        }
        n
    }

    private fun points(r: ExerciseRoute, start: Instant, b: Body) = HrMatch.merge(r.route.map { Point(Duration.between(start, it.time).toMillis() / 1000.0, it.latitude, it.longitude, it.altitude?.inMeters) }.sortedBy { it.t }, b.hr, b.cad)

    /** Útvonal, amihez a felhasználó külön engedélyt adott. */
    suspend fun attachRoute(run: Run, r: ExerciseRoute) = lock.withLock {
        val a = parseInstant(run.start_time)
        val pts = points(r, a, body(a, parseInstant(run.end_time)))
        if (pts.size >= 2) { repo.save(RunPoint(uid("points", run.id), run.id, RunAnalysis.pack(pts))); repo.processRun(run.id) }
    }

    /** Lépésszám, alvás és nyugalmi pulzus naponta; visszaadja, hány nap változott. */
    suspend fun importDaily(days: Long = 14): Int = lock.withLock {
        val g = granted(); var n = 0
        val have = repo.dao.daily().first().associateBy { it.date }
        for (i in 0 until days) {
            val d = LocalDate.now().minusDays(i)
            val a = d.atStartOfDay(zone).toInstant(); val b = minOf(d.plusDays(1).atStartOfDay(zone).toInstant(), Instant.now())
            val steps = if (STEPS in g) client.aggregate(AggregateRequest(setOf(StepsRecord.COUNT_TOTAL), TimeRangeFilter.between(a, b)))[StepsRecord.COUNT_TOTAL]?.toInt() else null
            // az éjszakát az ébredés napjához számoljuk
            val sleep = if (SLEEP in g) read<SleepSessionRecord>(a.minus(Duration.ofHours(12)), b).filter { it.endTime > a && it.endTime <= b }.groupBy { it.metadata.dataOrigin.packageName }.let { m -> (m[SAMSUNG] ?: m.values.firstOrNull()).orEmpty() }.takeIf { it.isNotEmpty() } else null
            val min = sleep?.sumOf { asleep(it) }?.toInt()?.takeIf { it > 0 }; val night = min?.let { CoreJson.encodeToString(sleepData(sleep.maxBy { asleep(it) }, zone)) }
            val rest = if (REST in g) read<RestingHeartRateRecord>(a, b).lastOrNull()?.beatsPerMinute?.toDouble() else null
            val old = have[d.toString()]
            if ((steps != null && steps > (old?.steps ?: 0)) || (min != null && (min != old?.sleep_min || night != old.sleep)) || (rest != null && rest != old?.resting_hr)) {
                repo.editDaily(d.toString()) { it.copy(steps = listOfNotNull(steps, it.steps).maxOrNull(), sleep_min = min ?: it.sleep_min, sleep = night ?: it.sleep, resting_hr = rest ?: it.resting_hr) }
                n++
            }
        }
        n
    }

    private fun asleep(s: SleepSessionRecord): Long {
        val total = Duration.between(s.startTime, s.endTime).toMinutes()
        val awake = s.stages.filter { it.stage == SleepSessionRecord.STAGE_TYPE_AWAKE || it.stage == SleepSessionRecord.STAGE_TYPE_OUT_OF_BED || it.stage == SleepSessionRecord.STAGE_TYPE_AWAKE_IN_BED }.sumOf { Duration.between(it.startTime, it.endTime).toMinutes() }
        return total - awake
    }

    /** Hol tart az alvás útja: "none" (nincs Health Connect), "perm" (itt nincs engedély), "empty" (a Samsung Health nem adott át), vagy az utolsó éjszaka napja. */
    suspend fun sleepState(): String = runCatching {
        if (status() != "ok") "none" else if (SLEEP !in granted()) "perm"
        else read<SleepSessionRecord>(Instant.now().minus(Duration.ofDays(29)), Instant.now()).maxOfOrNull { it.endTime }?.let { it.atZone(zone).toLocalDate().toString() } ?: "empty"
    }.getOrDefault("none")

    /** Minden egyben; hibánál (pl. visszavont engedély) érthető üzenettel. */
    suspend fun refresh(days: Long = 90): HealthResult = try {
        if (status() != "ok" || granted().isEmpty()) HealthResult(text = "Nincs engedély a Health Connect olvasásához.") else {
            // elöl a napi adatok: ha egy futás olvasása hibázik, az alvás és a lépés akkor is megjön
            val k = importDaily(minOf(days, 14)); val m = matchRecent() + completeRuns(); val n = importRuns(days)
            HealthResult(m, n, listOfNotNull(if (k > 0) "$k nap lépés-, alvás- vagy pulzusadata frissült" else null, if (m > 0) "$m edzéshez új pulzus- vagy lépésadat jött" else null, if (n > 0) "$n futás vagy séta átvéve" else null).joinToString(", ").ifEmpty { "Nincs új adat" } + ".", k)
        }
    } catch (e: Exception) {
        if (e is kotlinx.coroutines.CancellationException) throw e
        HealthResult(text = "Nem sikerült olvasni a Health Connectből: ${e.message ?: e.javaClass.simpleName}")
    }

    companion object {
        private val LOCAL = java.time.format.DateTimeFormatter.ofPattern("yyyy-MM-dd'T'HH:mm")

        /** Egy alvás a saját alakunkban: helyi idő, szakaszok percben a lefekvéstől. */
        fun sleepData(s: SleepSessionRecord, zone: ZoneId): SleepData {
            fun at(t: Instant) = Duration.between(s.startTime, t).toMinutes().toInt()
            fun local(t: Instant, o: java.time.ZoneOffset?) = LOCAL.format(t.atZone(o ?: zone))
            val st = s.stages.sortedBy { it.startTime }.map { x -> SleepStage(at(x.startTime), at(x.endTime), when (x.stage) {
                SleepSessionRecord.STAGE_TYPE_DEEP -> "deep"; SleepSessionRecord.STAGE_TYPE_REM -> "rem"; SleepSessionRecord.STAGE_TYPE_LIGHT -> "light"
                SleepSessionRecord.STAGE_TYPE_AWAKE, SleepSessionRecord.STAGE_TYPE_OUT_OF_BED, SleepSessionRecord.STAGE_TYPE_AWAKE_IN_BED -> "awake"; else -> "sleep"
            }) }.filter { it.b > it.a }
            return SleepData(local(s.startTime, s.startZoneOffset), local(s.endTime, s.endZoneOffset), at(s.endTime), st)
        }

        /** Az óra edzéstípusából a sajátunk; null, amit nem veszünk át. */
        fun runType(t: Int): String? = when (t) {
            ExerciseSessionRecord.EXERCISE_TYPE_RUNNING -> "EASY"
            ExerciseSessionRecord.EXERCISE_TYPE_RUNNING_TREADMILL -> "TREADMILL"
            ExerciseSessionRecord.EXERCISE_TYPE_BIKING, ExerciseSessionRecord.EXERCISE_TYPE_BIKING_STATIONARY -> "BIKE"
            ExerciseSessionRecord.EXERCISE_TYPE_SWIMMING_POOL, ExerciseSessionRecord.EXERCISE_TYPE_SWIMMING_OPEN_WATER -> "SWIM"
            ExerciseSessionRecord.EXERCISE_TYPE_WALKING, ExerciseSessionRecord.EXERCISE_TYPE_HIKING -> "WALK"
            else -> null
        }

        private const val SAMSUNG = "com.sec.android.app.shealth"
        private val HR = HealthPermission.getReadPermission(HeartRateRecord::class)
        private val STEPS = HealthPermission.getReadPermission(StepsRecord::class)
        private val EXERCISE = HealthPermission.getReadPermission(ExerciseSessionRecord::class)
        private val DISTANCE = HealthPermission.getReadPermission(DistanceRecord::class)
        private val KCAL = HealthPermission.getReadPermission(TotalCaloriesBurnedRecord::class)
        private val SLEEP = HealthPermission.getReadPermission(SleepSessionRecord::class)
        private val REST = HealthPermission.getReadPermission(RestingHeartRateRecord::class)
        private val BASE = setOf(HR, STEPS, EXERCISE, DISTANCE, KCAL, SLEEP, REST, HealthPermission.getReadPermission(SpeedRecord::class))
    }
}
