package hu.runnerapp

import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import com.github.takahirom.roborazzi.captureScreenRoboImage
import hu.runnerapp.data.*
import hu.runnerapp.ui.CoachScreen
import hu.runnerapp.ui.AppTheme
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import okhttp3.mockwebserver.*
import org.junit.*
import org.junit.Assert.*
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.GraphicsMode

/** Tanítás fül és a PC-n futó helyi modell: visszakérdezés, háromféle értékelés, és hogy mindez megmarad. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@OptIn(com.github.takahirom.roborazzi.ExperimentalRoborazziApi::class)
class TeachTest {
    @get:Rule val rule = createComposeRule()
    private val app get() = testApp
    private val pc = MockWebServer(); private val asked = java.util.concurrent.CopyOnWriteArrayList<String>(); @Volatile private var code = 200
    private fun shot(name: String) { rule.waitForIdle(); captureScreenRoboImage("$shots/$name.png") }
    private fun wait(text: String) = rule.waitUntil(20000) { rule.onAllNodesWithText(text, substring = true).fetchSemanticsNodes().isNotEmpty() }
    private fun tap(text: String) { rule.onNodeWithText(text).performScrollTo().performClick(); rule.waitForIdle() }
    private fun cards() = runBlocking { app.repo.taught().map { it.second } }

    @Before fun demo() = runBlocking {
        Demo.onboard(app); app.repo.taught().forEach { app.repo.forget(it.first) }
        pc.dispatcher = object : Dispatcher() { override fun dispatch(r: RecordedRequest): MockResponse = when {
            r.path != "/api/ask" -> MockResponse().setBody("""{"server_time":"2026-12-24T10:00:00.000000Z","changes":{}}""")
            r.getHeader("Authorization") != "Bearer tok" -> MockResponse().setResponseCode(401)
            code != 200 -> MockResponse().setResponseCode(code).setBody("""{"error":"A helyi modell ki van kapcsolva a PC-n."}""")
            else -> { val b = r.body.readUtf8(); asked += b; MockResponse().setBody(if ("\"more\":true" in b) """{"answer":"Bővebben: a könnyű futás építi az alapot.","doubt":true}""" else """{"answer":"Jó úton haladsz ${asked.size}."}""") }
        } }
        pc.start(); app.settings.update { it.copy(serverUrl = pc.url("/").toString(), token = "tok", alarms = "", told = "") }
    }
    @After fun end() { Ear.fake = null; app.settings.update { it.copy(serverUrl = "", serverUrls = "", token = "") }; pc.shutdown() }

    @Test fun `felmond visszakerdez ertekel`() {
        Ear.fake = { Ear.Heard("hogy haladok a fúrással") }
        rule.setContent { AppTheme("dark", "blue_purple") { CoachScreen(5) } }; wait("Tanítsd az asszisztenst"); shot("teach_start")
        rule.onNodeWithContentDescription("Mondom").performScrollTo().performClick(); wait("Jól értettem?"); shot("teach_understood")
        tap("Nem"); rule.onNode(hasSetTextAction()).performTextReplacement("hogy haladok a futással"); tap("Ezt mondtam"); wait("Hasznos volt?"); shot("teach_answer")
        rule.onNodeWithText("Jó úton haladsz 1.").assertExists(); assertTrue(cards().isEmpty())
        tap(" Hasznos, de több kellene"); wait("Bővebben: a könnyű futás"); wait("Ellenőrizd"); assertTrue("\"prev\":\"Jó úton haladsz 1.\"" in asked[1])
        tap("Hasznos"); wait("Megjegyeztem."); wait("Eddig ezt tanultam"); shot("teach_done")
        val c = cards().single(); assertEquals(listOf("hogy haladok a fúrással", "hogy haladok a futással", MORE, true), listOf(c.heard, c.meant, c.rate, c.ok)); assertTrue(c.answer.startsWith("Bővebben"))
        // a kijavított félrehallást legközelebb magától tudja
        rule.onNodeWithContentDescription("Mondom").performScrollTo().performClick(); wait("Jól értettem?"); rule.onNodeWithText("„hogy haladok a futással”").assertExists(); tap("Igen"); wait("Hasznos volt?"); tap(" Nem hasznos"); wait("Kérek másik választ"); tap("Kérek másik választ"); wait("Hasznos volt?"); tap("Hasznos"); wait("Megjegyeztem.")
        assertEquals(listOf(GOOD, BAD, MORE), cards().map { it.rate })
    }

    @Test fun `asszisztens a modellel es nelkule`() = runBlocking {
        val b = Assist(app); b.hear("Szerinted jó formában vagyok a versenyhez képest"); assertTrue(b.reply, b.reply.isNotBlank())
        b.hear("miért jó a lassú kocogás nekem"); assertEquals("Jó úton haladsz ${asked.size}.", b.reply); assertEquals("", b.kind)
        // a beépített válasz elég, amíg nem kértél többet
        val n = asked.size; b.hear("mennyi fehérje van még hátra?"); assertEquals(n, asked.size); assertEquals("food", b.kind)
        app.repo.teach(Taught("2026-12-24T10:00:00Z", "x", "mennyi fehérje van még hátra?", "y", MORE, "food")); b.hear("mennyi fehérje van még hátra?"); assertTrue(b.reply, b.reply.startsWith("Bővebben"))
        code = 503; b.hear("mennyi fehérje van még hátra?"); assertFalse("modell nélkül a beépített válasz szól", b.failed); assertTrue("fehérje" in b.reply)
        b.hear("miért jó a lassú kocogás nekem"); assertTrue(b.failed); assertEquals("A helyi modell ki van kapcsolva a PC-n.", b.reply)
        code = 404; assertTrue(app.sync.ask("x").error!!.contains("legújabb"))
        // a próba semmit nem állít be
        Assist(app, far = true, trial = true).hear("holnap ötkor emlékeztess a boltra"); assertTrue(Alarms.of(app.settings.value).none { it.once })
    }
}
