package hu.runnerapp

import hu.runnerapp.core.*
import hu.runnerapp.data.*
import hu.runnerapp.ui.loadForm
import hu.runnerapp.ui.saveTo
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import kotlin.math.*
import kotlin.random.Random
import kotlinx.coroutines.flow.first

/** Mesterséges, de valószerű adatok a képernyőtesztekhez. */
object Demo {
    fun at(daysAgo: Int, h: Int, m: Int = 0): Instant = LocalDate.now().minusDays(daysAgo.toLong()).atTime(LocalTime.of(h, m)).atZone(ZoneId.systemDefault()).toInstant()

    /** Körforma útvonal zajos tempóval és pulzussal. */
    fun track(km: Double, pace: Double, hr0: Double, seed: Int, lat0: Double = 47.5150, lon0: Double = 19.0500): List<Point> {
        val r = Random(seed)
        val out = mutableListOf<Point>()
        var d = 0.0; var t = 0.0; var q = 0.0
        val loop = 2600.0
        fun pos(x: Double): Triple<Double, Double, Double> {
            val f = x / loop * 2 * PI
            val rad = loop / (2 * PI) * (1 + 0.25 * sin(3 * f))
            return Triple(lat0 + rad * sin(f) / 111195, lon0 + rad * cos(f) * 1.4 / (111195 * cos(lat0 * PI / 180)), f)
        }
        while (d < km * 1000) {
            val (lat, lon, f) = pos(q)
            val part = d / (km * 1000)
            val v = 1000 / pace * (1.06 - 0.1 * part + 0.05 * sin(d / 400)) * if (part in 0.55..0.58) 0.45 else 1.0
            out += Point(rnd(t, 1), lat, lon, 110 + 14 * sin(f), if (t < 5) null else rnd(hr0 - 22 * exp(-t / 90) + 14 * part + 3 * sin(d / 300) + r.nextDouble(-1.5, 1.5)), rnd(158 + 8 * sin(d / 700) + r.nextDouble(-2.0, 2.0)), 0)
            val n = pos(q + v * 2)
            t += 2; d += v * 2; q += v * 2 * (v * 2 / RunAnalysis.haversine(lat, lon, n.first, n.second))
        }
        return out
    }

    suspend fun onboard(app: App) {
        app.repo.seed()
        loadForm(app).apply { rest = "58"; injuries += "térd" }.saveTo(app.repo)
        app.settings.update { it.copy(onboarded = true, told = "pop=${today()}") }
    }

    suspend fun runs(app: App, n: Int = 9) {
        for (i in 0 until n) {
            val ago = (n - 1 - i) * 3 + 1
            val type = listOf("EASY", "TEMPO", "LONG")[i % 3]
            val pts = track(listOf(5.2, 5.0, 8.3)[i % 3], (if (type == "TEMPO") 345.0 else 405.0) - i * 2, if (type == "TEMPO") 160.0 else 143.0, i, 47.5150 + if (type == "LONG") 0.01 else 0.0)
            val s = at(ago, 18, 5)
            app.repo.saveRun(Run(start_time = ISO_UTC.format(s), end_time = ISO_UTC.format(s.plusSeconds(pts.last().t.toLong())), run_type = type, source = "APP_GPS", hr_matched = 1), pts)
        }
    }

    suspend fun workouts(app: App, n: Int = 8) {
        val dao = app.repo.dao
        val ex = dao.exercises().first().associateBy { it.id }
        for (i in 0 until n) {
            val t = uid("template", if (i % 2 == 0) "A" else "B")
            val s = WorkoutSession(date = LocalDate.now().minusDays((n - 1 - i) * 3L).toString(), template_id = t, start_time = ISO_UTC.format(at((n - 1 - i) * 3, 7)))
            app.repo.save(s)
            for (it in dao.templateItems(t).first()) for (k in 1..it.sets) {
                val m = ex.getValue(it.exercise_id).measure_type
                val x = max(1, min(it.rep_max, it.rep_min + i / 2 - (k - 1) / 2))
                app.repo.save(WorkoutSet(session_id = s.id, exercise_id = it.exercise_id, set_no = k, reps = x.takeIf { m != "time" }, duration_s = x.takeIf { m == "time" }, weight_kg = (8.0 + i / 2).takeIf { m == "weight" }, rir = 2))
            }
            app.repo.finishWorkout(s.id)
        }
    }

    suspend fun daily(app: App) {
        val foods = app.repo.dao.foods().first()
        val f = { n: String -> foods.first { it.name.startsWith(n) } }
        for (i in 27 downTo 0) {
            val d = LocalDate.now().minusDays(i.toLong()).toString()
            app.repo.editDaily(d) { it.copy(weight_kg = rnd(88.2 + i * 0.07 + 0.5 * sin(i * 1.7), 1), steps = 8000 + (i * 733) % 4000, sleep_min = 400 + (i * 37) % 80, resting_hr = 57.0 + (i % 4), bloat_1_5 = 1 + i % 3) }
            if (i < 14) app.repo.save(FoodLog(date = d, slot = "breakfast", food_id = f("Tojás").id, grams = 165.0), FoodLog(date = d, slot = "lunch", food_id = f("Csirkemell").id, grams = 250.0 + i * 5), FoodLog(date = d, slot = "lunch", food_id = f("Fehér rizs, nyers").id, grams = 110.0),
                *(if (i > 0) arrayOf(FoodLog(date = d, slot = "dinner", food_id = f("Skyr").id, grams = 400.0), FoodLog(date = d, slot = "snack2", food_id = f("Mandula").id, grams = 60.0), FoodLog(date = d, slot = "dinner", food_id = f("Csirkemell").id, grams = 250.0), FoodLog(date = d, slot = "dinner", food_id = f("Zabpehely").id, grams = 100.0)) else emptyArray()))
        }
    }
}
