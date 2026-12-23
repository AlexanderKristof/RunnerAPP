package hu.runnerapp

import android.app.AlarmManager
import android.app.Notification
import android.app.NotificationManager
import android.content.Intent
import android.media.AudioDeviceInfo
import android.media.AudioManager
import android.speech.RecognizerIntent
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import com.github.takahirom.roborazzi.captureScreenRoboImage
import hu.runnerapp.core.*
import hu.runnerapp.data.*
import hu.runnerapp.ui.AssistScreen
import hu.runnerapp.ui.AppTheme
import hu.runnerapp.ui.Root
import java.time.LocalDate
import java.time.LocalDateTime
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.GraphicsMode
import org.robolectric.shadows.AudioDeviceInfoBuilder

/** Az asszisztens: kérés, kétszeri jóváhagyás, értesítés, csengő ébresztő, naptár és a megszólalás szabályai. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@OptIn(com.github.takahirom.roborazzi.ExperimentalRoborazziApi::class)
class AssistTest {
    @get:Rule val rule = createComposeRule()
    private val app get() = testApp
    private val nm get() = app.getSystemService(NotificationManager::class.java)
    private val t get() = LocalDate.now()
    private fun once() = Alarms.of(app.settings.value).filter { it.once }

    @Before fun demo() = runBlocking { Demo.onboard(app); app.settings.update { it.copy(alarmStrong = false, alarms = "", told = "", talkLoud = "", talkHead = true) }; nm.cancelAll() }

    private fun shot(name: String) { rule.waitForIdle(); captureScreenRoboImage("$shots/$name.png") }
    private fun wait(text: String) = rule.waitUntil(20000) { rule.onAllNodesWithText(text, substring = true).fetchSemanticsNodes().isNotEmpty() }

    @Test fun `ketszer kell jovahagyni`() = runBlocking {
        val b = Assist(app); val now = t.atTime(12, 0); val tomorrow = t.plusDays(1).toString()
        app.repo.setPlanDay(PlanDay(tomorrow, "WORKOUT"))
        b.hear("holnap reggel nem fogok edzeni, hanem rakj értesítőt 5 órára", now)
        assertEquals(17 * 60, b.ask!!.at); assertEquals(300, b.ask!!.other); assertTrue(b.planned); assertNull("a fél napra szóló kihagyás nem írja át magától a tervet", b.ask!!.rest)
        b.hear("csengős legyen", now); assertEquals(true, b.ask!!.ring); assertTrue(b.reply, "Csengő ébresztő" in b.reply && "délután 5 óra" in b.reply); assertTrue(b.planned)
        b.edit { it.copy(rest = b.restDay) }
        b.hear("igen", now); assertTrue(b.sure); assertTrue("egy igen még kevés", once().isEmpty())
        b.hear("nem", now); assertFalse(b.sure); assertNotNull(b.ask)
        b.hear("igen", now); b.hear("igen", now)
        val a = once().single(); assertEquals(listOf(tomorrow, 17 * 60, true), listOf(a.date, a.at, a.ring)); assertNull(b.ask)
        assertEquals("REST", app.repo.dao.planDays(tomorrow, tomorrow).first().first().type)
        assertEquals(t.plusDays(1).atTime(17, 0), Alarms.next(t.plusDays(1).atTime(16, 0), app.settings.value)?.takeIf { it.hour == 17 })
        // egész napos kihagyásnál ott a pihenőnap
        app.repo.setPlanDay(PlanDay(tomorrow, "WORKOUT")); b.hear("holnap nem edzek", now); assertEquals(tomorrow, b.ask!!.rest); b.no(); assertEquals("WORKOUT", app.repo.dao.planDays(tomorrow, tomorrow).first().first().type)
        b.hear("szép időnk van", now); assertTrue("nem értettem" in b.reply)
        b.hear("emlékeztess a boltra", now); assertFalse(b.ready(now)); b.hear("9-kor", now); assertTrue(b.ready(now)); assertEquals("Boltra", b.name)
        b.hear("mi a mai edzés?".let { "nem" }, now); b.hear("mi a mai edzés?", now); assertTrue(b.reply, b.reply.startsWith("Ma: ") || "nincs terv" in b.reply)
    }

    @Test fun `egyszeri emlekezteto kipipalhato es elhalaszthato`() = runBlocking {
        val a = Alarm("bolt", "own", "Bevásárlás", 15 * 60, emptyList(), date = t.toString()); Alarms.save(app.settings, a, t.atTime(12, 0))
        assertTrue(Alarms.due(app.repo, app.settings.value, t.atTime(14, 59)).isEmpty())
        Alarms.run(app, t.atTime(15, 0)); Alarms.run(app, t.atTime(15, 1))
        val n = shadowOf(nm).allNotifications.single { it.extras.getString("android.text") == "Bevásárlás" }; assertEquals(listOf("Kész", "10 perc múlva"), n.actions.map { it.title.toString() })
        Alarms.answer(app, "bolt", 1, Alarms.LATER, t.atTime(15, 2)); assertEquals(15 * 60 + 12, once().single().at)
        assertEquals(1, Alarms.due(app.repo, app.settings.value, t.atTime(15, 12)).size)
        Alarms.answer(app, "bolt", 1, Alarms.DONE); assertTrue(once().single().done); assertTrue(Alarms.due(app.repo, app.settings.value, t.atTime(15, 12)).isEmpty())
        // kikapcsolt telefon után másnap is szól
        Alarms.save(app.settings, a.copy(id = "regi", date = t.minusDays(1).toString())); assertEquals(1, Alarms.due(app.repo, app.settings.value, t.atTime(9, 0)).size)
    }

    @Test fun `csengo ebreszto`() = runBlocking {
        org.robolectric.shadows.ShadowAlarmManager.setCanScheduleExactAlarms(true); Alarms.DEFAULT.forEach { Alarms.save(app.settings, it.copy(on = false)) }
        val at = LocalDateTime.now().plusMinutes(1)
        Alarms.save(app.settings, Alarm("kel", "own", "Ébresztő", at.hour * 60 + at.minute, emptyList(), date = at.toLocalDate().toString(), ring = true)); Alarms.schedule(app, app.settings.value)
        assertNotNull(app.getSystemService(AlarmManager::class.java).nextAlarmClock)
        Alarms.run(app, at)
        val n = shadowOf(nm).allNotifications.single { it.channelId == "ebreszto" }
        assertTrue(n.flags and Notification.FLAG_INSISTENT != 0); assertNotNull(n.fullScreenIntent); assertEquals(android.media.AudioAttributes.USAGE_ALARM, nm.getNotificationChannel("ebreszto").audioAttributes.usage)
        // ismétlődőnél a halasztás külön egyszeri jelzés, a heti rend marad
        Alarms.save(app.settings, Alarm("heti", "own", "Kelés", 360, listOf(1, 2), ring = true)); Alarms.answer(app, "heti", 1, Alarms.LATER, t.atTime(6, 1))
        assertEquals(371, Alarms.of(app.settings.value).single { it.id == "heti+" }.at); assertEquals(360, Alarms.of(app.settings.value).single { it.id == "heti" }.at)
        rule.setContent { AppTheme("dark", "blue_purple") { RingScreen("Ébresztő", {}, {}) } }; shot("assist_ring")
    }

    @Test fun `mikor beszelhet`() {
        val am = app.getSystemService(AudioManager::class.java); am.ringerMode = AudioManager.RINGER_MODE_NORMAL
        fun may() = Talk.may(app, app.settings.value)
        assertFalse("hangszórón engedély nélkül csend", may()); app.settings.update { it.copy(talkLoud = "yes") }; assertTrue(may())
        am.ringerMode = AudioManager.RINGER_MODE_VIBRATE; assertFalse(may())
        shadowOf(am).setOutputDevices(listOf(AudioDeviceInfoBuilder.newBuilder().setType(AudioDeviceInfo.TYPE_BLUETOOTH_A2DP).build())); assertTrue("fülhallgatón rezgő módban is", may())
        app.settings.update { it.copy(talkHead = false) }; assertFalse(may()); shadowOf(am).setOutputDevices(emptyList())
    }

    @Test fun `asszisztens kartya`() {
        runBlocking { app.repo.setPlanDay(PlanDay(t.plusDays(1).toString(), "WORKOUT")) }
        var closed = false; rule.setContent { AppTheme("dark", "blue_purple") { AssistScreen(0, { closed = true }) { } } }
        wait("Miben segíthetek?"); shot("assist_empty")
        fun type(s: String) { rule.onNode(hasSetTextAction() and (hasText("Írd be, vagy mondd") or hasText("Javítás", substring = true))).performTextInput(s); rule.onNodeWithContentDescription("Küldés").performClick() }
        type("holnap reggel nem fogok edzeni, hanem rakj csengős értesítőt délután 5 órára, hogy induljak futni"); wait("Jól értettem?"); shot("assist_ask")
        rule.onNodeWithText("Igen, mehet").performScrollTo().performClick(); wait("Biztos?"); shot("assist_sure"); assertTrue(once().isEmpty())
        rule.onNodeWithText("Igen, biztos").performScrollTo().performClick(); wait("Kész: az ébresztő beállítva"); wait("Vár rád"); shot("assist_done")
        rule.onNodeWithText("Csak írj").performScrollTo().performClick(); rule.onNodeWithText("Biztos").performClick(); rule.waitForIdle(); assertEquals("no", app.settings.value.talkLoud)
        rule.onNode(isToggleable()).performScrollTo().performClick(); rule.waitForIdle(); assertTrue(once().single().done)
        rule.onNodeWithContentDescription("Bezárás").performScrollTo().performClick(); assertTrue(closed)
    }

    @Test fun `asszisztens beallitasai`() {
        rule.setContent { Root("settings") }; wait("Asszisztens"); rule.onNodeWithText("Asszisztens").performClick(); wait("Meghallgatom"); shot("assist_settings")
    }

    @Test fun `mikrofon a ma oldalon`() {
        rule.setContent { Root() }; wait("Összegzés"); rule.onNodeWithContentDescription("Szólj az asszisztensnek").performClick()
        assertEquals(AssistActivity::class.java.name, shadowOf(app).nextStartedActivity.component?.className); shot("assist_today")
    }

    @Test fun `a rendszer is megtalalja`() {
        val pm = app.packageManager
        assertTrue(pm.queryIntentActivities(Intent(Intent.ACTION_ASSIST).setPackage(app.packageName), 0).any { it.activityInfo.name == AssistActivity::class.java.name })
        val c = org.robolectric.Robolectric.buildActivity(AssistActivity::class.java).setup()
        val i = shadowOf(c.get()).nextStartedActivityForResult.intent; assertEquals(RecognizerIntent.ACTION_RECOGNIZE_SPEECH, i.action); assertEquals("hu-HU", i.getStringExtra(RecognizerIntent.EXTRA_LANGUAGE)); c.pause().stop().destroy()
    }
}
