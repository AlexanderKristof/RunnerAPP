package hu.runnerapp

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import com.github.takahirom.roborazzi.captureScreenRoboImage
import hu.runnerapp.core.*
import hu.runnerapp.data.*
import hu.runnerapp.track.*
import hu.runnerapp.ui.*
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@OptIn(com.github.takahirom.roborazzi.ExperimentalRoborazziApi::class)
class RunScreensTest {
    @get:Rule val rule = createComposeRule()
    private fun shot(name: String) { rule.waitForIdle(); captureScreenRoboImage("$shots/$name.png") }
    private fun wait(text: String) = rule.waitUntil(30000) { rule.onAllNodesWithText(text, substring = true).fetchSemanticsNodes().isNotEmpty() }
    private fun open(route: String) = rule.setContent { CompositionLocalProvider(LocalMapStub provides true) { Root(route) } }
    private fun lastRun() = runBlocking { testApp.repo.dao.runs().first().first() }

    @Test @Config(qualifiers = "w412dp-h5200dp-xhdpi") fun `futas reszletek`() {
        runBlocking { Demo.onboard(testApp); Demo.runs(testApp) }
        open("run/${lastRun().id}"); wait("Számok"); wait("Km-részidők"); wait("Ugyanezen"); rule.waitUntil(20000) { rule.onAllNodesWithText("Keresés…").fetchSemanticsNodes().isEmpty() }
        shot("run")
    }

    @Test @Config(qualifiers = "w412dp-h1600dp-xhdpi") fun `futas ful`() { runBlocking { Demo.onboard(testApp); Demo.runs(testApp) }; open("runs"); wait("Rekordok"); shot("runs") }
    @Test @Config(qualifiers = "w412dp-h1700dp-xhdpi") fun `trendek`() { runBlocking { Demo.onboard(testApp); Demo.runs(testApp); Demo.daily(testApp) }; open("trends"); wait("Kadencia"); shot("trends") }
    @Test @Config(qualifiers = "w412dp-h1200dp-xhdpi") fun `osszehasonlitas`() { runBlocking { Demo.onboard(testApp); Demo.runs(testApp) }; open("compare/${lastRun().id}"); wait("Számokban"); shot("compare") }
    @Test fun `terkep`() { runBlocking { Demo.onboard(testApp); Demo.runs(testApp) }; open("heatmap"); wait("Összes futás"); Thread.sleep(500); shot("heat") }
    @Test fun `start`() { runBlocking { Demo.onboard(testApp) }; open("record"); wait("Start"); shot("record0") }

    @Test fun `elo futas`() {
        runBlocking {
            Demo.onboard(testApp)
            testApp.recorder.start(0)
            Demo.track(2.4, 400.0, 140.0, 3).forEach { testApp.recorder.add(Fix((it.t * 1000).toLong(), it.lat, it.lon, 6.0, it.alt)) }
        }
        open("record"); wait("átlagtempó"); shot("live")
        rule.onNodeWithContentDescription("Szünet").performClick(); wait("Szünet"); shot("live2")
        runBlocking { testApp.recorder.discard() }
    }

    @Test @Config(qualifiers = "w800dp-h360dp-land-xhdpi") fun `elo futas fekve`() {
        runBlocking {
            Demo.onboard(testApp)
            testApp.recorder.start(0)
            Demo.track(2.4, 400.0, 140.0, 3).forEach { testApp.recorder.add(Fix((it.t * 1000).toLong(), it.lat, it.lon, 6.0, it.alt)) }
        }
        open("record"); wait("átlagtempó"); shot("live_land")
        val map = rule.onNodeWithTag("térkép").fetchSemanticsNode().boundsInRoot; val km = rule.onNodeWithText("km").fetchSemanticsNode().boundsInRoot; val stop = rule.onNodeWithContentDescription("Szünet").fetchSemanticsNode().boundsInRoot
        assertTrue("$map $km $stop", map.right <= km.left && km.bottom < stop.top && stop.bottom <= 720)
        runBlocking { testApp.recorder.discard() }
    }

    @Test @Config(qualifiers = "w412dp-h2400dp-xhdpi") fun `seta kulon a futasoktol`() {
        runBlocking {
            Demo.onboard(testApp); Demo.runs(testApp)
            val before = testApp.repo.snapshot()
            val a = java.time.Instant.now().minusSeconds(3600)
            testApp.repo.saveRun(Run(id = "seta", start_time = ISO_UTC.format(a), end_time = ISO_UTC.format(a.plusSeconds(1233)), distance_m = 2010.0, duration_s = 1233.0, moving_time_s = 1233.0, avg_hr = 117.0, steps = 2365, run_type = "WALK", source = "HEALTH_CONNECT", hr_matched = 1), emptyList(), (0..120).map { hu.runnerapp.health.Sample(it * 10.0, 117.0) })
            val s = testApp.repo.snapshot()
            assertEquals(before.runs.size, s.runs.size); assertEquals(1, s.walks.size); assertEquals(before.est5k(), s.est5k(), 0.0); assertEquals(before.loads().size + 1, s.loads().size)
            assertNull(parse<RunReport>(testApp.repo.dao.report(uid("report", "RUN:seta")).first()!!.findings)!!.next)
        }
        assertEquals("WALK", hu.runnerapp.health.Health.runType(79)); assertEquals("EASY", hu.runnerapp.health.Health.runType(56)); assertEquals(listOf("TREADMILL", "BIKE", "BIKE", "SWIM", "SWIM"), listOf(57, 8, 9, 74, 73).map { hu.runnerapp.health.Health.runType(it) }); assertNull(hu.runnerapp.health.Health.runType(2))
        open("run/seta"); wait("5,9 km/h"); wait("Számok"); shot("walk")
    }

    @Test @Config(qualifiers = "w412dp-h2400dp-xhdpi") fun `seta a listaban`() {
        runBlocking { Demo.onboard(testApp); Demo.runs(testApp); testApp.repo.saveRun(Run(start_time = nowIso(), end_time = nowIso(), distance_m = 2010.0, duration_s = 1233.0, moving_time_s = 1233.0, run_type = "WALK", source = "MANUAL"), emptyList()) }
        open("runs"); wait("séta a héten"); wait("5,9 km/h"); shot("runs_walk")
    }

    @Test fun `gpx oda-vissza es duplikatum`() = runBlocking {
        Demo.onboard(testApp)
        val pts = Demo.track(3.0, 380.0, 145.0, 1)
        val xml = Gpx.export("2026-03-01T08:00:00Z", pts)
        val id = testApp.repo.importTrack(xml)
        val r = testApp.repo.dao.run(id).first()!!
        assertEquals(3000.0, r.distance_m, 60.0)
        assertEquals(1, r.hr_matched)
        assertTrue(runCatching { testApp.repo.importTrack(xml) }.isFailure)
        assertTrue(runCatching { testApp.repo.importTrack("<html/>") }.isFailure)
    }
}
