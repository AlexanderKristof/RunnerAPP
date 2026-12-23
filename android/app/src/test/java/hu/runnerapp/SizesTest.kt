package hu.runnerapp

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.text.TextLayoutResult
import com.github.takahirom.roborazzi.captureScreenRoboImage
import hu.runnerapp.core.*
import hu.runnerapp.data.*
import hu.runnerapp.ui.*
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** Minden fontos képernyő minden ablakméretben, teli, hiányos és üres adatokkal: nem hibázik, nem vág le szöveget, és a megfelelő elrendezést adja. */
@OptIn(com.github.takahirom.roborazzi.ExperimentalRoborazziApi::class)
abstract class SizesBase {
    @get:Rule val rule = createComposeRule()
    protected val goto = androidx.compose.runtime.mutableStateOf<String?>(null)
    protected fun shot(name: String) { rule.waitForIdle(); captureScreenRoboImage("$shots/size_$name.png") }
    protected fun count(text: String) = rule.onAllNodesWithText(text, substring = true).fetchSemanticsNodes().size
    protected fun wait(text: String) = rule.waitUntil("„$text” megjelenik", 30000) { count(text) > 0 }
    protected fun start(route: String = "today") = rule.setContent { CompositionLocalProvider(LocalMapStub provides true) { Root(route, goto) } }
    protected fun go(route: String, text: String) { rule.runOnUiThread { goto.value = route }; reach(text); rule.waitForIdle() }
    /** Kis ablakban a keresett rész a görgetés alatt lehet. */
    protected fun reach(text: String) = rule.waitUntil("„$text” elérhető", 30000) {
        val lists = rule.onAllNodes(hasScrollToNodeAction())
        count(text) > 0 || lists.fetchSemanticsNodes().indices.any { i -> runCatching { lists[i].performScrollToNode(hasText(text, substring = true)) }.isSuccess }
    }

    // a görgethető fülek a szövegükhöz igazodnak, náluk az utólagos mérés téves szélességet ad
    private val tab = SemanticsMatcher.expectValue(SemanticsProperties.Role, androidx.compose.ui.semantics.Role.Tab)

    /** Olyan látható szövegek, amelyek nem férnek el a helyükön. */
    protected fun cut(): List<String> = rule.onAllNodes(SemanticsMatcher.keyIsDefined(SemanticsProperties.Text) and !hasAnyAncestor(tab), useUnmergedTree = true).fetchSemanticsNodes().mapNotNull { n ->
        val out = mutableListOf<TextLayoutResult>()
        n.config.getOrNull(SemanticsActions.GetTextLayoutResult)?.action?.invoke(out)
        out.firstOrNull()?.takeIf { l ->
            val p = l.multiParagraph
            n.size.width > 0 && (p.didExceedMaxLines || (0 until l.lineCount).any { l.isLineEllipsized(it) || l.getLineRight(it) - l.getLineLeft(it) > n.size.width + 1.5f } || p.height > n.size.height + 1.5f)
        }?.let { l -> "${l.layoutInput.text.text} [${l.getLineRight(0) - l.getLineLeft(0)}×${l.multiParagraph.height}, hely: ${n.size}]" }
    }

    protected fun full() = runBlocking {
        Demo.onboard(testApp); Demo.runs(testApp); Demo.workouts(testApp, 4); Demo.daily(testApp); testApp.repo.generateWeek()
    }

    protected val routes = listOf("train" to "Sablonok", "runs" to "Heti kilométerek", "coach" to "Terhelési arány", "food" to "Reggeli", "plan" to "Heti terv", "sleep" to "Az utolsó két hét", "daily" to "Reggeli súly", "goals" to "Elsődleges cél", "custom" to "Határértékek", "settings" to "Testreszabás", "profile" to "Személyes adatok", "trends" to "Trendek", "menu" to "Bevásárlólista", "food_stats" to "Étrend-statisztika")

    protected fun everyScreen(name: String, rail: Boolean, twoPane: Boolean) {
        full(); start(); reach("Holnap:"); shot("${name}_today")
        // a fülek felirata alul, széles ablakban oldalt van
        val tab = rule.onAllNodes(hasText("Étrend") or hasContentDescription("Étrend")).fetchSemanticsNodes().last().boundsInRoot
        val root = rule.onAllNodes(isRoot()).fetchSemanticsNodes().first().size
        assertEquals(rail, tab.right < root.width * 0.3f)
        val bad = mutableListOf<String>()
        for ((r, t) in routes) { go(r, t); bad += cut().map { "$r: $it" }; if (r in setOf("runs", "food", "coach", "custom")) shot("${name}_$r") }
        val id = runBlocking { testApp.repo.dao.runs().first().first().id }
        go("run/$id", "Számok"); if (twoPane) wait("Számok")
        shot("${name}_run")
        if (twoPane) {
            // a térkép és a jelentés egyszerre látszik, egymás mellett
            val map = rule.onNodeWithTag("térkép").fetchSemanticsNode().boundsInRoot; val rep = rule.onAllNodesWithText("Számok")[0].fetchSemanticsNode().boundsInRoot
            assertTrue("$map $rep", map.right <= rep.left && rep.top < map.bottom)
            rule.onAllNodesWithText("Mutasd")[0].performScrollTo().performClick(); wait("kijelölt szakasz"); shot("${name}_run_jump")
        }
        bad += cut().map { "run: $it" }
        assertEquals("levágott szövegek", emptyList<String>(), bad)
    }
}

@RunWith(RobolectricTestRunner::class)
class PhoneSizesTest : SizesBase() {
    @Test @Config(qualifiers = "w360dp-h640dp-port-xhdpi") fun `kis telefon`() = everyScreen("small", false, false)
    @Test @Config(qualifiers = "w800dp-h360dp-land-xhdpi") fun `fekvo telefon`() = everyScreen("land", true, true)
    @Test @Config(qualifiers = "w360dp-h640dp-port-xhdpi", fontScale = 1.3f) fun `nagy betumeret`() = everyScreen("bigfont", false, false)
}

@RunWith(RobolectricTestRunner::class)
class FoldableSizesTest : SizesBase() {
    @Test @Config(qualifiers = "w673dp-h841dp-port-hdpi") fun `kinyitott hajtogathato`() = everyScreen("fold", false, false)
    @Test @Config(qualifiers = "w841dp-h673dp-land-hdpi") fun `fekvo hajtogathato`() = everyScreen("foldland", true, true)
}

@RunWith(RobolectricTestRunner::class)
class TabletSizesTest : SizesBase() {
    @Test @Config(qualifiers = "w800dp-h1280dp-port-mdpi") fun `allo tablet`() = everyScreen("tab", false, false)
    @Test @Config(qualifiers = "w1280dp-h800dp-land-mdpi") fun `fekvo tablet`() = everyScreen("tabland", true, true)
}

@RunWith(RobolectricTestRunner::class)
class CoachUiTest : SizesBase() {
    @Test fun `ures adatokkal is minden megnyilik`() {
        runBlocking { Demo.onboard(testApp) }; start(); wait("Ma")
        for ((r, t) in routes.filter { it.first != "runs" }) go(r, t)
        go("runs", "Még nincs futásod")
    }

    @Test @Config(qualifiers = "w412dp-h3000dp-xhdpi") fun `hianyos futas is kap jelentest`() {
        // se útvonal, se pulzus, se lépésszám
        val id = runBlocking { Demo.onboard(testApp); testApp.repo.saveRun(Run(start_time = "2026-03-01T17:00:00.000000Z", end_time = "2026-03-01T17:32:30.000000Z", distance_m = 5000.0, duration_s = 1950.0, moving_time_s = 1950.0, run_type = "EASY", source = "MANUAL"), emptyList()) }
        start("run/$id"); wait("Számok"); shot("missing0"); rule.onAllNodesWithText("Több megállapítás", substring = true)[0].performClick(); wait("Ezek az adatok hiányoznak"); assertEquals(0, count("Mutasd")); shot("missing")
    }

    @Test @Config(qualifiers = "w412dp-h3200dp-xhdpi") fun `ugras a szakaszra es tobb megallapitas`() {
        full(); val id = runBlocking { testApp.repo.dao.runs().first().first().id }
        start("run/$id"); wait("Számok"); wait("Amin javíts")
        val before = rule.onAllNodesWithText("Miért?").fetchSemanticsNodes().size
        rule.onAllNodesWithText("Több megállapítás", substring = true)[0].performClick()
        rule.waitUntil(5000) { rule.onAllNodesWithText("Miért?").fetchSemanticsNodes().size > before }
        rule.onAllNodesWithText("Miért?")[0].performClick(); wait("Bezárás")
        rule.onAllNodesWithText("Mutasd")[0].performClick(); wait("Kijelölve:"); wait("kijelölt szakasz"); shot("jump")
        rule.onNodeWithText("Kijelölés törlése").performClick(); rule.waitUntil(5000) { count("Kijelölve:") == 0 }
    }

    @Test @Config(qualifiers = "w412dp-h2600dp-xhdpi") fun `testreszabas a feluletrol`() {
        runBlocking { Demo.onboard(testApp) }; start("custom/l/meal_slots"); wait("Tízórai")
        rule.onNodeWithText("Tízórai").performClick(); wait("Mentés")
        rule.onAllNodes(hasSetTextAction())[0].performTextReplacement("Második reggeli"); rule.onNodeWithText("Mentés").performClick(); wait("Második reggeli")
        rule.onNodeWithContentDescription("Új elem").performClick(); wait("Mentés"); rule.onAllNodes(hasSetTextAction())[0].performTextReplacement("Edzés utáni"); rule.onNodeWithText("Mentés").performClick(); wait("Edzés utáni"); shot("custom_list")
        go("food", "Reggeli"); wait("Második reggeli"); wait("Edzés utáni")
        go("custom/v/coach", "Megengedett"); val top = Conf.v("show_top")
        rule.onAllNodes(hasSetTextAction())[0].performTextReplacement("3"); rule.onAllNodesWithContentDescription("Mentés:", substring = true)[0].performClick()
        rule.waitUntil(10000) { Conf.v("show_top") == 3.0 }; assertNotEquals(top, 3.0)
        rule.onAllNodesWithContentDescription("Vissza az alapértékre:", substring = true)[0].performClick(); rule.waitUntil(10000) { Conf.v("show_top") == top }
    }
}
