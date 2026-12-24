package hu.runnerapp.core

import java.util.Random
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class TrackerTest {
    private val deg = 111194.93
    private fun fix(s: Int, m: Double, acc: Double = 5.0, noise: Double = 0.0) = Fix(s * 1000L, 47.5 + (m + noise) / deg, 19.0, acc, 100.0)

    @Test fun distanceAndKmCallouts() {
        val t = Tracker()
        val pts = mutableListOf<Point>()
        val kms = mutableListOf<KmDone>()
        for (s in 0..900) t.add(fix(s, s * 2.5)).let { (p, k) -> p?.let(pts::add); k?.let(kms::add) }
        assertEquals(2250.0, t.state.distanceM, 5.0)
        assertEquals(listOf(1, 2), kms.map { it.km })
        assertEquals(400.0, kms[1].lastKmS, 2.0)
        assertEquals(400.0, t.state.currentPace!!, 2.0)
        // az elemző ugyanazt a távot kapja a mentett pontokból
        assertEquals(t.state.distanceM, RunAnalysis.analyze(pts, Profile.hrBounds(198))!!.distanceM, 0.2)
    }

    @Test fun bikeSpeedNeedsBikeLimit() {
        fun km(t: Tracker) = t.apply { for (s in 0..300) add(fix(s, s * 11.0)) }.state.distanceM
        assertTrue(km(Tracker()) < 500); assertEquals(3300.0, km(Tracker(maxSpeed = Tracker.MAX_BIKE_SPEED)), 40.0)
    }

    @Test fun startDoesNotInflateTopSpeed() {
        val t = Tracker(); val p = mutableListOf<Point>()
        for (s in 0..200) t.add(fix(s, s * 3.0)).first?.let(p::add)
        t.pause(); t.resume()
        for (s in 230..400) t.add(fix(s, s * 3.0)).first?.let(p::add)
        assertEquals(10.8, RunAnalysis.analyze(p, Profile.hrBounds(198))!!.topKmh!!, 0.15)
    }

    @Test fun beltDistanceFromSpeed() {
        val x = listOf(BeltStep(0, 9.0), BeltStep(600_000, 12.0), BeltStep(1_200_000, 0.0), BeltStep(1_500_000, 6.0))
        val (t, d) = Belt.sum(x, 2_100_000)
        assertEquals(1800.0, t, 0.0); assertEquals(1500.0 + 2000.0 + 1000.0, d, 0.01)
        assertEquals(x, Belt.parse(Belt.format(x))); assertTrue(Belt.parse("").isEmpty()); assertEquals(5000.0, Belt.distance(10.0, 1800.0), 0.0)
    }

    @Test fun noisyGpsDoesNotInflateDistance() {
        val r = Random(1)
        val t = Tracker()
        for (s in 0..1200) t.add(Fix(s * 1000L, 47.5 + (s * 2.5 + r.nextGaussian() * 1.5) / deg, 19.0 + r.nextGaussian() * 1.5 / 75000, 6.0))
        assertEquals(3000.0, t.state.distanceM, 3000 * 0.03)
    }

    @Test fun cornersAreNotCut() {
        // 100 m-es négyzet körbefutva: a szűrő nem vághatja le érdemben a sarkokat
        val t = Tracker()
        for (s in 0..800) {
            val m = s * 2.5
            val side = (m / 100).toInt() % 4
            val x = m % 100
            val (n, e) = when (side) { 0 -> x to 0.0; 1 -> 100.0 to x; 2 -> 100 - x to 100.0; else -> 0.0 to 100 - x }
            t.add(Fix(s * 1000L, 47.5 + n / deg, 19.0 + e / (deg * Math.cos(Math.toRadians(47.5))), 5.0))
        }
        assertEquals(2000.0, t.state.distanceM, 2000 * 0.05)
    }

    @Test fun dropsInaccurateAndJumpingPoints() {
        val t = Tracker()
        for (s in 0..60) t.add(fix(s, s * 2.5))
        assertNull(t.add(fix(61, 5000.0)).first)
        assertNull(t.add(fix(62, 155.0, acc = 60.0)).first)
        for (s in 63..120) t.add(fix(s, s * 2.5))
        assertEquals(300.0, t.state.distanceM, 4.0)
    }

    @Test fun longSignalLossStartsNewSegmentInsteadOfFakeDistance() {
        val t = Tracker()
        for (s in 0..60) t.add(fix(s, s * 2.5))
        val after = (61..100).mapNotNull { t.add(fix(it, 3000 + it * 2.5)).first }
        assertTrue(after.isNotEmpty() && after.all { it.seg == 1 })
        assertTrue(t.state.distanceM < 260)
    }

    @Test fun autoPauseAndResume() {
        val t = Tracker()
        for (s in 0..100) t.add(fix(s, s * 2.5))
        for (s in 101..160) t.add(fix(s, 250.0, noise = if (s % 2 == 0) 0.6 else -0.6))
        assertTrue(t.state.autoPaused)
        val active = t.state.activeS
        assertTrue("legfeljebb pár másodperc állás számít bele: $active", active < 110)
        for (s in 161..220) t.add(fix(s, 250 + (s - 160) * 2.5))
        assertFalse(t.state.autoPaused)
        assertEquals(400.0, t.state.distanceM, 15.0)
        assertTrue(t.state.activeS < 172)
    }

    @Test fun manualPauseIgnoresMovement() {
        val t = Tracker()
        for (s in 0..60) t.add(fix(s, s * 3.0))
        t.pause()
        for (s in 61..120) assertNull(t.add(fix(s, s * 3.0)).first)
        t.resume()
        for (s in 121..180) t.add(fix(s, s * 3.0))
        assertEquals(357.0, t.state.distanceM, 6.0)
    }

    @Test fun restoreContinuesAfterCrash() {
        val a = Tracker()
        val pts = (0..500).mapNotNull { a.add(fix(it, it * 2.5)).first }
        val b = Tracker()
        b.restore(pts, 0L)
        assertEquals(a.state.distanceM, b.state.distanceM, 0.01)
        var km: KmDone? = null
        for (s in 505..900) b.add(fix(s, s * 2.5)).second?.let { km = it }
        assertEquals(2, km!!.km)
        assertEquals(1, b.add(fix(901, 901 * 2.5)).first!!.seg)
    }
}
