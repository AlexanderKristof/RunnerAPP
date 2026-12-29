package hu.runnerapp

import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.unit.dp
import com.github.takahirom.roborazzi.captureScreenRoboImage
import hu.runnerapp.data.*
import hu.runnerapp.ui.*
import androidx.compose.foundation.layout.*
import androidx.compose.material3.Text
import androidx.compose.ui.Modifier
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
class TrainScreensTest {
    @get:Rule val rule = createComposeRule()
    private fun shot(name: String) { rule.waitForIdle(); captureScreenRoboImage("$shots/$name.png") }
    private fun wait(text: String) = rule.waitUntil(20000) { rule.onAllNodesWithText(text, substring = true).fetchSemanticsNodes().isNotEmpty() }
    private fun open(route: String) { rule.mainClock.autoAdvance = true; rule.setContent { Root(route) } }

    @Test fun `gyakorlatcsere csak sajat eszkozzel`() = runBlocking {
        testApp.repo.seed()
        val all = testApp.repo.dao.exercises().first(); val own = testApp.repo.dao.equipment().first().filter { it.owned != 0 }.map { it.code }.toSet()
        val e = all.first { it.slug == "barbell-row" }
        val alts = alternatives(e, all, own)
        assertTrue(alts.isNotEmpty())
        assertTrue(alts.all { a -> a.pattern == e.pattern && strings(a.equipment).all { it in own } })
    }

    @Test fun `edzes naplozasa`() {
        runBlocking { Demo.onboard(testApp); Demo.workouts(testApp, 4) }
        val id = runBlocking { testApp.repo.startWorkout(uid("template", "A")) }
        open("workout/$id")
        wait("Legutóbb"); wait("Sorozat kész"); shot("workout")
        rule.onNodeWithText("Sorozat kész").performClick()
        rule.waitUntil(20000) { runBlocking { testApp.repo.dao.sets(id).first().size == 1 } }
        rule.waitUntil(5000) { RestTimer.flow.value != null } // a pihenőóra a mentés után indul
        shot("workout2")
        RestTimer.stop(testApp)
        rule.onNodeWithText("Befejezés").performClick()
        rule.onAllNodesWithText("Befejezés").onLast().performClick()
        wait("Volumen izomcsoportonként".take(5)); shot("workout_report")
        assertTrue(runBlocking { testApp.repo.dao.reports().first().any { it.ref_id == id } })
    }

    @Test @Config(qualifiers = "w412dp-h2600dp-xhdpi") fun `edzes ful`() { runBlocking { Demo.onboard(testApp); Demo.workouts(testApp) }; open("train"); wait("Korábbi edzések"); shot("train") }

    @Test fun `konyvtar`() { runBlocking { Demo.onboard(testApp) }; open("library"); wait(" gyakorlat"); shot("library"); rule.onNodeWithText("Izomtérkép").performClick(); shot("library_map") }

    @Test @Config(qualifiers = "w412dp-h2200dp-xhdpi") fun `gyakorlat reszletek`() {
        runBlocking { Demo.onboard(testApp); Demo.workouts(testApp) }
        rule.mainClock.autoAdvance = false
        rule.setContent { Root("exercise/" + runBlocking { testApp.repo.dao.exercises().first().first { it.slug == "goblet-squat" }.id }) }
        rule.waitUntil(20000) { rule.mainClock.advanceTimeBy(100); rule.onAllNodesWithText("Korábbi alkalmak").fetchSemanticsNodes().isNotEmpty() }
        rule.mainClock.advanceTimeBy(1400); captureScreenRoboImage("$shots/exercise.png")
    }

    @Test fun `sablon`() { runBlocking { Demo.onboard(testApp) }; open("template/${uid("template", "A")}"); wait("Goblet"); rule.onNodeWithText("Goblet", substring = true).performClick(); shot("template") }

    @Test @Config(qualifiers = "w1200dp-h1900dp-mdpi") fun `osszes poz`() {
        val names = testApp.assets.open("poses.json").use { it.readBytes().decodeToString() }.let { hu.runnerapp.core.CoreJson.decodeFromString<Map<String, Pose>>(it) }.keys.toList()
        rule.setContent { AppTheme("light") { Column { names.chunked(9).forEach { r -> Row { r.forEach { n -> Column(Modifier.width(130.dp)) { Row { PoseView(n, Modifier.size(62.dp, 90.dp), false); PoseView(n, Modifier.size(62.dp, 90.dp), false, 1f) }; Text(n) } } } } } } }
        shot("poses")
    }
}
