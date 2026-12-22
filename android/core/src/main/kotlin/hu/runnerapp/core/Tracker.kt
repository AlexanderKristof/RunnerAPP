package hu.runnerapp.core

import kotlin.math.max

/** Nyers GPS-minta. timeMs: monoton óra (elapsedRealtime), accuracy méterben. */
data class Fix(val timeMs: Long, val lat: Double, val lon: Double, val accuracy: Double, val alt: Double? = null)

data class TrackState(
    val distanceM: Double = 0.0, val activeS: Double = 0.0, val autoPaused: Boolean = false, val manualPaused: Boolean = false,
    /** Az utolsó kb. 20 mp tempója, mp/km. */ val currentPace: Double? = null, val avgPace: Double? = null,
    val km: Int = 0, val kmElapsedS: Double = 0.0, val kmPace: Double? = null,
)

/** Teljesített kilométer a hangbemondáshoz. */
data class KmDone(val km: Int, val totalS: Double, val lastKmS: Double)

/**
 * Élő futásrögzítés logikája Android-függőség nélkül: pontatlan és ugráló pontok kiszűrése, simítás,
 * automatikus szünet, km-jelzés. A kimenő pontokból az elemző ugyanazt a távot számolja.
 */
class Tracker(private val autoPause: Boolean = true) {
    var state = TrackState()
        private set
    private var startMs = -1L
    private var seg = 0
    private var last: Point? = null // utolsó elfogadott, simított pont
    private var newSegment = false
    private val window = ArrayDeque<Triple<Long, Double, Double>>() // nyers minták az álló helyzet felismeréséhez
    private val recent = ArrayDeque<Pair<Double, Double>>() // (aktív idő, táv)
    private var kmStartS = 0.0
    private var jumps = 0

    fun pause() { state = state.copy(manualPaused = true, currentPace = null); cut() }
    fun resume() { state = state.copy(manualPaused = false, autoPaused = false); cut() }

    private fun cut() {
        newSegment = true
        window.clear()
        recent.clear()
    }

    /** Folytatás összeomlás után a már mentett pontokból. */
    fun restore(points: List<Point>, startMs: Long) {
        this.startMs = startMs
        if (points.isEmpty()) return
        val s = RunAnalysis.series(points)
        val d = s.d.last()
        val km = (d / 1000).toInt()
        last = points.last()
        seg = points.last().seg ?: 0
        kmStartS = s.d.indexOfFirst { it >= km * 1000 }.let { s.at[max(0, it)] }
        state = TrackState(distanceM = d, activeS = s.at.last(), km = km, avgPace = if (d > 20) s.at.last() / d * 1000 else null)
        cut()
    }

    /** -> elfogadott pont (ha van) és a közben teljesített kilométer. */
    fun add(f: Fix): Pair<Point?, KmDone?> {
        if (startMs < 0) startMs = f.timeMs
        if (state.manualPaused || f.accuracy > MAX_ACCURACY) return null to null
        val t = (f.timeMs - startMs) / 1000.0

        window.addLast(Triple(f.timeMs, f.lat, f.lon))
        while (f.timeMs - window.first().first > STILL_MS) window.removeFirst()
        val spanMs = f.timeMs - window.first().first
        val moved = RunAnalysis.haversine(window.first().second, window.first().third, f.lat, f.lon)
        if (autoPause) {
            if (!state.autoPaused && spanMs >= STILL_MS - 1500 && moved / (spanMs / 1000.0) < STILL_MS_SPEED) {
                state = state.copy(autoPaused = true, currentPace = null)
                recent.clear()
                newSegment = true
                return null to null
            }
            if (state.autoPaused) {
                // újraindulás: 3 mp alatt legalább 1 m/s átlagsebesség
                val ref = window.lastOrNull { f.timeMs - it.first >= 3000 } ?: return null to null
                if (RunAnalysis.haversine(ref.second, ref.third, f.lat, f.lon) / ((f.timeMs - ref.first) / 1000.0) < 1.0) return null to null
                state = state.copy(autoPaused = false)
            }
        }

        val prev = last
        if (prev == null || newSegment) {
            if (prev != null) seg++
            newSegment = false
            return accept(Point(t, f.lat, f.lon, f.alt, seg = seg), 0.0, 0.0)
        }
        val dt = t - prev.t
        if (dt <= 0) return null to null
        val raw = RunAnalysis.haversine(prev.lat, prev.lon, f.lat, f.lon)
        if (raw / dt > MAX_SPEED) {
            // Ugrás. Ha tartósan az új helyen vagyunk (pl. alagút után), ott új szegmens kezdődik.
            if (++jumps >= 5) { jumps = 0; newSegment = true }
            return null to null
        }
        jumps = 0
        val k = if (dt > 4) 1.0 else (1.0 - f.accuracy / 60).coerceIn(0.45, 0.9) // pontosabb jel, kisebb simítás
        val p = Point(t, prev.lat + (f.lat - prev.lat) * k, prev.lon + (f.lon - prev.lon) * k, f.alt, seg = seg)
        return accept(p, RunAnalysis.haversine(prev.lat, prev.lon, p.lat, p.lon), dt)
    }

    private fun accept(p: Point, dd: Double, dt: Double): Pair<Point, KmDone?> {
        last = p
        val d0 = state.distanceM
        val d = d0 + dd
        val a = state.activeS + dt
        recent.addLast(a to d)
        while (a - recent.first().first > 20) recent.removeFirst()
        val rs = a - recent.first().first
        val rd = d - recent.first().second
        val km = (d / 1000).toInt()
        var done: KmDone? = null
        if (km > state.km) {
            val atKm = a - dt * (d - km * 1000) / dd // a km-határ időpontja interpolálva
            done = KmDone(km, atKm, (atKm - kmStartS) / (km - state.km))
            kmStartS = atKm
        }
        val inKm = d - km * 1000
        state = state.copy(distanceM = d, activeS = a, km = km, kmElapsedS = a - kmStartS, currentPace = if (rs >= 5 && rd / rs > 0.7) rs / rd * 1000 else null,
            avgPace = if (d > 20) a / d * 1000 else null, kmPace = if (inKm > 50) (a - kmStartS) / inKm * 1000 else null)
        return p to done
    }

    companion object {
        const val MAX_ACCURACY = 25.0
        const val MAX_SPEED = 9.0 // m/s
        const val STILL_MS = 6000L
        const val STILL_MS_SPEED = 0.45
    }
}
