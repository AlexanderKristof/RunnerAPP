package hu.runnerapp

import hu.runnerapp.core.*
import hu.runnerapp.track.RecState
import hu.runnerapp.track.Recorder
import java.time.Instant
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class RecorderTest {
    private val app = testApp
    private val t0 = Instant.parse("2026-05-01T06:00:00Z")
    private fun fix(s: Int, v: Double = 3.0) = Fix(1_000_000L + s * 1000L, 47.5 + s * v / 111194.93, 19.05, 5.0, 100.0)

    @Test fun `osszeomlas utan folytathato es mentheto`() = runBlocking {
        app.repo.seed()
        val a = Recorder(app, app.repo, app.settings)
        a.start(1_000_000, t0)
        val said = (0..400).flatMap { a.add(fix(it)) }
        assertEquals(listOf("1 kilométer. Idő: 5 perc 33 másodperc. Utolsó kilométer: 5 perc 33 másodperc."), said)
        val d = a.flow.value.track.distanceM

        val b = Recorder(app, app.repo, app.settings) // új folyamat, újraindult monoton óra
        assertTrue(b.interrupted)
        assertTrue(b.restore(50_000, t0.plusSeconds(410)))
        assertEquals(d, b.flow.value.track.distanceM, 0.5)
        for (s in 410..800) b.add(fix(s).let { Fix(it.timeMs - 1_000_000 - 410_000 + 50_000, it.lat, it.lon, it.accuracy, it.alt) })
        val id = b.finish("EASY", "")!!
        assertEquals(RecState.IDLE, b.flow.value.state)
        assertFalse(b.interrupted)
        val run = app.repo.dao.run(id).first()!!
        assertEquals(2400.0 - 30, run.distance_m, 25.0) // a 10 mp-es kiesés távját nem számoljuk
        assertEquals("2026-05-01T06:13:20", run.end_time.take(19))
        assertNotNull(app.repo.dao.report(hu.runnerapp.data.uid("report", "RUN:$id")).first())
        assertTrue(app.repo.dao.live().isEmpty())
    }

    @Test fun `tempofigyelmeztetes`() = runBlocking {
        app.settings.update { it.copy(paceFast = 360, paceSlow = 420) }
        val r = Recorder(app, app.repo, app.settings)
        r.start(1_000_000, t0)
        val said = (0..200).flatMap { s -> r.add(fix(s, 3.5)).map { s to it } }
        assertEquals(3, said.size) // kb. 72, 132 és 192 mp-nél
        assertTrue(said.all { it.second.startsWith("Lassíts! Tempó: 4 perc") })
        assertTrue(said[1].first - said[0].first >= 60)
    }

    /** A telefon lépésszámlálójával; walk: van-e lépés, mock: hamisított helyzet. Az app közben újraindul. */
    private suspend fun walked(walk: Boolean, mock: Boolean = false): hu.runnerapp.data.Run {
        app.repo.seed()
        var r = Recorder(app, app.repo, app.settings)
        r.start(1_000_000, t0)
        for (s in 0..500) {
            if (s == 250) { r = Recorder(app, app.repo, app.settings); r.restore(1_000_000L + s * 1000L, t0.plusSeconds(s.toLong())) }
            if (walk) r.step(1_000_000L + s * 1000L, 90_000L + (s * 2.7).toLong())
            r.add(fix(s).copy(mock = mock))
        }
        return app.repo.dao.run(r.finish("EASY", "")!!).first()!!
    }

    @Test fun `igazolt futas a telefon lepeseivel`() = runBlocking {
        val run = walked(true)
        assertEquals(1350.0, run.steps!!.toDouble(), 10.0); assertEquals(162.0, run.avg_cadence!!, 3.0)
        val s = app.repo.snapshot()
        assertEquals("Igazolt futás", s.metrics[run.id]!!.proof!!.title)
        val bare = walked(false)
        assertNull(bare.steps); assertTrue(app.repo.snapshot().metrics[bare.id]!!.proof!!.text.endsWith("hiányzik: lépésszám."))
        val fake = walked(true, mock = true)
        assertNull(app.repo.snapshot().metrics[fake.id]!!.proof)
    }

    @Test fun `tul rovid futas nem mentodik`() = runBlocking {
        val r = Recorder(app, app.repo, app.settings)
        r.start(1_000_000, t0); r.add(fix(0)); assertNull(r.finish("EASY", "")); assertTrue(app.repo.dao.runs().first().isEmpty())
    }
}
