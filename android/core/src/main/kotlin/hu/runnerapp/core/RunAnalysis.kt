package hu.runnerapp.core

import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.util.Base64
import java.util.zip.GZIPInputStream
import java.util.zip.GZIPOutputStream
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.asin
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin
import kotlin.math.sqrt
import kotlinx.serialization.EncodeDefault
import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.Serializable

/** t: mp a rajttól; seg szünet után nő, két szegmens közti időt és távot nem számoljuk. */
@Serializable
data class Point(val t: Double, val lat: Double, val lon: Double, val alt: Double? = null, val hr: Double? = null, val cad: Double? = null, val seg: Int? = 0)

@Serializable
private data class Packed(
    val v: Int = 1, val t: List<Double>, val lat: List<Double>, val lon: List<Double>,
    val alt: List<Double?>? = null, val hr: List<Double?>? = null, val cad: List<Double?>? = null, val seg: List<Int?>? = null,
)

@Serializable
data class Split(val km: Int, val distanceM: Double, val durationS: Double, val avgHr: Double? = null, val avgCadence: Double? = null, val standS: Double? = null, val gainM: Double? = null, val lossM: Double? = null) {
    val pace get() = durationS / distanceM * 1000
}

@Serializable
data class Segment(val kind: String, val startS: Double, val endS: Double, val distanceM: Double)

@Serializable data class Rep(val n: Int, val startS: Double, val endS: Double, val distanceM: Double, val pace: Double, val avgHr: Double? = null)
@Serializable data class Pause(val atS: Double, val lenS: Double)

@OptIn(ExperimentalSerializationApi::class)
@Serializable
data class RunMetrics(
    val distanceM: Double = 0.0, val durationS: Double = 0.0, val movingTimeS: Double = 0.0, val avgPace: Double = 0.0,
    val avgHr: Double? = null, val maxHr: Double? = null, val avgCadence: Double? = null, val strideM: Double? = null,
    val elevationGainM: Double? = null, val kcal: Double? = null, val zonesS: List<Double>? = null, val decoupling: Double? = null,
    val z2Pace: Double? = null, val efficiency: Double? = null, val walkS: Double = 0.0, val standS: Double = 0.0,
    val splits: List<Split> = emptyList(), val bestEfforts: Map<String, Double> = emptyMap(),
    val fastestKm: Int? = null, val slowestKm: Int? = null, val segments: List<Segment> = emptyList(),
    val elevationLossM: Double? = null, val movingPace: Double? = null, val intervals: List<Rep> = emptyList(), val pauses: List<Pause> = emptyList(),
    /** A legnagyobb, legalább 5 mp-ig tartott sebesség; null, ha nem mérhető vagy nem hihető. */ val topKmh: Double? = null,
    /** Futva nem hihető, tartósan gyors szakasz van benne (kerékpár, autó). */ val odd: Boolean = false,
    /** A GPS-magasság ugrált, ezért nincs szintkülönbség. */ val altBad: Boolean = false,
    /** A coach által felismert típus; csak a tárolt jelentésben szerepel. */
    @EncodeDefault(EncodeDefault.Mode.NEVER) val actualType: String? = null,
    /** Összeillenek-e a futás adatai; az app tölti ki. */
    @EncodeDefault(EncodeDefault.Mode.NEVER) val proof: Proof? = null,
)

/** level: ok (igazolt), likely (valószínű) vagy üres (még hiányzik hozzá valami). */
@Serializable data class Proof(val level: String, val title: String, val text: String)

@Serializable
data class ProofIn(
    val sport: String, val source: String, val distanceM: Double = 0.0, val durationS: Double = 0.0, val steps: Int? = null, val avgHr: Double? = null, val hrMatched: Int = 0,
    val hrFloor: Int, val mock: Boolean = false, val odd: Boolean = false,
)

@Serializable
data class DatedPace(val date: String, val z2Pace: Double? = null)

data class RunRecord(val value: Double, val runId: String, val date: String)

class Series(val at: DoubleArray, val d: DoubleArray, val v: DoubleArray)

object RunAnalysis {
    val STAND_MS get() = Conf.v("stand_kmh") / 3.6
    val WALK_MS get() = Conf.v("walk_kmh") / 3.6

    fun pack(points: List<Point>): String {
        val p = Packed(1, points.map { it.t }, points.map { it.lat }, points.map { it.lon }, points.map { it.alt }, points.map { it.hr }, points.map { it.cad }, points.map { it.seg })
        val out = ByteArrayOutputStream()
        GZIPOutputStream(out).use { it.write(CoreJson.encodeToString(Packed.serializer(), p).toByteArray()) }
        return Base64.getEncoder().encodeToString(out.toByteArray())
    }

    fun unpack(data: String): List<Point> {
        val json = GZIPInputStream(ByteArrayInputStream(Base64.getDecoder().decode(data))).use { it.readBytes().decodeToString() }
        val p = CoreJson.decodeFromString(Packed.serializer(), json)
        return p.t.indices.map { Point(p.t[it], p.lat[it], p.lon[it], p.alt?.get(it), p.hr?.get(it), p.cad?.get(it), p.seg?.get(it) ?: 0) }
    }

    fun haversine(la1: Double, lo1: Double, la2: Double, lo2: Double): Double {
        val r = PI / 180
        val s1 = sin((la2 - la1) * r / 2)
        val s2 = sin((lo2 - lo1) * r / 2)
        return 2 * 6371000 * asin(min(1.0, sqrt(s1 * s1 + cos(la1 * r) * cos(la2 * r) * s2 * s2)))
    }

    /** Aktív idő, megtett táv és ±10 mp-es ablakkal simított sebesség minden pontnál. */
    fun series(points: List<Point>): Series {
        val n = points.size
        val at = DoubleArray(n)
        val d = DoubleArray(n)
        for (i in 1 until n) {
            val a = points[i - 1]
            val b = points[i]
            val same = (a.seg ?: 0) == (b.seg ?: 0)
            at[i] = at[i - 1] + if (same) max(0.0, b.t - a.t) else 0.0
            d[i] = d[i - 1] + if (same) haversine(a.lat, a.lon, b.lat, b.lon) else 0.0
        }
        val v = DoubleArray(n)
        var lo = 0
        var hi = 0
        for (i in 0 until n) {
            while (at[i] - at[lo] > 10) lo++
            while (hi + 1 < n && at[hi + 1] - at[i] <= 10) hi++
            val span = at[hi] - at[lo]
            v[i] = if (span > 0) (d[hi] - d[lo]) / span else 0.0
        }
        return Series(at, d, v)
    }

    private class Cursor(var i: Int = 1)

    private fun interp(xs: DoubleArray, ys: DoubleArray, x: Double, c: Cursor): Double {
        var i = max(1, c.i)
        while (i < xs.size - 1 && xs[i] < x) i++
        c.i = i
        val span = xs[i] - xs[i - 1]
        val f = if (span > 0) (x - xs[i - 1]) / span else 0.0
        return ys[i - 1] + f * (ys[i] - ys[i - 1])
    }

    private fun avg(points: List<Point>, at: DoubleArray, t0: Double, t1: Double, key: (Point) -> Double?): Double? {
        var s = 0.0
        var w = 0.0
        for (i in 1 until points.size) {
            val x = key(points[i]).nz() ?: continue
            if (at[i] > t0 && at[i - 1] < t1) {
                val q = min(at[i], t1) - max(at[i - 1], t0)
                s += x * q
                w += q
            }
        }
        return if (w > 0) s / w else null
    }

    private fun splits(points: List<Point>, s: Series): List<Split> {
        val out = mutableListOf<Split>()
        val total = s.d.last()
        val stand = STAND_MS
        val c = Cursor()
        var t0 = 0.0
        var k = 0
        while (k * 1000 < total) {
            val end = min((k + 1) * 1000.0, total)
            if (end - k * 1000 < 50 && k > 0) break
            val t1 = interp(s.d, s.at, end, c)
            val part = (1 until points.size).filter { t0 < s.at[it] && s.at[it] <= t1 }
            val alts = part.mapNotNull { points[it].alt }
            out += Split(k + 1, rnd(end - k * 1000, 1), rnd(t1 - t0, 1), rndN(avg(points, s.at, t0, t1) { it.hr }, 1), rndN(avg(points, s.at, t0, t1) { it.cad }, 1),
                rnd(part.sumOf { if (s.v[it] < stand) s.at[it] - s.at[it - 1] else 0.0 }, 1), rndN(climb(alts), 1), rndN(climb(alts.map { -it }), 1))
            t0 = t1
            k++
        }
        return out
    }

    fun bestEffort(at: DoubleArray, d: DoubleArray, dist: Double): Double? {
        if (d.last() < dist) return null
        var best: Double? = null
        val c = Cursor()
        for (i in d.indices) {
            if (d[i] + dist > d.last()) break
            val t = interp(d, at, d[i] + dist, c) - at[i]
            if (best == null || t < best) best = t
        }
        return best
    }

    /**
     * (pontok, megbízhatatlan-e a magasság). A GPS magassága olykor egy pillanat alatt métereket ugrik, utána más szinten folytatódik.
     * A kis ugrást eltolásként kivesszük; ha összesen sok, az egész görbe használhatatlan, és inkább nincs magasság, mint kitalált emelkedő.
     */
    fun cleanAlt(points: List<Point>): Pair<List<Point>, Boolean> {
        var last: Point? = null
        var off = 0.0
        var total = 0.0
        val out = points.map { p ->
            val a = p.alt ?: return@map p
            last?.let { val dh = a - it.alt!!; if (abs(dh) > max(2.5, 3.0 * (p.t - it.t))) { off -= dh; total += abs(dh) } }
            last = p
            p.copy(alt = a + off)
        }
        return if (total >= ALT_JUMPS_M) points.map { it.copy(alt = null) } to true else (if (total > 0) out else points) to false
    }

    private const val ALT_JUMPS_M = 20.0 // ennyi méternyi ugrás fölött a GPS-magasság nem használható

    /** Összes emelkedés; ellentett magasságokkal az összes lejtés. */
    private fun climb(alts: List<Double>): Double? {
        if (alts.size < 2) return null
        val n = alts.size
        val pre = DoubleArray(n + 1)
        for (i in 0 until n) pre[i + 1] = pre[i] + alts[i]
        val sm = DoubleArray(n) { i -> (pre[min(n, i + 8)] - pre[max(0, i - 7)]) / (min(n, i + 8) - max(0, i - 7)) }
        var gain = 0.0
        var ref = sm[0]
        for (a in sm) {
            if (a > ref + 2) { gain += a - ref; ref = a } else if (a < ref - 2) ref = a
        }
        return gain
    }

    private class Seg(val kind: String, val start: Double, var end: Double, val d0: Double, var d1: Double)

    /**
     * Gyors ismétlések automatikus felismerése: a sebességeket két csoportra bontja (gyors/lassú), és a váltakozást keresi.
     * A séta–futás váltakozást is megtalálja; hogy melyik, azt a futástípus felismerése dönti el.
     */
    private fun intervals(points: List<Point>, s: Series): List<Rep> {
        val stand = STAND_MS
        val xs = (1 until s.at.size).filter { s.at[it] > s.at[it - 1] && s.v[it] >= stand }.map { s.v[it] to s.at[it] - s.at[it - 1] }
        if (xs.isEmpty()) return emptyList()
        var lo = xs.minOf { it.first }
        var hi = xs.maxOf { it.first }
        repeat(25) {
            val mid = (lo + hi) / 2
            var a = 0.0; var b = 0.0; var wa = 0.0; var wb = 0.0
            for ((x, w) in xs) if (x < mid) { a += x * w; wa += w } else { b += x * w; wb += w }
            if (wa == 0.0 || wb == 0.0) return emptyList()
            lo = a / wa
            hi = b / wb
        }
        if (hi / lo < Conf.v("interval_ratio")) return emptyList()
        val mid = (lo + hi) / 2
        val raw = mutableListOf<Seg>()
        for (i in 1 until s.at.size) {
            if (s.at[i] <= s.at[i - 1]) continue
            val kind = if (s.v[i] >= mid) "fast" else "slow"
            val last = raw.lastOrNull()
            if (last != null && last.kind == kind) { last.end = s.at[i]; last.d1 = s.d[i] } else raw += Seg(kind, s.at[i - 1], s.at[i], s.d[i - 1], s.d[i])
        }
        val reps = merge(raw).filter { it.kind == "fast" && it.end - it.start >= Conf.v("interval_min_s") }
        if (reps.size < Conf.v("interval_reps")) return emptyList()
        val lens = reps.map { it.end - it.start }
        if (sd(lens) > 0.5 * mean(lens)!! || lens.sum() > 0.88 * (reps.last().end - reps[0].start)) return emptyList() // néhány piros lámpa még nem intervall
        return reps.mapIndexed { k, r -> Rep(k + 1, rnd(r.start, 1), rnd(r.end, 1), rnd(r.d1 - r.d0, 1), rnd((r.end - r.start) / (r.d1 - r.d0) * 1000, 1), rndN(avg(points, s.at, r.start, r.end) { it.hr }, 1)) }
    }

    /** A 10 mp-nél rövidebb szakaszok az előzőbe olvadnak. */
    private fun merge(xs: List<Seg>): List<Seg> {
        val out = mutableListOf<Seg>()
        for (x in xs) {
            val last = out.lastOrNull()
            if (last != null && (x.end - x.start < 10 || last.kind == x.kind)) { last.end = x.end; last.d1 = x.d1 } else out += Seg(x.kind, x.start, x.end, x.d0, x.d1)
        }
        return out
    }

    private fun segments(s: Series): List<Segment> {
        val (stand, walk) = STAND_MS to WALK_MS
        val out = mutableListOf<Seg>()
        for (i in 1 until s.at.size) {
            if (s.at[i] <= s.at[i - 1]) continue
            val kind = if (s.v[i] < stand) "stand" else if (s.v[i] < walk) "walk" else "run"
            val last = out.lastOrNull()
            if (last != null && last.kind == kind) { last.end = s.at[i]; last.d1 = s.d[i] } else out += Seg(kind, s.at[i - 1], s.at[i], s.d[i - 1], s.d[i])
        }
        return merge(out).map { Segment(it.kind, rnd(it.start, 1), rnd(it.end, 1), rnd(it.d1 - it.d0, 1)) }
    }

    private const val HR_MIN = 0.5 // ennél kisebb lefedettségnél a pulzus még nem jellemzi a futást

    /** Az idő mekkora részére (0–1) van pulzus. */
    fun hrCoverage(points: List<Point>): Double = if (points.size < 2) 0.0 else series(points).at.let { at -> if (at.last() <= 0) 0.0 else (1 until points.size).filter { points[it].hr.nz() != null }.sumOf { at[it] - at[it - 1] } / at.last() }

    fun analyze(raw: List<Point>, bounds: List<Int>, weightKg: Double = 75.0, steps: Int? = null, kcalFactor: Double = 1.036, sport: String = "run"): RunMetrics? {
        if (raw.size < 2) return null
        // az óra adata részletekben érkezik: töredékből félrevezető átlag és zóna jönne ki
        val (points, altBad) = cleanAlt(if (hrCoverage(raw) < HR_MIN) raw.map { it.copy(hr = null) } else raw)
        val s = series(points)
        val dist = s.d.last()
        val dur = s.at.last()
        if (dur <= 0 || dist < 10) return null
        var moving = 0.0; var walk = 0.0; var stand = 0.0; var z2t = 0.0; var z2d = 0.0
        val zones = DoubleArray(5)
        val standMs = STAND_MS
        val walkMs = WALK_MS
        for (i in 1 until points.size) {
            val q = s.at[i] - s.at[i - 1]
            if (s.v[i] >= standMs) {
                moving += q
                if (s.v[i] < walkMs) walk += q
            } else stand += q
            val hr = points[i].hr.nz() ?: continue
            val z = Profile.zoneOf(hr, bounds)
            zones[z - 1] += q
            if (z == 2 && s.at[i] > 300 && s.v[i] >= walkMs) { z2t += q; z2d += s.d[i] - s.d[i - 1] }
        }
        val hrs = points.mapNotNull { it.hr.nz() }
        val avgHr = avg(points, s.at, 0.0, dur) { it.hr }
        val avgCad = realCadence(dist, moving, avg(points, s.at, 0.0, dur) { it.cad })
        val nSteps = realSteps(dist, steps?.toDouble()) ?: avgCad?.let { it * moving / 60 }
        var decoupling: Double? = null
        if (hrs.isNotEmpty() && dur >= 1200) {
            val half = dur / 2
            val dh = interp(s.at, s.d, half, Cursor())
            val h1 = avg(points, s.at, 0.0, half) { it.hr }
            val h2 = avg(points, s.at, half, dur) { it.hr }
            if (h1 != null && h2 != null) {
                val e1 = dh / half / h1
                val e2 = (dist - dh) / (dur - half) / h2
                decoupling = if (e1 > 0) (e1 - e2) / e1 * 100 else null
            }
        }
        val sp = splits(points, s)
        val alts = points.mapNotNull { it.alt }
        val top = topSpeed(points, s, sport)
        val full = sp.filter { it.distanceM >= 999 }
        return RunMetrics(
            distanceM = rnd(dist, 1), durationS = rnd(dur, 1), movingTimeS = rnd(moving, 1), avgPace = rnd(dur / dist * 1000, 1),
            avgHr = rndN(avgHr, 1), maxHr = hrs.maxOrNull(), avgCadence = rndN(avgCad, 1), strideM = nSteps.nz()?.let { rnd(dist / it, 3) },
            elevationGainM = rndN(climb(alts), 1), kcal = rnd(kcalFactor * weightKg * dist / 1000),
            zonesS = if (hrs.isEmpty()) null else zones.map { rnd(it, 1) }, decoupling = rndN(decoupling, 2),
            z2Pace = if (z2t >= 300 && z2d > 0) rnd(z2t / z2d * 1000, 1) else null,
            efficiency = avgHr?.let { rnd(dist / dur * 60 / it, 4) }, walkS = rnd(walk, 1), standS = rnd(stand, 1), splits = sp,
            bestEfforts = Conf.items("race_distances").map { it.d("distance_m")!! }.filter { it > 0 && dist >= it }.sorted().associate { it.toInt().toString() to rnd(bestEffort(s.at, s.d, it)!!, 1) },
            fastestKm = full.minWithOrNull(compareBy({ it.durationS }, { it.km }))?.km,
            slowestKm = full.maxWithOrNull(compareBy({ it.durationS }, { -it.km }))?.km,
            segments = segments(s), elevationLossM = rndN(climb(alts.map { -it }), 1), movingPace = rnd(moving / dist * 1000, 1), intervals = intervals(points, s),
            topKmh = top.first, odd = top.second, altBad = altBad,
            pauses = (1 until points.size).filter { (points[it].seg ?: 0) != (points[it - 1].seg ?: 0) }.map { Pause(rnd(s.at[it], 1), rnd(points[it].t - points[it - 1].t, 1)) },
        )
    }

    /** Összeillenek-e a futás egymástól független adatai; null, ha nincs mit mondani. Aminek ellentmondanak az adatok, arról nem ír semmit: a jelzés dicséret, a hiánya nem vád. */
    fun proof(i: ProofIn, points: List<Point>): Proof? {
        val belt = i.sport == "treadmill"
        if ((i.sport != "run" && !belt) || i.mock || i.odd || i.source == "GPX" || (!belt && i.source == "MANUAL")) return null
        val hr = i.avgHr.nz().takeIf { i.source != "MANUAL" || i.hrMatched != 0 }
        var dur = i.durationS; var dist = i.distanceM
        var route = false; var total = 0.0; var good = 0.0; var bad = 0.0
        val gps = !belt && points.size > 1
        if (gps) {
            val s = series(points)
            dur = s.at.last(); dist = s.d.last()
            var gaps = 0.0
            for (k in 1 until points.size) {
                val q = s.at[k] - s.at[k - 1]
                if (q > 15) gaps += q
                if (s.v[k] < WALK_MS) continue
                total += q
                val c = points[k].cad.nz() ?: continue
                if (c in 120.0..240.0 && s.v[k] * 60 / c <= MAX_STRIDE) good += q else bad += q
            }
            route = gaps <= 0.1 * dur
        }
        if (dur < 300 || (!belt && dist < 500) || (gps && total < 180)) return null
        val steps = if (good + bad > 0) {
            if (bad > 0.2 * (good + bad)) return null
            good >= 0.8 * total
        } else (i.steps ?: 0).let { n -> n / dur * 60 in 110.0..240.0 && (dist < 10 || dist / n <= MAX_STRIDE) }
        if (hr != null && hr < i.hrFloor) return null
        if (route && steps) return Proof("ok", "Igazolt futás", "Az útvonalad és a lépéseid végig összeillenek" + if (hr != null) ", és a pulzusod is futásra vall." else ".")
        if (steps && hr != null) return Proof("likely", "Valószínű futás", "A lépéseid és a pulzusod futásra vallanak. ${if (belt) "Beltérben" else "Teljes útvonal nélkül"} ennél biztosabbat nem lehet mondani.")
        val need = listOfNotNull("útvonal".takeIf { !belt && !route }, "lépésszám".takeIf { !steps }, "pulzus".takeIf { belt && hr == null })
        return Proof("", "", "${if (belt) "A „Valószínű futás”" else "Az „Igazolt futás”"} jelzéshez még hiányzik: ${need.joinToString(", ")}.")
    }

    private class Win(val a: Double, val b: Double, val mean: Double, mid: Double) { val v = min(mean, mid) }

    /** Csúszó ablakok legalább `length` mp-cel, m/s-ban. Szünet és hosszú kiesés fölött nem lép át. */
    private fun windows(points: List<Point>, at: DoubleArray, d: DoubleArray, length: Double): List<Win> {
        val out = ArrayList<Win>()
        var j = 0
        for (i in points.indices) {
            j = max(j, i)
            while (j + 1 < points.size && (at[j] - at[i] < length || j - i < 3)) j++
            val span = at[j] - at[i]
            if (span < length || j - i < 3) break
            if (span > max(30.0, 1.5 * length) || (points[i].seg ?: 0) != (points[j].seg ?: 0)) continue
            val steps = if (length <= 10) (i + 1..j).filter { at[it] > at[it - 1] }.map { (d[it] - d[it - 1]) / (at[it] - at[it - 1]) }.sorted() else emptyList()
            val mean = (d[j] - d[i]) / span
            out += Win(at[i], at[j], mean, if (steps.isEmpty()) mean else steps[steps.size / 2])
        }
        return out
    }

    /** Mp; a rögzítő szűrője indulás után utoléri a valódi helyet, és ez addig a valósnál gyorsabbnak látszik. */
    private const val SETTLE_S = 15.0

    /** A legnagyobb elért sebesség (km/h) és hogy gyanúsan gyors-e. Az 5 mp-ig tartott sebesség számít; egy-egy GPS-ugrás nem,
     *  a futva nem hihető, tartósan gyors szakasz (kerékpár, autó) pedig az egész mérést gyanússá teszi. */
    fun topSpeed(points: List<Point>, s: Series, sport: String = "run"): Pair<Double?, Boolean> {
        if (sport == "treadmill" || sport == "swim") return null to false
        val lim = Conf.v(if (sport == "bike") "top_bike_kmh" else "top_run_kmh") / 3.6
        val at = s.at
        val n = points.size
        val step = DoubleArray(n) { if (it == 0) 0.0 else s.d[it] - s.d[it - 1] }
        fun over(i: Int) = at[i] > at[i - 1] && step[i] / (at[i] - at[i - 1]) > lim
        for (i in 1 until n - 1) if (over(i) && over(i + 1)) { // egyetlen kiugró GPS-pont (oda és vissza): az egyenes út számít helyette
            val x = haversine(points[i - 1].lat, points[i - 1].lon, points[i + 1].lat, points[i + 1].lon)
            if (x / (at[i + 1] - at[i - 1]) <= lim) { step[i] = x / 2; step[i + 1] = x / 2 }
        }
        val d = DoubleArray(n)
        val slow = DoubleArray(n) // a hosszabb ablakokat egy ugrás ne húzza fel
        for (i in 1 until n) { d[i] = d[i - 1] + step[i]; slow[i] = slow[i - 1] + if (over(i)) 0.0 else step[i] }
        val ws = windows(points, at, d, 5.0)
        var t = 0.0
        var end = -1.0
        for (w in ws) if (w.v > lim) { t += w.b - max(w.a, end); end = w.b }
        if (t >= 20 || (sport != "bike" && listOf(60.0 to "top_run_min_kmh", 600.0 to "top_run_long_kmh").any { (l, k) -> windows(points, at, slow, l).any { it.mean > Conf.v(k) / 3.6 } })) return null to true
        val jumps = (1 until n).filter { over(it) }.map { (at[it - 1] + at[it]) / 2 }
        var best = 0.0
        var k = 0
        val starts = points.indices.filter { it == 0 || (points[it].seg ?: 0) != (points[it - 1].seg ?: 0) }.map { at[it] }
        var z = 0
        for (w in ws) { // az ugrást érintő ablak nem mérvadó, és indulás vagy szünet után a GPS-simításnak is be kell állnia
            while (z + 1 < starts.size && starts[z + 1] <= w.a) z++
            if (w.a - starts[z] < SETTLE_S) continue
            while (k < jumps.size && jumps[k] < w.a) k++
            if (k >= jumps.size || jumps[k] > w.b) best = max(best, w.v)
        }
        return (if (best > 0) rnd(best * 3.6, 1) else null) to false
    }

    private const val MAX_STRIDE = 2.2 // m; ekkorát hosszú távon senki sem lép

    /** Hiányos lépésadatból irreálisan hosszú lépés jönne ki (MAX_STRIDE fölött): azt inkább hiányzónak vesszük. */
    fun realSteps(dist: Double, steps: Double?) = steps.nz()?.takeIf { dist / it <= MAX_STRIDE }
    fun realCadence(dist: Double, movingS: Double, cad: Double?) = cad.nz()?.takeIf { movingS > 0 && realSteps(dist, it * movingS / 60) != null }

    /** Mutatók pont nélküli (kézi, vagy útvonal nélkül importált) futáshoz. */
    fun summaryOnly(distanceM: Double, durationS: Double, movingS: Double?, avgHr: Double?, maxHr: Double?, cadence: Double?, steps: Int?, gain: Double?, kcal: Double?) = RunMetrics(
        distanceM = distanceM, durationS = durationS, movingTimeS = movingS.nz() ?: durationS, avgPace = rnd(durationS / distanceM * 1000, 1), avgHr = avgHr, maxHr = maxHr,
        avgCadence = realCadence(distanceM, movingS.nz() ?: durationS, cadence), strideM = realSteps(distanceM, steps?.toDouble())?.let { rnd(distanceM / it, 3) }, elevationGainM = gain, kcal = kcal,
        efficiency = avgHr.nz()?.let { rnd(distanceM / durationS * 60 / it, 4) }, movingPace = rnd((movingS.nz() ?: durationS) / distanceM * 1000, 1),
    )

    /** Várható tempó egy másik pulzuson: a sebesség a pulzustartalékkal arányos. */
    fun paceAtHr(avgPace: Double, avgHr: Double, hr: Double, restingHr: Double? = null): Double {
        val rest = restingHr.nz() ?: Conf.v("default_rest_hr")
        return avgPace * max(1.0, avgHr - rest) / max(1.0, hr - rest)
    }

    fun predict(efforts: Map<String, Double>): Map<String, Double> {
        val e = efforts.mapKeys { it.key.toInt() }
        val base = e.filterKeys { it >= 3000 }.ifEmpty { e.filterKeys { it == 1000 } }
        if (base.isEmpty()) return emptyMap()
        val out = Conf.items("race_distances").filter { it.b("predict") && it.d("distance_m")!! > 0 }.map { it.d("distance_m")!! }
            .associateTo(linkedMapOf()) { t -> t.toInt().toString() to rnd(base.minOf { (k, v) -> Profile.riegel(v, k.toDouble(), t) }) }
        e[1000]?.let { x -> out["1000"]?.let { out["1000"] = rnd(min(it, x)) } }
        return out
    }

    /** Rekordok távonként, a leghosszabb futás (longest) és a legnagyobb sebesség (top). */
    fun records(runs: List<Triple<String, String, RunMetrics>>): Map<String, RunRecord> {
        val out = linkedMapOf<String, RunRecord>()
        for ((id, start, m) in runs) {
            for ((k, v) in m.bestEfforts) if (k !in out || v < out.getValue(k).value) out[k] = RunRecord(v, id, start.take(10))
            if (m.topKmh != null && ("top" !in out || m.topKmh > out.getValue("top").value)) out["top"] = RunRecord(m.topKmh, id, start.take(10))
            if ("longest" !in out || m.distanceM > out.getValue("longest").value) out["longest"] = RunRecord(m.distanceM, id, start.take(10))
        }
        return out
    }

    /** Z2-tempó változása mp/km hetente (negatív = gyorsulsz). */
    fun z2Trend(runs: List<DatedPace>, today: String, weeks: Int = 8): Double? {
        val pts = runs.mapNotNull { r -> r.z2Pace.nz()?.let { daysBetween(r.date, today) to it } }.filter { it.first in 0..weeks * 7 }
        if (pts.size < 3) return null
        return rndN(slope(pts.map { -it.first / 7.0 }, pts.map { it.second }), 2)
    }

    private fun resample(points: List<Point>, n: Int = 50): Pair<List<Pair<Double, Double>>, Double> {
        val d = series(points).d
        val lat = DoubleArray(points.size) { points[it].lat }
        val lon = DoubleArray(points.size) { points[it].lon }
        val c = Cursor()
        return List(n) { k ->
            val x = d.last() * k / (n - 1)
            interp(d, lat, x, c) to interp(d, lon, x, c)
        } to d.last()
    }

    /** Azonos útvonal: hossz ±10%, és a megfelelő pontok átlagosan 60 m-en belül. */
    fun sameRoute(a: List<Point>, b: List<Point>): Boolean {
        if (a.size < 2 || b.size < 2) return false
        val (pa, da) = resample(a)
        val (pb, db) = resample(b)
        if (min(da, db) <= 0 || abs(da - db) > 0.1 * max(da, db)) return false
        return pa.indices.map { haversine(pa[it].first, pa[it].second, pb[it].first, pb[it].second) }.average() <= 60
    }

    /** Edzésterhelés: perc × zónaszám; pulzus nélkül a típus szerinti becslés. */
    fun load(zonesS: List<Double>?, durationS: Double, type: String): Double {
        if (zonesS != null && zonesS.sum() > 0) return rnd(zonesS.withIndex().sumOf { (i, z) -> z / 60 * (i + 1) }, 1)
        return rnd(durationS / 60 * Conf.runType(type).d("load")!!, 1)
    }
}
