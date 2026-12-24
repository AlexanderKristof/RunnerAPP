package hu.runnerapp

import android.database.sqlite.SQLiteDatabase
import hu.runnerapp.core.*
import hu.runnerapp.data.*
import java.io.File
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.*
import org.junit.After
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** Az új Coach adatrétege: beállítások, jelentések frissítése, tervmódosítás, adatbázis-frissítés. */
@RunWith(RobolectricTestRunner::class)
class CoachDataTest {
    private val app = testApp
    private val repo = app.repo
    @After fun reset() = Conf.apply(null)

    @Test fun `regi adatbazis adatvesztes nelkul frissul`() = runBlocking {
        // az 1-es változat szerkezete a kiadott sémából
        val spec = Json.parseToJsonElement(File("schemas/hu.runnerapp.data.AppDb/1.json").readText()).jsonObject.getValue("database").jsonObject
        val file = app.getDatabasePath("runnerapp.db").apply { parentFile!!.mkdirs(); delete() }
        SQLiteDatabase.openOrCreateDatabase(file, null).use { db ->
            for (e in spec.getValue("entities").jsonArray.map { it.jsonObject }) {
                val t = e.getValue("tableName").jsonPrimitive.content
                fun sql(x: JsonElement) = db.execSQL(x.jsonObject.getValue("createSql").jsonPrimitive.content.replace("\${TABLE_NAME}", t))
                sql(e); e["indices"]?.jsonArray?.forEach { sql(it) }
            }
            spec.getValue("setupQueries").jsonArray.forEach { db.execSQL(it.jsonPrimitive.content) }
            db.execSQL("INSERT INTO daily (id, date, weight_kg, unwell, note, updated_at, deleted, dirty) VALUES ('x', '2026-01-02', 90.5, 0, '', '2026-01-02T00:00:00.000000Z', 0, 1)")
            db.version = 1
        }
        val db = AppDb.open(app)
        try {
            assertEquals(90.5, db.dao().daily().first().single().weight_kg!!, 0.0)
            assertEquals(emptyList<SettingRow>(), db.dao().overrides().first())
        } finally { db.close(); app.deleteDatabase("runnerapp.db") }
    }

    @Test fun `kuszob es lista felulirasa es visszaallitasa`() = runBlocking {
        val base = Conf.v("acwr_high")
        repo.setConfig("v", "acwr_high", 1.4)
        repo.setConfig("l", "meal_slots", Conf.items("meal_slots") + mapOf("code" to "own1", "name" to "Edzés utáni", "main" to 0.0))
        assertEquals(1.4, Conf.v("acwr_high"), 0.0)
        assertEquals("Edzés utáni", Conf.items("meal_slots").last().s("name"))
        // ugyanaz az azonosító, mint a PC-n, így a két eszköz sora összetalálkozik
        assertEquals(setOf(uid("setting", "v:acwr_high"), uid("setting", "l:meal_slots")), repo.dao.overrides().first().map { it.id }.toSet())
        // szinkronnal érkező módosítás
        repo.save(SettingRow(uid("setting", "v:acwr_high"), "v:acwr_high", "1.6")); repo.snapshot()
        assertEquals(1.6, Conf.v("acwr_high"), 0.0)
        repo.save(SettingRow(uid("setting", "v:acwr_low"), "v:acwr_low", "hibás {")); repo.snapshot() // hibás sor nem ront el semmit
        repo.resetConfig()
        assertEquals(base, Conf.v("acwr_high"), 0.0)
        assertEquals(6, Conf.items("meal_slots").size)
    }

    @Test fun `regi jelentes ujraszamolodik es a beallitas azonnal hat`() = runBlocking {
        Demo.onboard(app); Demo.runs(app, 4)
        val id = repo.dao.runs().first().first().id
        val key = uid("report", "RUN:$id")
        val rep = repo.dao.report(key).first()!!
        repo.save(rep.copy(findings = """{"findings":[{"rule":"R1","severity":"good","text":"régi","why":""}],"next":{"type":"EASY","distanceKm":5.0,"pace":[400,430],"hr":[120,140],"text":"régi","why":"régi"}}"""))
        repo.upgradeReports()
        val now = parse<RunReport>(repo.dao.report(key).first()!!.findings)!!
        assertEquals(Coach.VERSION, now.v); assertTrue(now.title.isNotEmpty() && now.numbers.isNotEmpty())
        repo.setConfig("v", "show_top", 3.0)
        val few = repo.runView(id)!!.report
        assertTrue(few.findings.count { it.main } < now.findings.count { it.main })
        assertEquals(now.findings.size, few.findings.size)
        // változatlan adatoknál nem ír újra (nem termel szinkronizálnivalót)
        val stamp = repo.dao.report(key).first()!!.updated_at
        repo.runView(id); assertEquals(stamp, repo.dao.report(key).first()!!.updated_at)
    }

    @Test fun `javasolt tervmodositas egy gombbal`() = runBlocking {
        Demo.onboard(app); Demo.runs(app, 6)
        // a ma este túl keményre sikerült könnyű futás után holnapra intervall van tervben
        val s = Demo.at(0, 0, 5); val pts = Demo.track(9.0, 330.0, 178.0, 7)
        val tomorrow = addDays(today(), 1)
        repo.setPlanDay(PlanDay(today(), "RUN", runPlan = Planner.buildRun("EASY", 5.0, Profile.paceZones(repo.snapshot().est5k()), repo.snapshot().bounds)))
        repo.setPlanDay(PlanDay(tomorrow, "RUN", runPlan = Planner.buildRun("INTERVAL", 6.0, Profile.paceZones(repo.snapshot().est5k()), repo.snapshot().bounds)))
        val id = repo.saveRun(Run(start_time = ISO_UTC.format(s), end_time = ISO_UTC.format(s.plusSeconds(pts.last().t.toLong())), run_type = "EASY", source = "APP_GPS", hr_matched = 1), pts)
        val ch = repo.runView(id)!!.report.change
        assertNotNull(ch); assertEquals(tomorrow, ch!!.date); assertEquals("INTERVAL", ch.fromType)
        assertEquals(tomorrow, repo.applyChange(id))
        val day = repo.dao.planDays(tomorrow, tomorrow).first().single()
        assertEquals(1, day.edited)
        assertEquals(ch.toType, if (day.type == "REST") "REST" else parse<RunPlan>(day.run_plan)!!.kind)
        assertNull(repo.runView(id)!!.report.change)
    }

    @Test fun `bemelegito seta a futas jelenteseben`() = runBlocking {
        Demo.onboard(app)
        val s = Demo.at(1, 18)
        val run = repo.saveRun(Run(start_time = ISO_UTC.format(s), end_time = ISO_UTC.format(s.plusSeconds(1950)), distance_m = 5000.0, duration_s = 1950.0, moving_time_s = 1950.0, run_type = "EASY", source = "MANUAL"), emptyList())
        assertFalse(repo.runView(run)!!.report.findings.any { "séta" in it.text.lowercase() && it.section == "good" })
        repo.saveRun(Run(start_time = ISO_UTC.format(s.minusSeconds(900)), end_time = ISO_UTC.format(s.minusSeconds(120)), distance_m = 1000.0, duration_s = 780.0, moving_time_s = 780.0, run_type = "WALK", source = "MANUAL"), emptyList())
        assertEquals(listOf("before"), repo.snapshot().let { x -> x.walksNear(x.runs.single()) }.map { it.role })
        // a séta mentése a mellette lévő futás jelentését is frissíti
        assertTrue(parse<RunReport>(repo.dao.report(uid("report", "RUN:$run")).first()!!.findings)!!.let { r -> (r.findings.map { it.text } + r.numbers.map { it.text }).any { "séta" in it.lowercase() || "sétál" in it.lowercase() } })
    }

    @Test fun `ures adatbazisbol sincs hiba`() = runBlocking {
        assertTrue(repo.foodReport(today()).all { it.text.isNotEmpty() }); repo.foodWeek(today()); repo.advice(); repo.upgradeReports()
        assertNull(repo.runView("nincs")); assertNull(repo.workoutReport("nincs")); assertNull(repo.applyChange("nincs"))
    }

    @Test fun `a toredekes pulzusbol nem lesz atlag`() = runBlocking {
        Demo.onboard(testApp); val repo = testApp.repo; val a = java.time.Instant.now().minusSeconds(7200)
        fun pts(from: Int) = (0..1680 step 5).map { Point(it.toDouble(), 47.5 + it * 2.7e-5, 19.05, hr = if (it >= from) 150.0 else null) }
        // egy korábbi változat már eltárolta a töredék átlagát
        val id = repo.saveRun(Run(start_time = ISO_UTC.format(a), end_time = ISO_UTC.format(a.plusSeconds(1680)), run_type = "EASY", source = "APP_GPS", hr_matched = 0, avg_hr = 134.0, max_hr = 150.0), pts(1320))
        repo.dao.run(id).first()!!.let { assertNull(it.avg_hr); assertNull(it.max_hr) }
        repo.save(RunPoint(uid("points", id), id, RunAnalysis.pack(pts(0)))); repo.processRun(id)
        repo.dao.run(id).first()!!.let { assertEquals(150.0, it.avg_hr!!, 0.1); assertEquals(150.0, it.max_hr!!, 0.1) }
    }
}
