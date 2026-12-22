package hu.runnerapp

import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import com.github.takahirom.roborazzi.captureScreenRoboImage
import hu.runnerapp.ui.Root
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@OptIn(com.github.takahirom.roborazzi.ExperimentalRoborazziApi::class)
class ScreensTest {
    @get:Rule val rule = createComposeRule()

    private fun shot(name: String) { rule.waitForIdle(); captureScreenRoboImage("$shots/$name.png") }

    @Test fun `varazslo vegig`() {
        rule.setContent { Root(dynamic = false) }
        rule.waitUntil(20000) { rule.onAllNodesWithText("Elfogadom, kezdjük").fetchSemanticsNodes().isNotEmpty() }
        shot("onb0")
        rule.onNodeWithText("Elfogadom, kezdjük").performClick()
        for (i in 1..5) { rule.waitForIdle(); shot("onb$i"); rule.onNodeWithText("Tovább").performClick() }
        shot("onb6")
        rule.onNodeWithText("Terv készítése").performClick()
        rule.waitUntil(20000) { testApp.settings.value.onboarded }
        runBlocking {
            val dao = testApp.repo.dao
            val g = dao.goal().first()!!
            assertEquals(listOf(2300, 2100, 175), listOf(g.kcal_train, g.kcal_rest, g.protein_g))
            assertTrue(dao.generatedPlans().first().isNotEmpty())
        }
    }
}
