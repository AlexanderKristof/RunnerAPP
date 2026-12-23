package hu.runnerapp

import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import com.github.takahirom.roborazzi.captureScreenRoboImage
import hu.runnerapp.core.*
import hu.runnerapp.data.*
import hu.runnerapp.ui.Root
import hu.runnerapp.ui.huDate
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.DayOfWeek
import java.time.temporal.TemporalAdjusters
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import org.junit.Assert.*
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** Az 1.1.0 újdonságai: szünetek, kérdések, cipők, időjárás, ötletek, Excel-terv, törlés, párosítás, értesítések. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@OptIn(com.github.takahirom.roborazzi.ExperimentalRoborazziApi::class)
class LifeTest {
    @get:Rule val rule = createComposeRule()
    private val app get() = testApp
    private val repo get() = app.repo

    @Before fun demo() = runBlocking { Demo.onboard(app); Demo.runs(app) }

    private fun shot(name: String) { rule.waitForIdle(); captureScreenRoboImage("$shots/$name.png") }
    private fun wait(text: String) = rule.waitUntil(20000) { rule.onAllNodesWithText(text, substring = true).fetchSemanticsNodes().isNotEmpty() }
    private fun scrollTo(text: String) { rule.waitUntil(20000) { runCatching { rule.onNode(hasScrollToIndexAction()).performScrollToNode(hasText(text, substring = true)); true }.getOrDefault(false) }; rule.waitForIdle() }

    @Test fun `reszletes adat torlese utan az elemzes megmarad`() = runBlocking {
        val old = repo.dao.runs().first().minBy { it.start_time }; val before = repo.snapshot().metrics.getValue(old.id)
        val stamp = repo.dao.points(old.id)!!.updated_at
        assertEquals(0, repo.purgeDetails(0))
        assertEquals(1, repo.purgeDetails(24)) // a legrégebbi futás 25 napos
        assertTrue(repo.detailDeleted(old.id)); assertEquals(stamp, repo.dao.points(old.id)!!.updated_at)
        repo.processRun(old.id)
        val after = repo.snapshot().metrics.getValue(old.id)
        assertEquals(before.bestEfforts, after.bestEfforts); assertEquals(before.splits.size, after.splits.size)
        assertTrue(repo.runView(old.id) != null)
        // a PC-ről érkező, ott már törölt részlet nem írja felül a telefonét
        val keep = repo.dao.runs().first().maxBy { it.start_time }; val p = repo.dao.points(keep.id)!!
        repo.db.writeRows("run_points", listOf(toJson(mapOf("id" to p.id, "run_id" to p.run_id, "data" to "", "updated_at" to p.updated_at, "deleted" to 0)) as kotlinx.serialization.json.JsonObject))
        assertTrue(repo.dao.points(keep.id)!!.data.isNotEmpty())
        // PC mellett a még fel nem töltött adat nem törlődhet
        app.settings.update { it.copy(serverUrl = "http://100.1.1.1:5000") }
        assertEquals(0, repo.purgeDetails(1))
    }

    @Test fun `szunet es kerdes`() = runBlocking {
        val next = addDays(monday(), 7); repo.generateWeek(next)
        assertTrue(repo.dao.planDays(next, addDays(next, 6)).first().any { it.type != "REST" })
        repo.addBreak(next, addDays(next, 6), "OFF", "nyaralás")
        assertTrue(repo.dao.planDays(next, addDays(next, 6)).first().all { it.type == "REST" })
        repo.removeBreak(repo.dao.breaks().first().single())
        assertTrue(repo.dao.planDays(next, addDays(next, 6)).first().any { it.type != "REST" })
        repo.answer("away:x", "ill")
        assertEquals("RETURN", repo.dao.breaks().first().single().mode)
        assertEquals("ill", repo.setting("q:away:x"))
        // kihagyott edzés: magától semmi nem mozdul
        val plan = repo.dao.planDays(monday(), addDays(monday(), 6)).first().map { it.date to it.status }
        repo.dailyMaintenance()
        assertEquals(plan, repo.dao.planDays(monday(), addDays(monday(), 6)).first().map { it.date to it.status })
    }

    @Test fun `cipo es ruhatanacs`() = runBlocking {
        repo.save(Shoe(name = "Pegasus", start_km = 95.0)); val shoe = repo.dao.shoes().first().single()
        val runs = repo.dao.runs().first(); runs.take(3).forEach { r -> repo.editRunInfo(r.id) { it.copy(shoe_id = shoe.id, temp_c = 5.0, feels_c = 3.0, feel = -1) } }
        val v = repo.shoes().single(); assertEquals(3, v.stats.runs); assertTrue(v.stats.km > 100); assertTrue(v.stats.lines.isNotEmpty())
        val pts = Demo.track(3.0, 400.0, 140.0, 5)
        repo.saveRun(Run(id = "uj", start_time = ISO_UTC.format(Demo.at(0, 0, 1)), end_time = ISO_UTC.format(Demo.at(0, 0, 21)), run_type = "EASY", source = "APP_GPS"), pts)
        assertEquals(shoe.id, repo.dao.runInfo(uid("run_info", "uj")).first()!!.shoe_id)
        val cold = repo.outfit(Weather(5.0, 3.0)); assertTrue(cold.shift < 0)
        assertTrue(cold.lines.isNotEmpty() && cold.speech.isNotEmpty())
    }

    @Test fun `parositas es visszaallitott pc`() = runBlocking {
        val server = MockWebServer(); val seen = mutableListOf<String>(); var serial = 5
        server.dispatcher = object : Dispatcher() { override fun dispatch(r: RecordedRequest): MockResponse {
            if (r.getHeader("Authorization") != "Bearer titok") return MockResponse().setResponseCode(401)
            seen += r.body.readUtf8(); return MockResponse().setHeader("Content-Type", "application/json").setBody("""{"status":"ok","server_time":"2030-01-01T00:00:00.000Z","changes":{},"has_more":false,"db":$serial}""")
        } }
        server.start()
        val good = "http://127.0.0.1:${server.port}"
        val (urls, token) = readPairing("""{"runnerapp":1,"urls":["http://127.0.0.1:1","$good"],"token":"titok"}""")!!
        assertNull(readPairing("https://pelda.hu")); assertNull(readPairing("""{"urls":["$good"],"token":"x"}"""))
        assertTrue(app.sync.pair(urls, token) is SyncResult.Ok)
        assertEquals(good, app.settings.value.serverUrl); assertEquals(5L, app.settings.value.dbSerial)
        assertTrue(seen.any { "\"runs\"" in it }); seen.clear()
        app.sync.sync(); assertFalse(seen.any { "\"runs\"" in it }); seen.clear()
        serial = 6 // visszaállítás a PC-n: minden újra felmegy
        assertTrue(app.sync.sync() is SyncResult.Ok); assertTrue(seen.any { "\"runs\"" in it }); assertEquals(6L, app.settings.value.dbSerial)
        assertFalse(app.sync.pair(listOf("http://127.0.0.1:1"), "rossz") is SyncResult.Ok); assertEquals(good, app.settings.value.serverUrl)
        server.shutdown()
    }

    @Test fun `szinkron jelzes es masik cim`() {
        val server = MockWebServer(); var urls = ""
        server.dispatcher = object : Dispatcher() { override fun dispatch(r: RecordedRequest) = MockResponse().setHeader("Content-Type", "application/json").setBody("""{"status":"ok","server_time":"2030-01-01T00:00:00.000Z","changes":{},"db":5,"urls":[$urls]}""") }
        server.start(); val good = "http://127.0.0.1:${server.port}"; urls = "\"http://127.0.0.1:1\",\"$good\""
        rule.setContent { Root() }; wait("Összegzés"); rule.onAllNodesWithText("PC szinkron").assertCountEquals(0)
        assertTrue(runBlocking { app.sync.pair(listOf(good), "titok") } is SyncResult.Ok)
        rule.waitUntil(10000) { rule.onAllNodesWithContentDescription("PC szinkron: sikeres").fetchSemanticsNodes().isNotEmpty() }; shot("sync_ok")
        // a PC a friss címlistáját is elküldi: ha a mostani cím megszűnik, a másikon folytatja
        app.settings.update { it.copy(serverUrl = "http://127.0.0.1:1") }
        assertTrue(runBlocking { app.sync.sync() } is SyncResult.Ok); assertEquals(good, app.settings.value.serverUrl)
        rule.onNodeWithContentDescription("Profil és beállítások").performClick(); wait("Célok"); rule.onNodeWithText("Beállítások").performClick()
        wait("Sikeres szinkronizálás"); rule.onAllNodesWithText("QR-kód beolvasása").assertCountEquals(0); shot("sync_settings")
        server.shutdown(); setNetwork(app, true); assertEquals(SyncResult.Offline, runBlocking { app.sync.sync() })
        setNetwork(app, false)
        assertEquals(SyncResult.NoNetwork, runBlocking { app.sync.sync() })
        rule.runOnUiThread { }; wait("A PC most nem érhető el"); shot("sync_off")
    }

    @Test fun `emlekeztetok csendben az orara`() = runBlocking {
        val nm = app.getSystemService(android.app.NotificationManager::class.java); val day = LocalDate.now(); val d = day.dayOfWeek.value; val at = day.atTime(12, 0)
        app.settings.update { it.copy(alarmStrong = false) }
        Alarms.DEFAULT.forEach { Alarms.save(app.settings, it.copy(on = false), at) }
        Alarms.save(app.settings, Alarm("viz", "own", "Igyál egy pohár vizet", 15 * 60, listOf(d)), at)
        assertEquals(day.atTime(15, 0), Alarms.next(at, app.settings.value)); assertEquals(day.plusDays(7).atTime(15, 0), Alarms.next(day.atTime(15, 0), app.settings.value))
        assertTrue(Alarms.due(repo, app.settings.value, day.atTime(14, 59)).isEmpty()); assertTrue(Alarms.due(repo, app.settings.value, day.atTime(17, 0)).isEmpty())
        Alarms.run(app, day.atTime(15, 0)); Alarms.run(app, day.atTime(15, 1))
        val n = shadowOf(nm).allNotifications.single { it.extras.getString("android.text") == "Igyál egy pohár vizet" }
        val c = nm.getNotificationChannel(n.channelId)
        assertEquals(android.app.NotificationManager.IMPORTANCE_HIGH, c.importance); assertTrue(c.sound.toString().endsWith("/raw/csend")); assertEquals(listOf(0L, 1L), c.vibrationPattern.toList())
        // ma már elmúlt időpontot beállítva csak legközelebb szól
        Alarms.save(app.settings, Alarm("x", "own", "Nyújtás", 11 * 60 + 50), at); assertTrue(Alarms.due(repo, app.settings.value, at).isEmpty())
        // csak arra szól, ami még hiányzik: a súly megvan, az étkezés nincs
        repo.saveWeight(90.0, day.toString()); Alarms.save(app.settings, Alarms.DEFAULT[2].copy(on = true), day.atTime(6, 0)); Alarms.save(app.settings, Alarms.DEFAULT[1].copy(on = true), day.atTime(6, 0))
        assertTrue(Alarms.due(repo, app.settings.value, day.atTime(20, 1)).single().second.startsWith("Még nincs naplózva"))
        assertTrue(Alarms.due(repo, app.settings.value, day.atTime(7, 1)).isEmpty())
        Alarms.remove(app.settings, "viz"); assertTrue(Alarms.of(app.settings.value).none { it.id == "viz" })
    }

    @Test fun `ma futsz felugrik es valasz utan nem jon vissza`() {
        app.settings.update { it.copy(told = "") }
        rule.setContent { Root() }; wait("megmondom, mit érdemes felvenned"); shot("popup")
        rule.onAllNodesWithText("Ma nem").filterToOne(hasAnyAncestor(isDialog())).performClick(); wait("Ma nem futsz")
        rule.onAllNodesWithText("Később").assertCountEquals(0); assertEquals(today(), Reminders.told(app.settings.value)["pop"])
    }

    @Test fun `beallitasok retegezve`() {
        rule.setContent { Root("settings") }; wait("Értesítések"); shot("settings_shut")
        rule.onAllNodesWithText("Próba 10 másodperc múlva").assertCountEquals(0)
        rule.onNodeWithText("Értesítések").performClick(); wait("Saját emlékeztető"); shot("settings_alarms")
        rule.onNodeWithText("Saját emlékeztető", substring = true).performScrollTo().performClick(); wait("Új emlékeztető"); shot("alarm_edit")
        rule.onNode(hasSetTextAction() and hasText("Mire emlékeztesselek?")).performTextReplacement("Vitamin"); rule.onNodeWithText("Mentés").performScrollTo().performClick()
        wait("Vitamin"); assertTrue(Alarms.of(app.settings.value).any { it.text == "Vitamin" && it.at == 12 * 60 })
    }

    @Test fun `a kijeloles atcsuszik es a kartya kinyilik`() {
        rule.setContent { Root() }; wait("Összegzés"); rule.waitForIdle(); rule.mainClock.autoAdvance = false
        rule.onNodeWithText("Étrend").performClick(); rule.mainClock.advanceTimeBy(130); captureScreenRoboImage("$shots/slide1.png"); rule.mainClock.autoAdvance = true; wait("Reggeli"); shot("slide2")
        rule.onNode(hasText("Ma") and hasClickAction()).performClick(); wait("Összegzés")
        rule.onNodeWithContentDescription("Profil és beállítások").performClick(); wait("Célok"); rule.onNodeWithText("Beállítások").performClick(); wait("Megjelenés"); rule.waitForIdle()
        rule.mainClock.autoAdvance = false; rule.onNodeWithText("Értesítések").performClick(); rule.mainClock.advanceTimeBy(150); captureScreenRoboImage("$shots/slide3.png"); rule.mainClock.autoAdvance = true
        wait("Hogyan jelezzen?"); rule.onNodeWithText("Értesítések").performClick(); rule.waitUntil(5000) { rule.onAllNodesWithText("Hogyan jelezzen?").fetchSemanticsNodes().isEmpty() }
    }

    @Test fun `a proba egyszer fut es segit`() {
        Alarms.trial.value = 0; val t = System.currentTimeMillis()
        assertTrue(Alarms.test(app, t)); repeat(10) { assertFalse(Alarms.test(app, t + it * 1000)) }; assertTrue(Alarms.test(app, t + 90_000)); Alarms.trial.value = 0
        org.robolectric.Shadows.shadowOf(app).grantPermissions(android.Manifest.permission.POST_NOTIFICATIONS)
        app.getSystemService(android.media.AudioManager::class.java).ringerMode = android.media.AudioManager.RINGER_MODE_SILENT
        rule.setContent { Root("settings") }; wait("Megjelenés"); rule.onNodeWithText("Értesítések").performClick(); wait("Hogyan jelezzen?"); rule.waitForIdle()
        rule.onNodeWithText("Próba 10 másodperc múlva").performScrollTo(); rule.waitForIdle(); rule.mainClock.autoAdvance = false
        rule.onNodeWithText("Próba 10 másodperc múlva").performClick(); rule.mainClock.advanceTimeBy(700); captureScreenRoboImage("$shots/trial1.png")
        rule.onNodeWithText("Zárd le a telefont, és figyeld az órát.").assertIsDisplayed(); rule.onAllNodesWithText("Próba 10 másodperc múlva").assertCountEquals(0)
        assertTrue(rule.onNodeWithText("Zárd le a telefont, és figyeld az órát.").fetchSemanticsNode().boundsInRoot.bottom < 300)
        Alarms.trial.value = Alarms.ASK; rule.mainClock.autoAdvance = true; wait("Mi történt az órán?"); shot("trial2")
        rule.onNodeWithText("Megjelent, de nem rezgett").performClick(); wait("Új próba"); wait("némítva"); shot("trial3")
        rule.onNodeWithText("Próba telefonrezgéssel").performScrollTo().performClick(); rule.waitUntil(5000) { app.settings.value.alarmMode == "phone" && Alarms.trial.value > 0 }
        Alarms.trial.value = 0
    }

    @Test fun `a menu a gombja alatt nyilik`() {
        rule.setContent { Root() }; wait("Összegzés"); rule.onNodeWithContentDescription("Profil és beállítások").performClick(); wait("Szünetek és ünnepek"); shot("menu")
        val btn = rule.onNodeWithContentDescription("Profil és beállítások").fetchSemanticsNode().let { it.positionOnScreen.x + it.size.width }
        val item = rule.onNodeWithText("Célok").fetchSemanticsNode().let { it.positionOnScreen.x + it.size.width }
        assertTrue("gomb: $btn, menü: $item", kotlin.math.abs(btn - item) < 60)
    }

    @Test fun `excel terv`() = runBlocking {
        val t = today(); val d = addDays(t, 1)
        fun day(date: String, type: String, text: String, run: FileRun? = null, workout: String? = null, meals: List<EatMark> = emptyList(), steps: Int? = null) = FileDay(date, type, text, text, run, workout, null, meals, false, steps, null, null, "")
        val f = PlanFileData(listOf(day(t, "REST", "Pihenő", meals = listOf(EatMark("breakfast", "X9")), steps = 8000), day(d, "RUN", "5 km könnyű", FileRun("EASY", 5.0, listOf(380, 420))), day(addDays(t, 2), "WORKOUT", "A edzés", workout = "A"), day(addDays(t, 3), "REST", "Pihenő")),
            listOf(PlanMeal("X9", "breakfast", "Különleges zabkása", 510.0, 32.0)), listOf(PlanWorkout("A", listOf(PlanExercise("Fekvőtámasz", 3, 8, 12, false, ""), PlanExercise("Saját csodagyakorlat", 2, 30, 40, true, "")))), emptyList())
        repeat(2) { repo.importPlan(f) }
        val days = repo.dao.planDays(d, addDays(t, 3)).first().associateBy { it.date }
        assertEquals(listOf("RUN", "WORKOUT", "REST"), listOf(d, addDays(t, 2), addDays(t, 3)).map { days.getValue(it).type }); assertTrue(days.values.all { it.edited == 1 })
        assertEquals("5 km könnyű", parse<RunPlan>(days.getValue(d).run_plan)!!.note)
        val items = repo.dao.templateItems(days.getValue(addDays(t, 2)).template_id!!).first(); assertEquals(2, items.size)
        assertEquals("Saját csodagyakorlat", repo.dao.exercises().first().first { it.id == items.maxBy { x -> x.position }.exercise_id }.name)
        assertEquals(1, repo.dao.plannedMeals(t, t).first().size); assertEquals(8000, repo.dao.daily().first().first { it.date == t }.steps)
    }

    @Test @Config(qualifiers = "w411dp-h1900dp") fun `alvas oldal`() {
        val z = java.time.ZoneOffset.ofHours(1); val a = LocalDate.now().minusDays(1).atTime(23, 10).toInstant(z)
        fun st(from: Long, to: Long, k: Int) = androidx.health.connect.client.records.SleepSessionRecord.Stage(a.plusSeconds(from * 60), a.plusSeconds(to * 60), k)
        val rec = androidx.health.connect.client.records.SleepSessionRecord(a, z, a.plusSeconds(470 * 60), z, androidx.health.connect.client.records.metadata.Metadata.manualEntry(), null, null,
            listOf(st(0, 12, 1), st(12, 107, 4), st(107, 167, 5), st(167, 237, 4), st(237, 282, 6), st(282, 290, 1), st(290, 370, 4), st(370, 410, 5), st(410, 465, 6), st(465, 470, 1)))
        val d = hu.runnerapp.health.Health.sleepData(rec, java.time.ZoneId.of("Europe/Budapest"))
        assertEquals("23:10", d.start.takeLast(5)); assertEquals("07:00", d.end.takeLast(5)); assertEquals(470, d.minutes); assertEquals(listOf("awake", "light", "deep"), d.stages.take(3).map { it.s })
        runBlocking {
            for (i in 0..5) repo.editDaily(addDays(today(), -i)) { it.copy(sleep_min = 445 - i * 9, sleep = CoreJson.encodeToString(SleepData.serializer(), d)) }
            repo.editDaily(addDays(today(), -6)) { it.copy(sleep_min = 420) }
        }
        rule.setContent { Root("sleep") }; wait("Nagyon jó · 100 pont a 100-ból"); wait("Mély"); wait("átlagos pont"); wait("Health Connect nem érhető el"); rule.waitForIdle(); shot("alvas")
        repeat(6) { rule.onNodeWithContentDescription("Előző éjszaka").performClick() }; wait("Csak az alvás hossza ismert")
        rule.onNodeWithContentDescription("Előző éjszaka").performClick(); wait("Erről az éjszakáról nincs adat")
    }

    @Test fun `heti naptar es sablonok`() {
        val t = today(); lateinit var tpl: WorkoutTemplate
        fun day() = runBlocking { repo.dao.planDays(t, t).first().first() }
        runBlocking {
            tpl = repo.dao.templates().first().first { it.name == "Otthoni teljes test B" }
            repo.setPlanDay(PlanDay(t, "RUN", templateId = tpl.id, runPlan = RunPlan("EASY", 4.0, listOf(125, 145), listOf(390, 410), note = "Délelőtt. 25 perc séta ebéd után")))
        }
        rule.setContent { Root("plan") }; wait("6:30–6:50 /km"); wait("Könnyű futás + Otthoni teljes test B"); wait("•  25 perc séta ebéd után"); shot("heti_naptar")
        val other = if (LocalDate.now().dayOfWeek == DayOfWeek.MONDAY) addDays(t, 1) else addDays(t, -1)
        rule.onNodeWithContentDescription(huDate(other, true), substring = true).performClick()
        rule.waitUntil("a másik nap részletei", 10000) { rule.onAllNodesWithText("6:30–6:50 /km").fetchSemanticsNodes().isEmpty() }
        rule.onNodeWithContentDescription(huDate(t, true) + ", ma", substring = true).performClick(); wait("6:30–6:50 /km")
        rule.onNodeWithText("Módosítás").performClick(); wait("Edzés a futás mellé"); rule.waitForIdle(); shot("nap_szerkeszto")
        rule.onNodeWithText("6:30–6:50").performTextReplacement("gyors"); wait("A tempót így írd be")
        rule.onNodeWithText("gyors").performTextReplacement("6:40-7:00")
        rule.onNodeWithText("Mentés").performScrollTo().performClick()
        rule.waitUntil("mentve", 10000) { parse<RunPlan>(day().run_plan)!!.pace == listOf(400, 420) }
        assertEquals(tpl.id, day().template_id); assertTrue(parse<RunPlan>(day().run_plan)!!.note.startsWith("Délelőtt"))
        // a futás melletti edzés nem teszi késszé a futást, és más napot sem pipál ki
        val done = runBlocking { val id = repo.startWorkout(tpl.id); repo.finishWorkout(id); repo.dao.planDays(monday(), addDays(monday(), 6)).first().count { it.status == "done" && it.type == "WORKOUT" } }
        assertEquals(0, done); assertEquals("", day().status)
    }

    @Test @Config(qualifiers = "w411dp-h2600dp") fun `sablonok csoportositva`() {
        runBlocking { val x = repo.dao.templates().first().first { it.name == "Otthoni teljes test B" }; repo.setPlanDay(PlanDay(today(), "WORKOUT", templateId = x.id)) }
        rule.setContent { Root("train") }; wait("A heti tervedben"); wait("További sablonok"); assertTrue(rule.onAllNodesWithText("Lábnap – comb, far, vádli").fetchSemanticsNodes().isEmpty())
        rule.onNodeWithText("További sablonok", substring = true).performClick(); wait("Lábnap – comb, far, vádli"); rule.waitForIdle(); shot("sablonok")
    }

    @Test fun `ertesitesek egyszer szolnak`() = runBlocking {
        val sun = LocalDate.now().with(TemporalAdjusters.nextOrSame(DayOfWeek.SUNDAY)); val p = app.settings.value
        assertEquals(sun.atTime(18, 0), Reminders.next(sun.atTime(9, 0), p)); assertEquals(sun.plusDays(1).atTime(8, 0), Reminders.next(sun.atTime(19, 0), p))
        assertTrue(Reminders.due(repo, p, LocalDateTime.of(LocalDate.now(), LocalTime.of(5, 0))).isEmpty())
        val now = LocalDate.now().atTime(8, 5); assertTrue(Reminders.due(repo, p, now).any { it.kind == "run" })
        Reminders.run(app, now); val nm = shadowOf(app.getSystemService(android.app.NotificationManager::class.java)); assertTrue(nm.size() >= 1)
        assertTrue(Reminders.due(repo, app.settings.value, now).none { it.kind == "run" })
        assertTrue(Reminders.due(repo, p.copy(notifyRun = false, notifyAsk = false), now).isEmpty())
        assertTrue(Reminders.due(repo, p, sun.atTime(18, 5)).any { it.kind == "week" && it.route.startsWith("report/") })
    }

    @Test @Config(qualifiers = "w411dp-h2600dp") fun `kezdolap`() {
        val server = MockWebServer(); val t = System.currentTimeMillis() / 1000 / 3600 * 3600
        val xs = (-24..23).toList(); fun col(v: Any) = xs.joinToString(",", "[", "]") { "$v" }
        server.enqueue(MockResponse().setBody("""{"hourly":{"time":${xs.joinToString(",", "[", "]") { "${t + it * 3600}" }},"temperature_2m":${col(4.2)},"apparent_temperature":${col(1.0)},"precipitation_probability":${col(20)},"precipitation":${col(0.0)},"wind_speed_10m":${col(12.0)}}}"""))
        server.start(); WeatherApi.base = server.url("/").toString()
        runBlocking { Demo.workouts(app); val shoe = Shoe(name = "Pegasus", start_km = 95.0); repo.save(shoe); repo.editRunInfo(repo.dao.runs().first().first().id) { it.copy(shoe_id = shoe.id) } }
        shadowOf(app).grantPermissions(android.Manifest.permission.ACCESS_COARSE_LOCATION)
        rule.setContent { Root() }
        wait("Összegzés"); wait("Ma futsz?"); shot("home1")
        rule.onNodeWithText("Ez a hét").performClick(); rule.onNodeWithText("Utóbbi 30 nap").performClick(); rule.waitForIdle()
        scrollTo("Napi ötletek"); rule.onNodeWithText("Napi ötletek").performClick(); wait("Összesen"); shot("home2")
        scrollTo("Egyéni rekordjaid"); shot("home3")
        scrollTo("Igen, futok"); rule.onNodeWithText("Igen, futok").performClick()
        wait("Felolvasás újra"); shot("home_outfit")
        assertTrue(server.takeRequest().path!!.let { "latitude=47.5&longitude=19.1" in it || "latitude=47.5&longitude=19.0" in it })
        server.shutdown()
    }

    @Test @Config(qualifiers = "w411dp-h1500dp") fun `uj kepernyok`() {
        rule.setContent { Root("settings") }
        wait("Megjelenés"); shot("set1"); scrollTo("Részletes adatok"); shot("set2")
        rule.onNodeWithText("Megjelenés").performClick(); scrollTo("Lila"); rule.onNodeWithText("Lila").performClick(); rule.waitUntil(5000) { app.settings.value.scheme == "purple" }
    }

    @Test @Config(qualifiers = "w411dp-h1100dp") fun `szunetek es profil`() {
        rule.setContent { Root("profile") }
        wait("Személyes adatok"); shot("prof1"); rule.onAllNodesWithText("Lépések").assertCountEquals(0)
        rule.onNodeWithText("Eszközeim").performScrollTo().performClick(); rule.waitForIdle(); rule.waitUntil(5000) { "gear" !in app.settings.value.folded.split(',') }
        wait("Haskerék"); rule.waitForIdle() // a lista a kinyitás után, az adatbázisból töltődik be
        scrollTo("Szünetek és ünnepek"); shot("prof2"); rule.onNodeWithText("Szünetek és ünnepek").performScrollTo().performClick()
        wait("Közelgő ünnepek"); shot("breaks"); rule.onNode(hasText("Új időszak") and hasClickAction()).performClick(); wait("Fokozatos visszatérés"); shot("break_sheet")
        rule.onNode(hasText("Könnyebb edzések")).performClick(); rule.onNode(hasText("Mentés") and hasClickAction()).performScrollTo().performClick()
        rule.waitUntil(10000) { runBlocking { repo.dao.breaks().first().singleOrNull()?.mode == "LIGHT" } }
    }
}


