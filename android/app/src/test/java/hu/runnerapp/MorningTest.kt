package hu.runnerapp

import android.app.KeyguardManager
import android.app.NotificationManager
import android.content.Intent
import android.media.AudioManager
import android.os.PowerManager
import androidx.compose.ui.test.*
import com.github.takahirom.roborazzi.captureScreenRoboImage
import hu.runnerapp.core.*
import hu.runnerapp.data.*
import hu.runnerapp.ui.Root
import java.io.ByteArrayOutputStream
import java.security.MessageDigest
import java.time.LocalDate
import java.time.ZoneId
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.apache.commons.compress.compressors.bzip2.BZip2CompressorOutputStream
import org.junit.Assert.*
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.GraphicsMode

/** Reggeli köszöntés: mikor szólal meg, mit mond, és hogyan érkezik meg Imre hangja. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@OptIn(com.github.takahirom.roborazzi.ExperimentalRoborazziApi::class)
class MorningTest {
    @get:Rule val rule = androidx.compose.ui.test.junit4.createComposeRule()
    private val app get() = testApp
    private val nm get() = app.getSystemService(NotificationManager::class.java)
    private val t get() = LocalDate.now()
    private fun awake(on: Boolean) { shadowOf(app.getSystemService(PowerManager::class.java)).turnScreenOn(on); shadowOf(app.getSystemService(KeyguardManager::class.java)).setKeyguardLocked(!on) }
    private fun greeted(): Boolean = generateSequence { shadowOf(app).nextStartedService }.any { it.component?.className == TalkService::class.java.name }
    private fun slept(end: String) = runBlocking { app.repo.editDaily(t.toString()) { it.copy(sleep_min = 400, sleep = CoreJson.encodeToString(SleepData("${t.minusDays(1)}T23:10", "${t}T$end", 400))) } }

    @Before fun demo() = runBlocking {
        Demo.onboard(app); nm.cancelAll(); awake(false); app.getSystemService(AudioManager::class.java).ringerMode = AudioManager.RINGER_MODE_VIBRATE
        app.settings.update { it.copy(alarmStrong = false, alarms = "", told = "", morning = true, morningFrom = 360, morningTo = 660, morningLoud = true, morningMuted = true, talkHead = true, spot = "48.1,20.8") }
    }

    @Test fun `ebredes utan egyszer koszon`() = runBlocking {
        Morning.run(app, t.atTime(6, 30)); assertFalse("alvó telefonnál csend", greeted())
        slept("02:10"); Morning.run(app, t.atTime(6, 35)); assertFalse("az éjszakai felkelés nem ébredés", greeted())
        slept("06:32"); Morning.run(app, t.atTime(5, 59)); assertFalse("a beállított idő előtt csend", greeted())
        Morning.run(app, t.atTime(6, 40)); assertTrue(greeted()); Morning.run(app, t.atTime(6, 45)); assertFalse("naponta egyszer", greeted())
    }

    @Test fun `mas jelek es a csend`() = runBlocking {
        awake(true); shadowOf(nm); nm.setInterruptionFilter(NotificationManager.INTERRUPTION_FILTER_PRIORITY); Morning.run(app, t.atTime(7, 0)); assertFalse("Ne zavarjanak alatt vár", greeted())
        nm.setInterruptionFilter(NotificationManager.INTERRUPTION_FILTER_ALL); Morning.run(app, t.atTime(7, 5)); assertTrue("a használt telefon is ébredés", greeted())
        awake(false); app.settings.update { it.copy(told = "") }
        Alarms.save(app.settings, Alarm("kel", "own", "Ébresztő", 390, emptyList(), date = t.toString(), ring = true)); Alarms.answer(app, "kel", 1, Alarms.DONE, t.atTime(6, 31))
        Morning.run(app, t.atTime(6, 35)); assertTrue("a leállított ébresztő is ébredés", greeted())
        // hang nélkül csak az értesítés jön
        app.settings.update { it.copy(told = Reminders.mark(it, "morning", ""), morningMuted = false) }; Morning.run(app, t.atTime(6, 40)); assertFalse(greeted())
        assertTrue(shadowOf(nm).allNotifications.any { it.extras.getString("android.title") == "Jó reggelt!" })
    }

    @Test fun `csak otthon szolal meg`() = runBlocking {
        val real = Place.find; var at: Place.Spot? = Place.Spot(47.5, 19.0, 30.0); Place.find = { at }
        try {
            awake(true); assertTrue(Place.setHome(app, app.settings)); assertEquals("47.5000,19.0000", app.settings.value.home)
            fun morning(): Boolean { nm.cancelAll(); app.settings.update { it.copy(told = "") }; runBlocking { Morning.run(app, t.atTime(7, 0)) }; return greeted() }
            fun shown() = shadowOf(nm).allNotifications.any { it.extras.getString("android.title") == "Jó reggelt!" }
            at = Place.Spot(47.501, 19.0, 60.0); assertTrue("a szomszéd szobában is otthon", morning())
            at = Place.Spot(47.51, 19.0, 60.0); assertFalse("egy kilométerre már nem", morning()); assertTrue(shown())
            at = Place.Spot(47.5, 19.0, 3000.0); assertFalse("pontatlan helynél nem szól", morning()); assertTrue(shown())
            at = null; assertFalse("ismeretlen helynél nem szól", morning()); assertTrue(shown()); assertFalse(Place.setHome(app, app.settings))
            app.settings.update { it.copy(home = "") }; assertTrue("kikapcsolva bárhol szól", morning())
        } finally { Place.find = real; app.settings.update { it.copy(home = "") } }
    }

    @Test fun `mikor nezi meg`() {
        val p = app.settings.value; val n = t.atTime(5, 0)
        assertEquals(t.atTime(6, 0), Morning.next(n, p)); assertEquals(t.atTime(6, 5), Morning.next(t.atTime(6, 0), p)); assertEquals(t.plusDays(1).atTime(6, 0), Morning.next(t.atTime(11, 0), p))
        assertEquals(t.plusDays(1).atTime(6, 0), Morning.next(t.atTime(7, 0), p.copy(told = "morning=$t"))); assertNull(Morning.next(n, p.copy(morning = false)))
    }

    @Test fun `mit mond`() = runBlocking {
        val server = MockWebServer(); server.start(); WeatherApi.base = server.url("/").toString()
        val zone = ZoneId.systemDefault(); val now = t.atTime(7, 0); val d0 = t.atStartOfDay(zone).toEpochSecond(); val off = zone.rules.getOffset(now).totalSeconds
        // a lekérdezés a valódi órát használja, ezért minden óra egyforma
        fun col(v: Any) = List(24) { v }.joinToString(",", "[", "]")
        server.enqueue(MockResponse().setBody("""{"utc_offset_seconds":$off,"hourly":{"time":${List(24) { d0 + it * 3600 }},"temperature_2m":${col(3.2)},"apparent_temperature":${col(0.8)},"precipitation_probability":${col(70)},"precipitation":${col(0.4)},"wind_speed_10m":${col(12)},"snowfall":${col(0)}}}"""))
        slept("06:32"); app.repo.setPlanDay(PlanDay(t.toString(), "WORKOUT"))
        Alarms.save(app.settings, Alarm("auto", "own", "Vidd el az autót", 17 * 60 + 30, emptyList(), date = t.toString()), now)
        val x = Morning.text(app, now); server.shutdown()
        assertTrue(x, x.startsWith("Jó reggelt! Ma ") && "6 órát 40 percet aludtál." in x && "Most 3 fok van, 1 foknak érződik." in x && "Este eső várható, a legnagyobb esély 70 százalék" in x && "A mai program: " in x && "17:30-kor: Vidd el az autót." in x && x.endsWith("Szép napot!"))
        assertTrue("latitude=48.1&longitude=20.8" in server.takeRequest().path!!)
        assertTrue(Say.words(x), "tizenhét óra harminc perckor: Vidd el az autót." in Say.words(x))
    }

    @Test fun `a felolvaso ertesitessel indul`() {
        val c = Robolectric.buildService(TalkService::class.java, Intent().putExtra("text", "Próba.")).create().startCommand(0, 1)
        assertEquals("beszed", shadowOf(c.get()).lastForegroundNotification.channelId); c.destroy()
    }

    private fun pack(vararg names: String): ByteArray = ByteArrayOutputStream().also { o -> BZip2CompressorOutputStream(o).use { x ->
        names.forEach { n -> x.write(ByteArray(1024).also { h -> n.toByteArray().copyInto(h); "00000000003".toByteArray().copyInto(h, 124); h[156] = '0'.code.toByte(); "abc".toByteArray().copyInto(h, 512) }) }; x.write(ByteArray(1024))
    } }.toByteArray()

    @Test fun `imre hangja csak ellenorizve`() = runBlocking {
        val server = MockWebServer(); server.start(); val url = Voice.pack.url; val sha = Voice.pack.sha; Voice.pack.url = server.url("/i").toString()
        try {
            val b = pack("x/hu_HU-imre-medium.onnx", "x/tokens.txt", "../../rossz.txt"); fun send(x: ByteArray) = server.enqueue(MockResponse().setBody(okio.Buffer().write(x)))
            send(b); assertTrue(Voice.download(app)!!.contains("sérült")); assertFalse(Voice.ready.value)
            Voice.pack.sha = MessageDigest.getInstance("SHA-256").digest(b).joinToString("") { "%02x".format(it) }
            server.enqueue(MockResponse().setResponseCode(503)); assertTrue(Voice.download(app)!!.contains("internet"))
            send(b); assertNull(Voice.download(app)); assertTrue(Voice.ready.value)
            assertEquals(setOf("hu_HU-imre-medium.onnx", "tokens.txt"), java.io.File(app.filesDir, "imre").list()!!.toSet()); assertFalse(java.io.File(app.filesDir.parentFile, "rossz.txt").exists())
            assertNull("ha a motor nem indul, a telefon hangja marad", Voice.make(app, "ˈɑ.", 1f))
        } finally { Voice.pack.url = url; Voice.pack.sha = sha; java.io.File(app.filesDir, "imre").deleteRecursively(); Voice.check(app); server.shutdown() }
    }

    @Test fun beallitasai() {
        app.settings.update { it.copy(home = "47.5,19.0") }
        rule.setContent { Root("settings") }; fun wait(x: String) = rule.waitUntil(20000) { rule.onAllNodesWithText(x, substring = true).fetchSemanticsNodes().isNotEmpty() }
        wait("Asszisztens"); rule.onNodeWithText("Asszisztens").performClick(); wait("Reggeli köszöntés"); rule.onNodeWithText("Kipróbálom most").performScrollTo(); rule.waitForIdle(); captureScreenRoboImage("$shots/morning_settings.png")
        rule.onNodeWithText("Letöltöm most").performScrollTo(); rule.waitForIdle(); captureScreenRoboImage("$shots/morning_voice.png")
        rule.onNodeWithText("Ettől: ", substring = true).performScrollTo().performClick(); wait("Mikortól figyelje?")
    }
}
