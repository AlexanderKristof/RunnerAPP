package hu.runnerapp.track

import android.content.Context
import androidx.core.content.edit
import hu.runnerapp.core.*
import hu.runnerapp.data.*
import java.time.Instant
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

enum class RecState { IDLE, RUNNING, PAUSED }

class Live(val state: RecState = RecState.IDLE, val track: TrackState = TrackState(), val points: List<Point> = emptyList(), val accuracy: Double? = null, val startIso: String = "", /** Az induláskor választott mozgás; üres: futás. */ val type: String = "")

/**
 * A futásrögzítés állapota. Minden elfogadott pont azonnal adatbázisba kerül, így ha a rendszer
 * leállítja az appot, a futás onnan folytatódik, ahol megszakadt.
 */
class Recorder(ctx: Context, private val repo: Repo, private val settings: Settings) {
    private val sp = ctx.getSharedPreferences("live_run", Context.MODE_PRIVATE)
    private val lock = Mutex()
    private var tracker = Tracker()
    private val points = ArrayList<Point>()
    private val state = MutableStateFlow(Live())
    val flow: StateFlow<Live> = state
    private var outSince = -1L
    private var lastAlert = -1_000_000L

    private fun tracker(type: String) = Tracker(settings.value.autoPause, if (Conf.sport(type) == "bike") Tracker.MAX_BIKE_SPEED else Tracker.MAX_SPEED)

    /** Van-e megszakadt, folytatható rögzítés? */ val interrupted get() = sp.contains("start") && state.value.state == RecState.IDLE

    suspend fun start(nowMs: Long, nowWall: Instant = Instant.now(), type: String = "") = lock.withLock {
        repo.dao.clearLive()
        points.clear()
        tracker = tracker(type)
        tracker.restore(emptyList(), nowMs)
        val iso = ISO_UTC.format(nowWall)
        sp.edit { putString("start", iso); putBoolean("paused", false); putString("type", type) }
        outSince = -1
        lastAlert = -1_000_000L
        state.value = Live(RecState.RUNNING, startIso = iso, type = type)
    }

    /** Visszaállítás a mentett pontokból; false, ha nincs mit. nowMs: a monoton óra állása most. */
    suspend fun restore(nowMs: Long, nowWall: Instant = Instant.now()): Boolean = lock.withLock {
        val iso = sp.getString("start", null) ?: return false
        if (state.value.state != RecState.IDLE) return true
        points.clear()
        repo.dao.live().mapTo(points) { Point(it.t, it.lat, it.lon, it.alt, seg = it.seg) }
        val type = sp.getString("type", "")!!
        tracker = tracker(type)
        tracker.restore(points, nowMs - (nowWall.toEpochMilli() - parseInstant(iso).toEpochMilli()))
        val paused = sp.getBoolean("paused", false)
        if (paused) tracker.pause()
        state.value = Live(if (paused) RecState.PAUSED else RecState.RUNNING, tracker.state, points.toList(), startIso = iso, type = type)
        true
    }

    /** Új GPS-minta; a visszaadott mondatokat a szolgáltatás felolvassa. */
    suspend fun add(f: Fix): List<String> = lock.withLock {
        val s = state.value
        if (s.state == RecState.IDLE) return emptyList()
        val (p, km) = tracker.add(f)
        if (p != null) {
            points += p
            repo.dao.addLive(LivePoint(t = p.t, lat = p.lat, lon = p.lon, alt = p.alt, seg = p.seg ?: 0))
        }
        state.value = Live(s.state, tracker.state, if (p != null) points.toList() else s.points, f.accuracy, s.startIso, s.type)
        listOfNotNull(km?.let { kmText(it) }, if (s.state == RecState.RUNNING) paceAlert(f.timeMs) else null)
    }

    private fun paceAlert(nowMs: Long): String? {
        val p = settings.value
        if (state.value.type.isNotEmpty() && !Conf.isRun(state.value.type)) return null // a beállított sáv futótempó
        val cur = tracker.state.currentPace
        if (p.paceFast <= 0 || p.paceSlow <= 0 || cur == null || tracker.state.distanceM < 200) { outSince = -1; return null }
        val out = if (cur < p.paceFast) -1 else if (cur > p.paceSlow) 1 else 0
        if (out == 0) { outSince = -1; return null }
        if (outSince < 0) outSince = nowMs
        if (nowMs - outSince < 15_000 || nowMs - lastAlert < 60_000) return null
        lastAlert = nowMs
        return if (out < 0) "Lassíts! Tempó: ${say(cur)}." else "Gyorsíts! Tempó: ${say(cur)}."
    }

    suspend fun pause() = change(RecState.PAUSED) { tracker.pause() }
    suspend fun resume() = change(RecState.RUNNING) { tracker.resume() }

    private suspend fun change(to: RecState, f: () -> Unit) = lock.withLock {
        if (state.value.state == RecState.IDLE) return
        f()
        sp.edit { putBoolean("paused", to == RecState.PAUSED) }
        state.value = state.value.let { Live(to, tracker.state, it.points, it.accuracy, it.startIso, it.type) }
    }

    /** Mentés; null, ha túl rövid (10 m alatti) volt. */
    suspend fun finish(type: String, note: String): String? = lock.withLock {
        val s = state.value
        val pts = points.toList()
        val id = if (pts.size >= 2 && tracker.state.distanceM >= 10) {
            val end = ISO_UTC.format(parseInstant(s.startIso).plusMillis((pts.last().t * 1000).toLong()))
            repo.saveRun(Run(start_time = s.startIso, end_time = end, distance_m = if (Conf.sport(type) == "treadmill") 0.0 else tracker.state.distanceM, duration_s = tracker.state.activeS, moving_time_s = tracker.state.activeS, run_type = type, source = "APP_GPS", note = note.trim()), pts)
        } else null
        clear()
        id
    }

    suspend fun discard() = lock.withLock { clear() }

    private suspend fun clear() {
        repo.dao.clearLive()
        points.clear()
        sp.edit { clear() }
        state.value = Live()
    }

    companion object {
        /** „6 perc 5 másodperc” */
        fun say(sec: Double): String {
            val s = rint(sec)
            return listOfNotNull((s / 3600).takeIf { it > 0 }?.let { "$it óra" }, (s / 60 % 60).takeIf { it > 0 }?.let { "$it perc" }, (s % 60).takeIf { it > 0 || s == 0 }?.let { "$it másodperc" }).joinToString(" ")
        }

        fun kmText(k: KmDone) = "${k.km} kilométer. Idő: ${say(k.totalS)}. Utolsó kilométer: ${say(k.lastKmS)}."
    }
}
