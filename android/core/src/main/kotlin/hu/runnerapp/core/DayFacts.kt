package hu.runnerapp.core

import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

/** Tények az edzés-, napi, étrend- és időszaki elemzéshez (a dayfacts.py tükre). A szabályok a shared/coach/rules.json-ban vannak. */
object DayFacts {
    private fun v(k: String) = Conf.v(k)
    private fun Obj.date() = s("date")!!
    private fun Obj.strs(k: String) = (this[k] as? List<*>).orEmpty().map { it as String }
    private fun r5(x: Double) = rint(x / 5) * 5

    // --- edzés ---
    fun workout(i: Obj, exercises: List<Obj>): Obj {
        val sets = exercises.sumOf { it.d("sets")!! }
        val vol = exercises.sumOf { it.d("volume_kg")!! }
        val past = i.list("past") // ugyanebből a sablonból
        val pv = past.mapNotNull { it.nz("volume_kg") }
        val base = if (pv.size >= v("baseline_min")) mean(pv)!! else null
        val band = base?.let { max(v("baseline_sd") * sd(pv), 0.1 * it) } ?: 0.0
        val better = exercises.filter { (it.d("pct") ?: 0.0) > v("better_pct") }
        val worse = exercises.filter { (it.d("pct") ?: 0.0) < -v("worse_pct") }
        val rir = exercises.flatMap { it.nums("rirs").orEmpty() }
        val recent = i.list("recent")
        val push = recent.filter { it.s("pattern") in Strength.PUSH }.sumOf { it.d("sets")!! }
        val pull = recent.filter { it.s("pattern") in Strength.PULL }.sumOf { it.d("sets")!! }
        fun muscle(m: String) = recent.filter { m in it.strs("primary") }.sumOf { it.d("sets")!! }
        val ham = muscle("hamstrings")
        val quad = muscle("quads")
        val planned = exercises.sumOf { it.d("planned")!! }
        return mapOf(
            "title" to (i.str("title") ?: "Edzés"), "sets" to sets, "volume" to vol, "duration_s" to i.d("duration_s"), "exercises" to exercises.size, "list" to exercises, "prs" to exercises.filter { it.b("pr") }, "stalls" to exercises.filter { it.b("stall") },
            "better" to better.map { it.s("name") }, "worse" to worse.map { it.s("name") }, "better_n" to better.map { "${it.s("name")}: +${rint(it.d("pct")!!)}%" }, "worse_n" to worse.map { "${it.s("name")}: ${rint(it.d("pct")!!)}%" }, "compared" to exercises.count { it["pct"] != null },
            "vol_base" to base?.let { mapOf("mean" to it, "sd" to sd(pv), "n" to pv.size) }, "vol_pct" to base.nz()?.let { (vol / it - 1) * 100 }, "vol_high" to (base != null && vol > base + band), "vol_low" to (base != null && vol < base - band), "sets_base" to mean(past.mapNotNull { it.nz("sets") }),
            "rir" to mean(rir), "no_rir" to rir.isEmpty(), "first" to (past.isEmpty() && exercises.all { it.d("n") == 0.0 }), "planned" to planned, "unfinished" to (planned > 0 && sets < 0.75 * planned), "unwell" to i.b("unwell"),
            "push" to push, "pull" to pull, "need_pull" to (push >= v("push_min_sets") && pull < v("pull_ratio") * push), "ham" to ham, "quad" to quad, "need_ham" to (quad >= v("quad_min_sets") && ham < v("ham_ratio") * quad),
            "protein" to r5((i.nz("weight_kg") ?: v("default_weight")) * v("meal_protein_kg")), "run_tomorrow" to i["run_tomorrow"], "legs" to exercises.any { e -> e.strs("primary").any { it in setOf("quads", "hamstrings", "glutes") } },
        )
    }

    // --- napi adatok ---
    fun daily(i: Obj): Obj {
        val today = i.s("today")!!
        fun ago(x: Obj) = daysBetween(x.date(), today)
        val runs = i.list("runs").filter { ago(it) >= 0 }
        val workouts = i.list("workouts")
        val ds = i.list("daily").filter { ago(it).let { a -> a >= 0 && a <= v("baseline_days") } }
        fun get(k: String, a: Int, b: Int) = ds.filter { ago(it) in a until b }.mapNotNull { it.nz(k) }
        val rhr = get("resting_hr", 2, 9999)
        val cur = get("resting_hr", 0, 2).lastOrNull()
        val base = mean(rhr)
        val lim = max(v("rhr_delta"), v("rhr_sd") * sd(rhr))
        val known = cur != null && base != null && rhr.size >= v("rhr_min_n")
        fun km(a: Int, b: Int) = runs.filter { ago(it) in a until b }.sumOf { it.d("distance_m")!! } / 1000
        val km7 = km(0, 7)
        val prev7 = km(7, 14)
        val ratio = RunFacts.acwr(i.list("loads"), today).ratio
        val active = (runs + workouts.filter { it.d("sets")!! >= v("workout_day_sets") }).map { it.date().take(10) }.toSet()
        var streak = 0
        var k = 0
        while (addDays(today, -k) in active || (k == 0 && addDays(today, -1) in active)) { if (addDays(today, -k) in active) streak++; k++ }
        val slp = get("sleep_min", 0, 7)
        val sbase = get("sleep_min", 7, 9999)
        val night = get("sleep_min", 0, 1).lastOrNull()
        val cads = runs.filter { it.nz("avg_cadence") != null && Conf.runType(it.s("type")!!).b("steady") }.map { it.d("avg_cadence")!! }.takeLast(3)
        val w7 = mean(get("weight_kg", 0, 7))
        val w14 = mean(get("weight_kg", 7, 14))
        val bl = mean(get("bloat_1_5", 0, 3))
        val food = i.list("food").filter { ago(it) in 1..3 && it.d("kcal")!! > 0 }
        val prot = mean(food.map { it.d("protein")!! })
        val pt = i.d("protein_target")
        val p = i.o("plan")
        val kind = if (p?.s("type") == "RUN") p.o("run_plan")?.str("kind") else null
        val unwell = ds.any { it.b("unwell") && ago(it) <= 1 }
        val rhrHigh = known && cur!! - base!! >= lim
        val over = ratio != null && ratio > v("acwr_high")
        val drop = night != null && sbase.size >= 5 && night <= mean(sbase)!! - v("sleep_drop_min")
        return mapOf(
            "unwell" to unwell, "rhr" to cur, "rhr_base" to base, "rhr_high" to rhrHigh, "rhr_low" to (known && base!! - cur!! >= lim), "km7" to km7, "prev7" to prev7, "km_pct" to if (prev7 > 0) (km7 / prev7 - 1) * 100 else null,
            "km_jump" to (prev7 >= v("km_jump_min") && km7 > (1 + v("km_jump_pct") / 100) * prev7), "ratio" to ratio, "over" to over, "streak" to streak, "last_days" to (runs + workouts).map(::ago).filter { it >= 0 }.minOrNull(),
            "sleep7" to if (slp.size >= 3) mean(slp) else null, "sleep_n" to slp.size, "sleep_base" to mean(sbase), "night" to night, "sleep_drop" to drop, "cads" to if (cads.size == 3) cads.map { rint(it) } else null, "cad_low" to (cads.size == 3 && cads.max() < v("cadence_low")),
            "z2_trend" to RunAnalysis.z2Trend(runs.map { DatedPace(it.date(), it.d("z2_pace")) }, today), "w7" to w7, "w14" to w14, "dw" to if (w7 != null && w14 != null) w7 - w14 else null, "loss" to (i.s("goal") == "fat_loss"), "bloat" to bl, "bloat_high" to (bl != null && bl >= v("bloat_high")),
            "steps" to mean(get("steps", 1, 8)), "food_n" to food.size, "protein" to prot, "protein_target" to pt, "protein_low" to (pt.nz() != null && food.size >= 2 && prot!! < v("protein_low_pct") / 100 * pt!!), "plan" to p?.s("type"), "kind" to kind, "plan_hard" to (kind != null && Conf.runType(kind).b("hard")),
            "no_weight" to (w7 == null), "no_sleep" to slp.isEmpty(), "no_rhr" to (cur == null && rhr.isEmpty()), "no_food" to food.isEmpty(), "empty" to (runs.isEmpty() && workouts.isEmpty()), "tired" to (unwell || rhrHigh || over || drop || streak >= v("streak_days")),
        )
    }

    // --- étrend ---
    fun foodDay(i: Obj): Obj {
        val t = i.o("totals") ?: emptyMap()
        val slots = i.list("slots")
        val done = slots.filter { it.b("n") }
        val todo = slots.filter { it.b("main") && !it.b("n") }
        val kcal = t.d("kcal") ?: 0.0
        val prot = t.d("protein") ?: 0.0
        val kt = i.d("kcal_target").nz()
        val pt = i.d("protein_target").nz()
        val tol = v("kcal_tol_pct") / 100
        val left = kt?.let { it - kcal }
        val pl = pt?.let { it - prot }
        val top = done.maxByOrNull { it.d("protein")!! }
        val full = done.isNotEmpty() && todo.isEmpty()
        return mapOf(
            "empty" to done.isEmpty(), "kcal" to kcal, "protein" to prot, "carbs" to t.d("carbs"), "fat" to t.d("fat"), "fiber" to t.d("fiber"), "salt" to t.d("salt"), "kcal_target" to kt, "protein_target" to pt, "left" to left, "protein_left" to pl, "over" to (kt != null && kcal > kt * (1 + tol)), "full" to full,
            "on_target" to (kt != null && full && abs(kcal - kt) <= kt * tol), "under" to (kt != null && full && kcal < kt * (1 - tol)), "protein_ok" to (pt != null && prot >= pt), "todo" to todo.map { it.s("name")!!.lowercase() }, "todo_n" to todo.size,
            "per_kcal" to if (todo.isNotEmpty() && left != null) max(0.0, left) / todo.size else null, "per_protein" to if (todo.isNotEmpty() && pl != null) max(0.0, pl) / todo.size else null, "protein_share" to if (kcal != 0.0) prot * 4 / kcal * 100 else null,
            "top_slot" to top?.s("name")?.lowercase(), "top_share" to if (top != null && prot != 0.0) top.d("protein")!! / prot * 100 else null, "meals" to done.size, "burn" to i.d("burn"), "loss" to (i.s("goal") == "fat_loss"),
        )
    }

    fun foodWeek(i: Obj): Obj {
        val ds = i.list("days")
        val k = ds.map { it.d("kcal")!! }
        val p = mean(ds.map { it.d("protein")!! })
        val kt = i.d("kcal_target").nz()
        val pt = i.d("protein_target").nz()
        val (we, wd) = ds.partition { day(it.date()).dayOfWeek.value >= 6 }.let { (a, b) -> mean(a.map { it.d("kcal")!! }) to mean(b.map { it.d("kcal")!! }) }
        fun w(a: Int, b: Int) = mean(i.list("weights").filter { daysBetween(it.date(), i.date()) in a until b }.mapNotNull { it.nz("weight_kg") })
        val w1 = w(0, 7)
        val w0 = w(7, 14)
        val tol = v("kcal_tol_pct")
        val pct = if (k.isNotEmpty() && kt != null) (mean(k)!! / kt - 1) * 100 else null
        return mapOf(
            "n" to ds.size, "enough" to (ds.size >= v("food_days_min")), "kcal" to mean(k), "sd" to if (k.size >= 3) sd(k) else null, "protein" to p, "fiber" to mean(ds.mapNotNull { it.d("fiber") }), "salt" to mean(ds.mapNotNull { it.d("salt") }), "kcal_target" to kt, "protein_target" to pt, "pct" to pct,
            "over" to (pct != null && pct > tol), "under" to (pct != null && pct < -tol), "protein_pct" to if (p != null && pt != null) p / pt * 100 else null, "weekend" to if (we != null && wd != null) we - wd else null, "dw" to if (w1 != null && w0 != null) w1 - w0 else null, "w1" to w1, "w0" to w0,
            "loss" to (i.s("goal") == "fat_loss"), "protein_missing" to if (p != null && pt != null) r5(max(0.0, pt - p)) else null,
        )
    }

    // --- heti és havi ---
    fun period(i: Obj): Obj {
        val end = i.date()
        val n = i.d("days")!!.toInt()
        fun within(x: Obj, a: Int = 0) = daysBetween(x.date(), end) in a until a + n
        val allRuns = i.list("runs")
        val runs = allRuns.filter { within(it) }
        val wo = i.list("workouts").filter { within(it) }
        val fd = i.list("food").filter { within(it) }
        val walks = i.list("walks").filter { within(it) }
        fun km(a: Int) = allRuns.filter { within(it, a) }.sumOf { it.d("distance_m")!! } / 1000
        val zs = MutableList(5) { 0.0 }
        for (r in runs) r.nums("zones_s")?.forEachIndexed { j, x -> zs[j] += x }
        fun avg(k: String, a: Int = 0) = mean(i.list("daily").filter { within(it, a) }.mapNotNull { it.nz(k) })
        val w1 = avg("weight_kg")
        val w0 = avg("weight_kg", n)
        val dw = if (w1 != null && w0 != null) (w1 - w0) / (n / 7.0) else null // kg/hét
        val g = i.o("goal")!!
        val a = RunFacts.acwr(i.list("loads"), end)
        val tz = zs.sum()
        val past = (1..4).map { km(n * it) }.dropLastWhile { it <= 0 }
        val kcal = mean(fd.map { it.d("kcal")!! })
        val prot = mean(fd.map { it.d("protein")!! })
        val target = (g.d("kcal_train")!! + g.d("kcal_rest")!!) / 2
        val pt = g.d("protein_g")!!
        val rhr = avg("resting_hr")
        val rhr0 = avg("resting_hr", n)
        val slp = avg("sleep_min")
        val vol = wo.sumOf { it.d("volume_kg")!! }
        val vol0 = i.list("workouts").filter { within(it, n) }.sumOf { it.d("volume_kg")!! }
        val planned = i.list("plan").filter { within(it) && it.s("type") != "REST" }
        val done = planned.count { it.b("done") }
        fun z2(q: Int) = mean(allRuns.filter { within(it, q) }.mapNotNull { it.nz("z2_pace") })
        val foodOk = prot != null && fd.size >= min(v("food_days_min"), n.toDouble())
        return mapOf(
            "week" to (n <= 14), "days" to n, "runs" to runs.size, "walks" to walks.size, "walks_n" to walks.size.takeIf { it > 0 }, "walk_km" to walks.sumOf { it.d("distance_m")!! } / 1000, "km" to km(0), "km_prev" to km(n), "km_base" to mean(past), "km_base_n" to past.size, "km_pct" to if (km(n) > 0) (km(0) / km(n) - 1) * 100 else null,
            "workouts" to wo.size, "sets" to wo.sumOf { it.d("sets")!! }, "volume" to vol, "volume_prev" to vol0, "volume_pct" to if (vol0 > 0) (vol / vol0 - 1) * 100 else null, "empty" to (runs.isEmpty() && wo.isEmpty()), "unwell" to i.list("daily").any { within(it) && it.b("unwell") }, "ratio" to a.ratio, "acute" to a.acute, "chronic" to a.chronic, "zones" to zs,
            "easy_pct" to if (tz > 0) (zs[0] + zs[1]) / tz * 100 else null, "hard_runs" to runs.count { Conf.runType(it.s("type")!!).b("hard") }, "longest" to (runs.maxOfOrNull { it.d("distance_m")!! } ?: 0.0).nz()?.let { it / 1000 }, "w1" to w1, "w0" to w0, "dw" to dw, "loss" to (g.s("primary_goal") == "fat_loss"),
            "too_fast" to (dw != null && dw < -v("loss_max_pct") / 100 * w0!!), "gain_goal" to (g.s("primary_goal") == "muscle"), "kcal" to kcal, "protein" to prot, "food_n" to fd.size, "food_ok" to foodOk, "target" to target, "protein_target" to pt, "protein_low" to (foodOk && prot!! < v("protein_low_pct") / 100 * pt),
            "protein_add" to prot?.let { r5(pt - it) }, "kcal_ok" to (foodOk && abs(kcal!! - target) <= v("kcal_tol_pct") / 100 * target), "kcal_over" to (foodOk && kcal!! > target), "rhr" to rhr, "rhr0" to rhr0, "d_rhr" to if (rhr != null && rhr0 != null) rhr - rhr0 else null, "sleep" to slp, "sleep_goal" to v("sleep_goal_min"),
            "bloat" to avg("bloat_1_5"), "steps" to avg("steps"), "planned" to planned.size, "done" to done, "done_pct" to if (planned.isNotEmpty()) done * 100.0 / planned.size else null, "z2" to z2(0), "z2_gain" to z2(0)?.let { x -> z2(n)?.let { it - x } }, "no_weight" to (w1 == null), "no_food" to fd.isEmpty(),
            "no_hr" to (runs.isNotEmpty() && tz == 0.0), "no_sleep" to (slp == null), "acwr" to a,
        )
    }
}
