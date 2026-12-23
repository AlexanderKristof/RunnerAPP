package hu.runnerapp

import android.app.NotificationManager
import android.content.Intent
import android.content.pm.PackageInstaller
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import com.github.takahirom.roborazzi.captureScreenRoboImage
import hu.runnerapp.data.*
import hu.runnerapp.ui.LocalMapStub
import hu.runnerapp.ui.Root
import java.io.File
import java.io.IOException
import java.security.MessageDigest
import kotlinx.coroutines.runBlocking
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import okio.Buffer
import org.junit.After
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/** Frissítés a GitHub-kiadásokból, helyi próbaszerverrel. */
@RunWith(RobolectricTestRunner::class)
@OptIn(com.github.takahirom.roborazzi.ExperimentalRoborazziApi::class)
class UpdateTest {
    @get:Rule val rule = createComposeRule()
    private val app = testApp
    private val apk = ByteArray(300_000) { (it % 251).toByte() }
    private val server = MockWebServer()
    private val hash = MessageDigest.getInstance("SHA-256").digest(apk).joinToString("") { "%02x".format(it) }
    @After fun stop() { runCatching { server.shutdown() } }

    private fun updater(tag: String = "v9.1.0", name: String = "RunnerAPP-v9.1.0.apk", digest: String? = "sha256:$hash", url: String? = null, code: Int = 200, body: ByteArray = apk): Updater {
        server.start()
        val base = server.url("/dl/").toString()
        val json = """{"tag_name":"$tag","assets":[{"name":"RunnerAPP-Setup-9.1.0.exe","size":5,"digest":"sha256:00","browser_download_url":"${base}x.exe"},{"name":"$name","size":${body.size},"digest":${digest?.let { "\"$it\"" }},"browser_download_url":"${url ?: (base + name)}"}]}"""
        server.dispatcher = object : Dispatcher() { override fun dispatch(request: RecordedRequest) = if (request.path == "/latest") MockResponse().setResponseCode(code).setBody(json) else MockResponse().setBody(Buffer().write(body)) }
        return Updater(app, server.url("/latest").toString(), base, true)
    }

    @Test fun `verziok sorrendje`() {
        assertTrue(Updater.newer("1.0.1", "1.0.0")); assertTrue(Updater.newer("1.0.10", "1.0.9")); assertTrue(Updater.newer("2.0", "1.9.9"))
        assertFalse(Updater.newer("1.0", "1.0.0")); assertFalse(Updater.newer("1.0.0", "1.0.1")); assertFalse(Updater.newer("", "1.0.0"))
        assertEquals(File(System.getProperty("shared.dir")!!, "version.txt").readText().trim(), BuildConfig.VERSION_NAME)
    }

    @Test fun `letolt es ellenoriz`() = runBlocking {
        val u = updater(); val r = u.check("1.0.0")!!
        assertEquals("9.1.0", r.version); assertNull(u.check("9.1.0"))
        val pct = mutableListOf<Int>(); val f = u.download(r) { pct += it }
        assertArrayEquals(apk, f.readBytes()); assertEquals(100, pct.last())
        val n = server.requestCount; u.download(r); assertEquals("a kész letöltést nem kéri újra", n, server.requestCount)
        try { u.download(r.copy(sha256 = "0".repeat(64))); fail() } catch (e: IOException) { assertTrue("sérült" in e.message!!) }
        assertEquals(0, f.parentFile!!.listFiles()!!.size)
    }

    @Test fun `gyanus kiadast nem fogad el`() = runBlocking { assertNull(updater(url = "https://pelda.hu/RunnerAPP-v9.1.0.apk").check("1.0.0")) }
    @Test fun `ellenorzoosszeg nelkul nem fogad el`() = runBlocking { assertNull(updater(digest = null).check("1.0.0")) }
    @Test fun `meg nincs kiadas`() = runBlocking { val u = updater(code = 404); assertNull(u.check("1.0.0")); u.find(); assertEquals("Ez a legfrissebb verzió.", u.state.value.msg) }

    @Test fun `halozati hiba es kikapcsolt frissito`() = runBlocking {
        val u = updater(code = 500); u.find(); assertTrue("GitHub" in u.state.value.msg); assertEquals("", u.state.value.busy)
        val off = Updater(app, server.url("/latest").toString(), "x", false); val n = server.requestCount; off.find(); assertEquals(n, server.requestCount)
    }

    @Test fun `telepitot indit de rogzites kozben nem`() = runBlocking {
        val u = updater(); u.find(); assertEquals("9.1.0", u.state.value.found?.version)
        app.recorder.start(0L); assertTrue(u.busy())
        u.run(); assertTrue("rögzítését" in u.state.value.msg); assertEquals(0, app.packageManager.packageInstaller.mySessions.size)
        app.recorder.discard(); assertFalse(u.busy())
        // nyitott edzésnél csak a magától induló telepítés vár, a nyitva felejtett pedig azt sem tartja vissza
        val w = WorkoutSession(date = today(), start_time = nowIso()); app.repo.save(w); assertTrue(u.busy())
        app.repo.save(w.copy(start_time = "2026-01-01T08:00:00.000000Z")); assertFalse(u.busy()); app.repo.save(w)
        u.run(); assertEquals("Telepítés…", u.state.value.busy); assertEquals(1, app.packageManager.packageInstaller.mySessions.size)
    }

    @Test fun `a hatterben ertesitest kuld a megerositeshez`() {
        UpdateReceiver().onReceive(app, Intent().putExtra(PackageInstaller.EXTRA_STATUS, PackageInstaller.STATUS_FAILURE_BLOCKED)); assertEquals("A telefon letiltotta a telepítést.", app.updater.state.value.msg)
        UpdateReceiver().onReceive(app, Intent().putExtra(PackageInstaller.EXTRA_STATUS, PackageInstaller.STATUS_PENDING_USER_ACTION).putExtra(Intent.EXTRA_INTENT, Intent("megerosites")))
        val shown = shadowOf(app.getSystemService(NotificationManager::class.java)).allNotifications.size
        assertTrue(shown == 1 || shadowOf(app).nextStartedActivity?.action == "megerosites")
    }

    @Test @Config(qualifiers = "w412dp-h2800dp-xhdpi") fun `latszik a verzio es az uj kiadas`() {
        runBlocking { Demo.onboard(app) }
        val goto = androidx.compose.runtime.mutableStateOf<String?>(null)
        rule.setContent { CompositionLocalProvider(LocalMapStub provides true) { Root("settings", goto) } }
        fun wait(t: String) = rule.waitUntil(20000) { rule.onAllNodesWithText(t, substring = true).fetchSemanticsNodes().isNotEmpty() }
        wait("RunnerAPP ${BuildConfig.VERSION_NAME}"); rule.waitForIdle(); captureScreenRoboImage("$shots/settings.png")
        app.updater.state.value = UpdateState(Release("9.1.0", "a", "b", 1, "c"))
        rule.runOnUiThread { goto.value = "today" }; wait("Új verzió: 9.1.0"); wait("Frissítés erre: 9.1.0")
    }
}
