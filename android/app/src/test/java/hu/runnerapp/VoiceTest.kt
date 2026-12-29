package hu.runnerapp

import android.app.NotificationManager
import android.speech.SpeechRecognizer
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import com.github.takahirom.roborazzi.captureScreenRoboImage
import hu.runnerapp.core.*
import hu.runnerapp.data.*
import androidx.compose.runtime.CompositionLocalProvider
import hu.runnerapp.ui.LocalMapStub
import hu.runnerapp.ui.Root
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.GraphicsMode

/** Étkezés bemondása a naplóig, és a „figyelsz” utáni beszélgetés. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@OptIn(com.github.takahirom.roborazzi.ExperimentalRoborazziApi::class)
class VoiceTest {
    @get:Rule val rule = createComposeRule()
    private val app get() = testApp
    private val nm get() = app.getSystemService(NotificationManager::class.java)
    private fun shot(name: String) { rule.waitForIdle(); captureScreenRoboImage("$shots/$name.png") }
    private fun wait(text: String) = rule.waitUntil(20000) { rule.onAllNodesWithText(text, substring = true).fetchSemanticsNodes().isNotEmpty() }
    private fun tap(text: String) { rule.onAllNodesWithText(text).onLast().performScrollTo().performClick(); rule.waitForIdle() }
    private fun list(text: String) { rule.onAllNodes(hasScrollToIndexAction()).onFirst().performScrollToNode(hasText(text, substring = true)); rule.waitForIdle() }
    private suspend fun logs() = app.repo.dao.foodLogs(today()).first().filter { it.date == today() }

    @Before fun demo() = runBlocking { Demo.onboard(app); logs().forEach { app.repo.delete(it) }; nm.cancelAll(); app.settings.update { it.copy(alarms = "", told = "", talkLoud = "no") } }
    @After fun mic() { Ear.fake = null }

    @Test fun `bemondott etkezes a naploig`() {
        val go = CompletableDeferred<Unit>(); val said = "ettem két protein pudingot, egy csirkemellsonkás szendvicset, két burritót és ittam egy kávét tejjel, nem ettem kenyeret"
        Ear.fake = { part -> part("ettem két protein"); go.await(); Ear.Heard(said) }
        rule.setContent { Root("meal_voice?date=${today()}&slot=lunch") }; wait("ettem két protein"); shot("meal_listen"); go.complete(Unit)
        wait("Fehérjepuding"); shot("meal_confirm"); assertTrue("mentés előtt semmi", runBlocking { logs() }.isEmpty())
        rule.onNodeWithText("„nem ettem kenyeret”").assertExists()
        list("Becslés: ezt az ételt nem ismerem"); shot("meal_guess")
        list("400 g"); tap("400 g"); wait("Szokásos adag"); rule.onNode(hasSetTextAction() and hasText("400")).performTextReplacement("300"); tap("Mentés".takeIf { rule.onAllNodesWithText("Kész").fetchSemanticsNodes().isEmpty() } ?: "Kész"); rule.waitForIdle(); wait("300 g")
        list("A mai nap ezzel együtt"); shot("meal_sum")
        rule.onNodeWithText("Mentés").performScrollTo().performClick(); rule.waitUntil(20000) { runBlocking { logs() }.size == 4 }
        val ls = runBlocking { logs() }; assertTrue(ls.all { it.source == VOICE && it.said == said && it.slot == "lunch" && it.dirty == 1 }); assertTrue(300.0 in ls.map { it.grams })
        val fs = runBlocking { app.repo.dao.foods().first() }; assertEquals(GUESS, fs.single { it.name == "Burritó" }.category); assertEquals(0, fs.single { it.name == "Burritó" }.allowed)
    }

    @Test fun `hibak es kezi bevitel`() {
        Ear.fake = { Ear.failed(SpeechRecognizer.ERROR_NETWORK, "") }
        rule.setContent { Root("meal_voice?date=${today()}") }; wait("internet kellene"); shot("meal_error")
        rule.onNode(hasSetTextAction()).performTextInput("két tojást"); tap("Értelmezés újra"); wait("Tojás, egész"); assertTrue(runBlocking { logs() }.isEmpty())
        rule.onAllNodesWithContentDescription("Törlés: Tojás, egész").onFirst().performScrollTo().performClick(); rule.waitForIdle(); rule.onNodeWithText("Tojás, egész").assertDoesNotExist()
        Ear.fake = null
        assertTrue(runBlocking { Ear.hear(app, false) }.error!!.contains("mikrofon", true))
        assertEquals("két tojást", Ear.failed(SpeechRecognizer.ERROR_NO_MATCH, "két tojást").text); assertNull(Ear.failed(SpeechRecognizer.ERROR_NO_MATCH, "két tojást").error)
    }

    @Test fun `szokasos reggeli es tanulas`() = runBlocking {
        val fs = app.repo.dao.foods().first(); fun f(n: String) = fs.first { it.name == n }
        app.repo.dao.foodLogs(addDays(today(), -60)).first().forEach { app.repo.delete(it) }
        suspend fun ate(ago: Int, vararg n: String) = app.repo.save(*n.map { FoodLog(date = addDays(today(), -ago), slot = "breakfast", food_id = f(it).id, grams = 100.0 + ago) }.toTypedArray())
        ate(1, "Banán"); ate(2, "Zabpehely", "Tej 1,5%"); ate(4, "Zabpehely", "Tej 1,5%")
        val d = MealDraft(app.repo, today(), ""); d.read("a szokásos reggelim és egy alma", 480)
        assertEquals(setOf("Zabpehely", "Tej 1,5%", "Alma"), d.lines.map { it.food!!.name }.toSet()); assertEquals(102.0, d.lines.first { it.usual }.grams, 0.0); assertTrue(d.lines.all { it.slot == "breakfast" })
        // amit kicserél, azt legközelebb magától tudja
        d.read("egy fitt csodát ettem", 480); assertTrue(d.lines.single().made); d.pick(d.lines.single(), f("Skyr natúr"), null, 150.0); d.save()
        d.read("két fitt csoda", 480); assertEquals("Skyr natúr", d.lines.single().food!!.name); assertFalse(d.lines.single().guessFood)
        d.read("tegnap ebédre rizst", 480); assertEquals(addDays(today(), -1), d.date); assertEquals("lunch", d.lines.single().slot)
        d.read("", 480); assertTrue(d.save().isEmpty())
        assertEquals(listOf("breakfast", "snack1", "lunch", "snack2", "dinner", "extra"), listOf(480, 660, 780, 960, 1140, 1380).map(::slotAt))
    }

    @Test fun `figyelsz utan beszelget`() = runBlocking {
        val said = mutableListOf<String>(); var q = ArrayDeque<String>(); Ear.fake = { q.removeFirstOrNull()?.let { Ear.Heard(it) } ?: Ear.Heard("", "Nem hallottam semmit.") }
        fun talk(vararg x: String): List<String> { said.clear(); q = ArrayDeque(x.toList()); runBlocking { Wake.talk(app) { said += it } }; return said }
        fun title() = shadowOf(nm).allNotifications.last { it.channelId == "valasz" }
        Demo.runs(app, 3); app.repo.save(FoodLog(date = today(), slot = "lunch", food_id = app.repo.dao.foods().first().first { it.name == "Banán" }.id, grams = 100.0))
        assertTrue(talk("mennyi fehérje van még hátra?").toString(), "gramm fehérjét ettél" in said[1]); assertEquals("„mennyi fehérje van még hátra?”", title().extras.getString("android.title"))
        assertTrue(talk("mennyit futottam a héten?")[1].contains("héten")); assertTrue(talk("hogy sikerült a futásom?")[1], "átlagtempó" in said[1]); assertTrue(talk("mit javasolsz mára?")[1].isNotBlank()); assertTrue(talk("mennyit aludtam?")[1].contains("alvás"))
        fun once() = Alarms.of(app.settings.value).filter { it.once }
        talk("holnap délután ötkor emlékeztess a boltra", "igen"); assertTrue("egy igen kevés, a csend nem jóváhagyás", once().isEmpty()); assertEquals("Nem mentettem el semmit.", said.last())
        talk("holnap délután ötkor emlékeztess a boltra", "igen", "igen"); assertEquals(1020, once().single().at)
        assertTrue(talk("ettem két tojást").toString(), "Beírjam?" in said[1]); assertTrue("igen nélkül étkezést nem ment", logs().size == 1)
        talk("ettem két tojást", "nem"); assertEquals("Rendben, nem írtam be.", said.last()); assertEquals(1, logs().size)
        talk("ettem két tojást", "ettem egy almát is", "igen"); assertEquals(3, logs().size); assertEquals("Beírtam a naplóba, 2 tétel.", said.last())
        assertEquals("Igen, figyelek.", said.first())
    }

    @Test fun `edzes bemondva`(): Unit = runBlocking {
        val r = app.repo; r.dao.planDays(today(), today()).first().forEach { r.delete(it) }; r.dao.sessions().first().forEach { r.delete(it) }
        val tpl = r.dao.templates().first().first { it.name == "Otthoni teljes test A" }; val its = r.dao.templateItems(tpl.id).first(); val brain = Assist(app)
        suspend fun sets() = r.dao.allSets().first()
        suspend fun hear(x: String): String { brain.hear(x); return brain.reply }
        assertTrue("nincs edzés a tervben" in hear("megvolt az edzés")); assertFalse(brain.waits)
        r.setPlanDay(PlanDay(today(), "WORKOUT", templateId = tpl.id)); val was = sets().size
        assertTrue(hear("megvolt az edzés"), "a terv szerinti számokkal" in brain.reply && "Mehet?" in brain.reply); assertEquals("igen nélkül nem ment", was, sets().size)
        hear("nem"); assertFalse(brain.waits); assertEquals(was, sets().size)
        hear("megcsináltam a mai edzést, 40 perc volt"); assertTrue(brain.reply, "40 perc" in brain.reply); hear("fekvőtámasz 3x15 volt"); assertTrue(brain.work!!.lines.any { it.startsWith("Fekvőtámasz") && "15 ismétlés" in it }); hear("igen")
        assertEquals("Beírtam. Szép munka!", brain.reply); assertEquals(was + its.sumOf { it.sets }, sets().size); assertEquals("done", r.dao.planDays(today(), today()).first().single().status)
        val ses = r.dao.sessions().first().single(); assertEquals(40L, java.time.Duration.between(parseInstant(ses.start_time), parseInstant(ses.end_time!!)).toMinutes()); assertNotNull(r.workoutReport(ses.id))
        assertTrue("már be van írva" in hear("megvolt az edzés"))
        // külön bemondott gyakorlatok egy edzésbe gyűlnek
        hear("guggolás négyszer tíz 20 kilóval"); hear("igen"); hear("plank 3x45 másodperc"); hear("igen"); assertEquals(2, r.dao.sessions().first().size); assertEquals(was + its.sumOf { it.sets } + 7, sets().size)
        assertTrue(hear("mennyi ideig tart az edzés?"), "öltözéssel együtt" in brain.reply && "Az utóbbi négy hétben egy edzésed átlagosan 40 perc" in brain.reply)
    }

    @Test fun `futas kozben valaszol`(): Unit = runBlocking {
        val said = mutableListOf<String>(); var q = ArrayDeque<String>(); Ear.fake = { q.removeFirstOrNull()?.let { Ear.Heard(it) } ?: Ear.Heard("", "Nem hallottam semmit.") }
        suspend fun talk(vararg x: String): String { said.clear(); q = ArrayDeque(x.toList()); Wake.talk(app) { said += it }; return said.last() }
        val k = shadowOf(app.getSystemService(android.app.KeyguardManager::class.java)); k.setKeyguardLocked(true)
        app.settings.update { it.copy(wake = true, wakeLocked = false, wakeLoud = false, talkLoud = "", voice = true) }; assertFalse(Wake.may(app)); assertFalse(Wake.loud(app))
        app.recorder.start(0); (0..200).forEach { app.recorder.add(Fix(it * 1000L, 47.5 + it * 3.0 / 111195, 19.0, 5.0, 100.0)) }
        try {
            assertTrue("rögzítés közben zárolva is hall, és hangosan felel", Wake.may(app) && Wake.loud(app))
            assertTrue(talk("hol tartok?"), said.first() == "Igen, figyelek." && "0,6 kilométer, 3 perc" in said.last() && "Átlagtempó" in said.last())
            assertTrue("Szünet" in talk("állj")); assertEquals(hu.runnerapp.track.RecState.PAUSED, app.recorder.flow.value.state); assertTrue("Megy tovább" in talk("folytatom")); assertEquals(hu.runnerapp.track.RecState.RUNNING, app.recorder.flow.value.state)
            assertTrue("piros gomb" in talk("fejezd be")); assertTrue(talk().startsWith("Nem hallottam semmit."))
            Wake.state.value = Wake.State.LISTEN; k.setKeyguardLocked(false)
            rule.setContent { CompositionLocalProvider(LocalMapStub provides true) { Root("record") } }; wait("Figyelek, mondd"); shot("run_listen")
            app.settings.update { it.copy(wake = false) }; Wake.state.value = Wake.State.OFF; wait("ki van kapcsolva"); shot("run_deaf")
        } finally { app.recorder.discard(); Wake.state.value = Wake.State.OFF; k.setKeyguardLocked(false); app.settings.update { it.copy(wake = false) } }
    }

    @Test fun `figyeles feltetelei`() {
        app.settings.update { it.copy(wake = true) }; assertFalse("engedély és modell nélkül nem indul", Wake.on(app)); assertTrue(Wake.may(app))
        Wake.hold("assist", true); assertFalse(Wake.may(app)); Wake.hold("assist", false)
        val k = shadowOf(app.getSystemService(android.app.KeyguardManager::class.java)); k.setKeyguardLocked(true); assertFalse(Wake.may(app)); app.settings.update { it.copy(wakeLocked = true) }; assertTrue(Wake.may(app)); k.setKeyguardLocked(false)
        Wake.nudge(app); assertTrue(shadowOf(nm).allNotifications.any { it.extras.getString("android.title") == "Koppints, és újra figyelek" })
        assertEquals("f ēi j iě", Wake.form(listOf("f", "ēi", "j", "iě"))); assertNull(Wake.form(listOf("M", "IY1", "T"))); assertNull(Wake.form(List(12) { "F" }))
        val c = org.robolectric.Robolectric.buildService(WakeService::class.java).create().startCommand(0, 1); assertEquals("figyel", shadowOf(c.get()).lastForegroundNotification.channelId); c.destroy()
        app.settings.update { it.copy(wake = false, wakeLocked = false) }
    }

    @Test fun `beallitas es gombok`() {
        app.settings.update { it.copy(wake = true) }; rule.setContent { Root("settings") }; wait("Asszisztens"); rule.onNodeWithText("Asszisztens").performClick(); wait("figyelsz"); rule.onNodeWithText("Hangosan válaszoljon").performScrollTo(); shot("wake_settings"); app.settings.update { it.copy(wake = false) }
    }
    @Test fun `mikrofon az etrendben`() { rule.setContent { Root("food") }; wait("Elmondom, mit ettem"); shot("meal_food") }
    @Test fun `mikrofon a coachban`() { rule.setContent { Root("coach") }; rule.waitUntil(20000) { rule.onAllNodesWithContentDescription("Szólj az asszisztensnek").fetchSemanticsNodes().isNotEmpty() }; shot("coach_mic") }
}
