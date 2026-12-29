package hu.runnerapp

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import com.github.takahirom.roborazzi.captureScreenRoboImage
import hu.runnerapp.core.*
import hu.runnerapp.data.*
import hu.runnerapp.track.Recorder
import hu.runnerapp.ui.*
import java.time.Instant
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** Legnagyobb sebesség, kerékpár, úszás és futópad: külön kezelve, a futások átlagai és rekordjai nélkül. */
@RunWith(RobolectricTestRunner::class)
@OptIn(com.github.takahirom.roborazzi.ExperimentalRoborazziApi::class)
class SportTest {
    @get:Rule val rule = createComposeRule()
    private val app get() = testApp
    private val repo get() = app.repo

    @Before fun demo() = runBlocking { Demo.onboard(app); Demo.runs(app) }
    @After fun clean() = app.settings.update { it.copy(belt = "", beltKmh = "10") }

    private fun shot(name: String) { rule.waitForIdle(); captureScreenRoboImage("$shots/$name.png") }
    private fun wait(text: String) = rule.waitUntil(30000) { rule.onAllNodesWithText(text, substring = true).fetchSemanticsNodes().isNotEmpty() }
    private fun open(route: String) = rule.setContent { CompositionLocalProvider(LocalMapStub provides true) { Root(route) } }
    private fun gone(text: String) = rule.onAllNodesWithText(text, substring = true).assertCountEquals(0)
    private fun run(id: String, type: String, hoursAgo: Double, minutes: Int, km: Double = 0.0) = Instant.now().minusSeconds((hoursAgo * 3600).toLong()).let { a ->
        Run(id = id, start_time = ISO_UTC.format(a), end_time = ISO_UTC.format(a.plusSeconds(minutes * 60L)), distance_m = km * 1000, duration_s = minutes * 60.0, moving_time_s = minutes * 60.0, run_type = type, source = "MANUAL")
    }
    private fun line(v: Double, n: Int) = (0..n).map { Point(it.toDouble(), 47.0 + it * v / 111194.93, 19.0) }

    @Test fun `mas mozgas nem torzitja a futasokat`() = runBlocking {
        val a = repo.snapshot()
        repo.saveRun(run("b", "BIKE", 5.0, 60, 20.0), emptyList()); repo.saveRun(run("u", "SWIM", 3.5, 30), emptyList()); repo.saveRun(run("p", "TREADMILL", 2.0, 30), emptyList())
        repo.saveRun(run("auto", "EASY", 1.0, 15), line(6.5, 900))
        val s = repo.snapshot()
        assertEquals(a.runs.map { it.id }, s.runs.map { it.id }); assertEquals(setOf("b", "u", "p", "auto"), s.others.map { it.id }.toSet()); assertEquals(a.est5k(), s.est5k(), 0.0); assertEquals(a.loads().size + 4, s.loads().size)
        assertTrue(s.metrics.getValue("auto").odd); assertNull(s.metrics.getValue("auto").topKmh)
        repo.setType("auto", "BIKE"); assertEquals(23.4, repo.snapshot().metrics.getValue("auto").topKmh!!, 0.1)
        repo.setBelt("p", 10.0)
        val p = repo.dao.run("p").first()!!; assertEquals(5000.0, p.distance_m, 0.0); assertTrue(p.kcal!! > 200); assertEquals(a.runs.size + 1, repo.snapshot().runs.size)
    }

    @Test fun `kerekpar rogzitese`() = runBlocking {
        val r = Recorder(app, repo, app.settings); val t0 = Instant.parse("2026-05-01T06:00:00Z"); r.start(0, t0, "BIKE")
        fun fix(s: Int) = Fix(s * 1000L, 47.0 + s * 11.0 / 111194.93, 19.0, 5.0)
        for (s in 0..300) r.add(fix(s))
        val b = Recorder(app, repo, app.settings); assertTrue(b.restore(301_000, t0.plusSeconds(301))); assertEquals("BIKE", b.flow.value.type) // az app leállása után is kerékpár
        for (s in 302..600) b.add(fix(s))
        val id = b.finish("BIKE", "")!!; assertEquals(6600.0, repo.dao.run(id).first()!!.distance_m, 80.0); assertEquals(39.6, repo.snapshot().metrics.getValue(id).topKmh!!, 0.5)
    }

    @Test @Config(qualifiers = "w412dp-h2400dp-xhdpi") fun `futopad sebessege utolag`() {
        runBlocking { repo.saveRun(run("p", "TREADMILL", 2.0, 30), emptyList()) }
        open("run/p"); wait("Mekkora km/órára"); wait("mekkora km/órára"); gone("/km"); shot("belt_ask")
        rule.onNode(hasSetTextAction() and hasText("Sebesség")).performTextInput("9,6"); rule.onNodeWithText("Számolás").performClick()
        wait("szalagsebesség"); wait("4,8 km"); gone("max. sebesség"); gone("Milyen volt a ruhád"); gone("Futópad helyett"); shot("belt_known")
    }

    @Test @Config(qualifiers = "w412dp-h1100dp-xhdpi") fun `futopad elo meres`() {
        open("record"); rule.waitUntil(20000) { rule.onAllNodesWithText("Futópad").fetchSemanticsNodes().isNotEmpty() }; rule.onNodeWithText("Futópad").performClick(); wait("Mekkora km/órára"); shot("belt_start")
        rule.onNodeWithText("Start").performClick(); wait("számolt táv"); assertTrue(app.settings.value.belt.isNotEmpty())
        app.settings.update { it.copy(belt = Belt.format(listOf(BeltStep(System.currentTimeMillis() - 1_800_000, 10.0)))) }
        wait("5,0"); rule.onNodeWithContentDescription("Gyorsabb fél km/h-val").performClick(); wait("10,5 km/h"); shot("belt_live")
        rule.onNodeWithText("Szünet").performClick(); wait("Folytatás")
        rule.onNodeWithText("Befejezés és mentés").performClick(); rule.waitUntil(20000) { app.settings.value.belt.isEmpty() }
        val r = runBlocking { repo.dao.runs().first().first() }; assertEquals("TREADMILL", r.run_type); assertEquals(5000.0, r.distance_m, 60.0); assertEquals(1800.0, r.duration_s, 20.0)
    }

    @Test @Config(qualifiers = "w412dp-h3200dp-xhdpi") fun `kerekpar oldala`() {
        runBlocking { repo.saveRun(run("b", "BIKE", 2.0, 15), line(7.0, 900)) }
        open("run/b"); wait("max. sebesség"); wait("25,2 km/h"); wait("Km-részidők"); gone("Tempóeloszlás"); gone("Milyen volt a ruhád"); shot("bike")
    }

    @Test @Config(qualifiers = "w412dp-h1800dp-xhdpi") fun `gyanus meres`() {
        runBlocking { repo.saveRun(run("auto", "EASY", 1.0, 15), line(6.5, 900)) }
        open("run/auto"); wait("Ez nem futásnak tűnik"); shot("odd"); rule.onNodeWithText("Kerékpár volt").performClick(); wait("max. sebesség"); gone("Ez nem futásnak")
    }

    @Test @Config(qualifiers = "w412dp-h2400dp-xhdpi") fun `ugralo magassagbol nincs emelkedo`() {
        runBlocking { repo.saveRun(run("m", "EASY", 1.0, 15).copy(elevation_gain_m = 65.7), line(3.0, 900).mapIndexed { i, p -> p.copy(alt = if (i in 300..400) 127.0 else 150.0) }); assertNull(repo.dao.run("m").first()!!.elevation_gain_m) }
        open("run/m"); wait("max. sebesség"); wait("Tempó"); gone("Emelkedés"); gone("Magasság"); gone("emelkedés"); shot("alt")
    }

    @Test @Config(qualifiers = "w412dp-h2600dp-xhdpi") fun `sebesseg a futasok kozott`() {
        runBlocking { repo.saveRun(run("b", "BIKE", 5.0, 60, 20.0), emptyList()); repo.saveRun(run("u", "SWIM", 3.5, 30), emptyList()) }
        open("runs"); wait("Eddigi leggyorsabb futva"); wait("· max "); wait("Legnagyobb sebesség"); shot("speed")
    }

    @Test @Config(qualifiers = "w412dp-h1100dp-xhdpi") fun `kezi felvitel futopad`() {
        open("manual_run?type=TREADMILL"); wait("Mekkora km/órára"); shot("manual_belt")
    }
}
