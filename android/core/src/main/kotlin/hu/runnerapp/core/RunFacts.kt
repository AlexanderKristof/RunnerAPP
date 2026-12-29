package hu.runnerapp.core

import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

/**
 * A futáselemző függvényei (a runfacts.py tükre). Mindegyik önálló: (bemenet, eddigi tények) -> tények, a REGISTRY sorrendjében futnak.
 * Hiányzó adatnál null vagy üres tény jön vissza, a rá épülő szabályok ilyenkor egyszerűen nem szólalnak meg.
 */
object RunFacts {
    private fun v(k: String) = Conf.v(k)
    private fun hard(type: String) = Conf.runType(type).b("hard")
    private fun Obj.f(k: String) = getValue(k) as Map<String, Any?>
    private fun Obj.type() = s("type")!!
    private fun Obj.date() = s("date")!!
    private fun Obj.dist() = d("distance_m")!!
    private fun Obj.dur() = d("duration_s")!!
    private fun List<Double>.idxMin() = indices.minWith(compareBy({ this[it] }, { it }))
    private fun List<Double>.idxMax() = indices.maxWith(compareBy({ this[it] }, { it }))
    private fun bounds(i: Obj) = i.nums("bounds")!!.map { it.toInt() }
    private fun zoneSpan(c: Obj) = c.d("zone_lo")!!.coerceIn(1.0, 5.0).toInt() to c.d("zone_hi")!!.coerceIn(1.0, 5.0).toInt()

    @Suppress("UNCHECKED_CAST")
    private fun zonesIn(i: Obj): Map<String, List<Int>>? = i.o("zones")?.mapValues { (_, x) -> (x as List<Number>).map { it.toInt() } }

    /** Akut (7 nap) / krónikus (28 nap heti átlaga) terhelés. */
    fun acwr(loads: List<Obj>, today: String): Acwr = Coach.acwr(loads.map { LoadDay(it.date(), it.d("load")!!) }, today)

    /** (idők zónánként, becsült-e): másodperces pulzus híján a részidők, végül az átlagpulzus alapján becsül. */
    fun zonesOf(m: Obj, b: List<Int>): Pair<List<Double>?, Boolean> {
        val z = m.nums("zones_s")
        if (z != null && z.sum() > 0) return z to false
        val parts = m.list("splits").filter { it.nz("avg_hr") != null }.map { it.d("avg_hr")!! to it.dur() }.ifEmpty { m.nz("avg_hr")?.let { listOf(it to m.dur()) } ?: return null to false }
        val out = MutableList(5) { 0.0 }
        for ((hr, t) in parts) out[b.subList(1, 5).count { hr >= it }] += t
        return out to true
    }

    /** Km-tempó állás nélkül, a szintkülönbség hatását levonva. */
    private fun flatPace(s: Obj): Double {
        val t = max(1.0, s.dur() - (s.d("stand_s") ?: 0.0))
        val adj = ((s.d("gain_m") ?: 0.0) * v("climb_s") - (s.d("loss_m") ?: 0.0) * v("descent_s")) / 10
        return t / s.dist() * 1000 - adj / s.dist() * 1000
    }

    private fun fullSplits(m: Obj) = m.list("splits").filter { it.dist() >= 999 }

    /** Az utolsó és az első kilométerek átlagtempójának különbsége (pozitív = lassult). */
    private fun fadeOf(m: Obj): Double? {
        val sp = fullSplits(m).map(::flatPace)
        val k = min(Conf.n("fast_start_kms"), sp.size / 2)
        return if (k > 0) mean(sp.takeLast(k))!! - mean(sp.take(k))!! else null
    }

    private class Base(val mean: Double, val sd: Double, val n: Int, val same: Boolean)

    /** Személyes alapszint: átlag és szórás az utolsó hetek azonos típusú, ha kevés van, hasonló keménységű futásaiból. */
    private fun baseOf(rows: List<Obj>, type: String, any: Boolean = false, key: (Obj) -> Double?): Base? {
        fun pick(same: Boolean, ok: (String) -> Boolean): Base? {
            val xs = rows.filter { ok(it.type()) }.mapNotNull { key(it.f("metrics")) }
            return if (xs.size >= v("baseline_min")) Base(mean(xs)!!, sd(xs), xs.size, same) else null
        }
        return pick(true) { it == type } ?: pick(false) { hard(it) == hard(type) }
            ?: if (any && !Conf.isWalk(type)) pick(false) { !Conf.isWalk(it) } else null // ami a keménységtől alig függ, az minden futással összevethető
    }

    /** Egy kilométer helye a futásban – erre ugrik a grafikon és a térkép. */
    private fun kmAt(m: Obj, km: Double?): Obj? {
        var t = 0.0
        for (s in m.list("splits")) {
            if (s.d("km") == km) return mapOf("km" to km, "from_s" to rnd(t, 1), "to_s" to rnd(t + s.dur(), 1))
            t += s.dur()
        }
        return null
    }

    private fun at(from: Double?, to: Double?): Obj = mapOf("km" to null, "from_s" to from, "to_s" to to)
    private fun span(a: Obj?, b: Obj?): Obj? = if (a != null && b != null) at(a.d("from_s"), b.d("to_s")) else null
    private fun moving(m: Obj) = m.nz("moving_time_s") ?: m.dur()
    private fun paceOf(m: Obj) = moving(m) / max(1.0, m.dist()) * 1000

    /** Várható tempó egy pulzuson: az utóbbi futások közül abból számol, amelyiknek a pulzusa a legközelebb volt hozzá (vagy a ref pulzushoz). */
    private fun paceFor(i: Obj, f: Obj, hr: Double, ref: Double? = null): Double? {
        val rows = (listOf(Triple(f.f("m").d("pace")!!, f.f("m").d("hr"), f.f("type").s("actual")!!)) + f.list("hist").takeLast(6).reversed().map { r -> r.f("metrics").let { Triple(paceOf(it), it.d("avg_hr"), r.type()) } })
            .filter { it.second.nz() != null && it.third != "INTERVAL" && !Conf.isWalk(it.third) }
        val (p, h, _) = rows.minByOrNull { abs(it.second!! - (ref.nz() ?: hr)) } ?: return null
        return RunAnalysis.paceAtHr(p, h!!, hr, i.d("resting_hr"))
    }

    /** Könnyű tempósáv: a pulzuszóna felső fele adja, pulzus nélkül a tempózónák. */
    private fun easyPace(i: Obj, f: Obj, lo: Int, hi: Int): List<Int>? {
        val mid = (lo + hi) / 2.0
        val a = paceFor(i, f, hi.toDouble(), mid).nz() ?: return null
        return listOf(rint(a), rint(paceFor(i, f, mid)!!))
    }

    // --- a futás alapszámai ---
    private fun basics(i: Obj, f: Obj): Obj {
        val m = i.f("metrics")
        val dist = max(1.0, m.dist())
        val dur = max(1.0, m.dur())
        val moving = m.nz("moving_time_s") ?: dur
        val hr = m.nz("avg_hr")
        val walk = m.d("walk_s") ?: 0.0
        return mapOf(
            "distance_m" to dist, "km" to dist / 1000, "duration_s" to dur, "moving_s" to moving, "pace" to moving / dist * 1000, "raw_pace" to dur / dist * 1000, "kmh" to dist / moving * 3.6, "hr" to m.d("avg_hr"), "max_hr" to m.d("max_hr"),
            "cadence" to m.d("avg_cadence"), "stride" to (m.nz("stride_m") ?: m.nz("avg_cadence")?.let { dist / (it * moving / 60) }), "gain" to m.d("elevation_gain_m"), "kcal" to m.d("kcal"), "eff" to hr?.let { dist / moving * 60 / it },
            "decoupling" to m.d("decoupling"), "z2_pace" to m.d("z2_pace"), "walk_share" to walk / dur * 100, "walk_s" to walk, "top" to m.d("top_kmh"), "odd" to m.b("odd"), "has_route" to (i["has_route"] != false), "splits" to fullSplits(m).size, "hist" to f.list("hist").size,
        )
    }

    private fun recent(i: Obj) = i.list("history").filter { daysBetween(it.date(), i.date()).let { d -> d >= 0 && d <= v("baseline_days") } }

    // --- 1. futástípus felismerése (a terv-összevetés ezt használja, ezért fut előbb) ---
    @Suppress("UNCHECKED_CAST")
    private fun runType(i: Obj, f: Obj): Obj {
        val m = i.f("metrics")
        val b = bounds(i)
        val z = f["zones_raw"] as List<Double>?
        val saved = i.type()
        val savedHard = hard(saved)
        val walk = f.f("m").d("walk_share")!!
        val reps = m.list("intervals")
        val fastHr = mean(reps.mapNotNull { it.nz("avg_hr") }).nz()
        val walkRun = reps.isNotEmpty() && walk >= v("walk_share") && !(fastHr != null && fastHr >= b[3])
        val hard = z?.let { it.drop(2).sum() / it.sum() * 100 }
        val kms = recent(i).filter { !hard(it.type()) }.map { it.f("metrics").dist() }
        val long = kms.size >= v("baseline_min") && m.dist() >= v("long_factor") * mean(kms)!!
        val zones = zonesIn(i)
        val (basis, t) = when {
            !Conf.isRun(saved) || m.b("odd") -> "saved" to saved
            walk > 80 -> "pace" to "WALK"
            reps.isNotEmpty() && !walkRun && (hard == null || hard >= 20) -> "intervals" to "INTERVAL"
            hard != null -> "zones" to when {
                hard >= v(if (savedHard) "tempo_keep_share" else "tempo_share") -> if (saved == "RACE" || savedHard) saved else "TEMPO"
                long || saved == "LONG" -> "LONG"
                z[0] / z.sum() * 100 >= v("recovery_share") && saved == "RECOVERY" -> "RECOVERY"
                else -> if (savedHard) "EASY" else saved
            }
            zones != null -> "pace" to if (f.f("m").d("pace")!! < (zones.getValue("tempo")[1] + zones.getValue("easy")[0]) / 2.0) (if (savedHard) saved else "TEMPO") else if (!savedHard) saved else if (long) "LONG" else "EASY"
            else -> "saved" to saved
        }
        val own = if (Conf.sport(saved) == "treadmill") t else saved // a futópad hely, nem edzéstípus: amilyennek a mérés mutatja, olyan volt
        return mapOf("actual" to t, "saved" to own, "basis" to basis, "hard" to hard(t), "hard_share" to hard, "walk_run" to walkRun, "long" to long, "differs" to (t != own && hard(t) != savedHard))
    }

    // --- 2. terv kontra valóság ---
    private fun planCheck(i: Obj, f: Obj): Obj {
        val p = i.o("plan")
        val kind = p?.str("kind") ?: f.f("type").s("saved")!!
        val t = f.f("type")
        val m = f.f("m")
        val hard = hard(kind)
        val pc = p?.nums("pace").takeIf { kind != "INTERVAL" }
        val hr = p?.nums("hr").takeIf { kind != "INTERVAL" }
        val km = p?.nz("distance_km")
        val pace = m.d("pace")!!
        val mHr = m.nz("hr")
        val fast = pc?.let { max(0.0, it[0] - pace) }
        val over = if (hr != null && mHr != null) max(0.0, mHr - hr[1]) else null
        val pct = km?.let { m.d("km")!! / it * 100 }
        val aborted = pct != null && pct < v("abort_share")
        val short = pct != null && !aborted && pct < 100 - v("plan_km_tol")
        val far = pct != null && pct > 100 + v("plan_km_tol")
        val hot = over != null && over > v("plan_hr_tol")
        val tooFast = fast != null && fast > v("plan_pace_tol")
        val harder = !hard && (t.b("hard") || (hot && tooFast))
        val easier = hard && !t.b("hard") && t.s("basis") != "saved"
        return mapOf(
            "has" to (p != null), "type" to kind, "source" to if (p != null) "plan" else "saved", "hard" to hard, "pace_lo" to pc?.get(0), "pace_hi" to pc?.get(1), "hr_lo" to hr?.get(0), "hr_hi" to hr?.get(1), "km" to km,
            "pace_fast" to fast, "pace_slow" to pc?.let { max(0.0, pace - it[1]) }, "hr_over" to over, "km_pct" to pct, "aborted" to aborted, "short" to short, "far" to far, "harder" to harder, "easier" to easier,
            "type_changed" to (hard(t.s("actual")!!) != hard), "ok" to (p != null && !(harder || easier || hot || aborted || short || far)), "fast_ok" to (tooFast && !hot && !harder && m.d("hr") != null), "hot" to (hot && !harder),
        )
    }

    // --- 3. zónák ---
    @Suppress("UNCHECKED_CAST")
    private fun zones(i: Obj, f: Obj): Obj {
        val z = f["zones_raw"] as List<Double>? ?: return mapOf("has" to false)
        val planType = f.f("plan").type()
        val b = bounds(i)
        val tot = z.sum()
        val (lo, hi) = zoneSpan(Conf.runType(planType))
        val pct = z.map { it / tot * 100 }
        val top = pct.indices.maxWith(compareBy({ pct[it] }, { -it }))
        val mid = if (lo == hi) (b[lo - 1] + b[hi]) / 2.0 else (b[hi - 1] + b[hi]) / 2.0
        val p = if (f.f("m").nz("hr") != null) paceFor(i, f, mid) else null
        val walking = 3600 / v("walk_kmh")
        return mapOf(
            "has" to true, "est" to f["zones_est"], "times" to z, "pct" to pct, "name" to if (lo == hi) "Z$lo" else "Z$lo–Z$hi", "lo" to lo, "hi" to hi, "from" to b[lo - 1], "to" to b[hi], "in" to pct.subList(lo - 1, hi).sum(), "above" to pct.drop(hi).sum(), "below" to pct.take(lo - 1).sum(),
            "main" to top + 1, "main_pct" to pct[top], "easy_pct" to pct[0] + pct[1], "coverage" to min(100.0, tot / f.f("m").dur() * 100), "target_hr" to mid, "target_pace" to p?.takeIf { it <= walking }, "z2_pace" to p, "walk_breaks" to (p != null && p > walking - 30),
            "applies" to (f.f("type").s("actual") != "INTERVAL" && planType != "INTERVAL" && !f.f("type").b("walk_run")),
        )
    }

    private fun steady(f: Obj) = Conf.runType(f.f("plan").type()).b("steady") && f.f("type").s("actual") != "INTERVAL" && !f.f("type").b("walk_run")

    // --- 4. tempóbeosztás ---
    private fun pacing(i: Obj, f: Obj): Obj {
        val m = i.f("metrics")
        val sp = fullSplits(m)
        if (sp.size < 3 || !steady(f)) return mapOf("has" to false)
        val pc = sp.map(::flatPace)
        val k = min(Conf.n("fast_start_kms"), sp.size - 1)
        val fast = pc.idxMin()
        val slow = pc.idxMax()
        val fade = fadeOf(m)!!
        val b = baseOf(f.list("hist"), f.f("plan").type(), key = ::fadeOf)
        val limit = if (b != null) min(60.0, max(v("fast_start_min_s"), b.mean + v("baseline_sd") * b.sd)) else v("fast_start_s")
        val hrs = sp.map { it.d("avg_hr") }
        // magas pulzus: a terv felső határa vagy (terv nélkül) a futás saját átlaga fölött; pulzus nélkül a tempó dönt
        val ceil = listOfNotNull(f.f("plan").nz("hr_hi"), f.f("m").nz("hr")).minOrNull()
        val j = (0 until k).filter { x -> pc.last() - pc[x] > limit && (hrs[x] == null || ceil == null || hrs[x]!! > ceil) }.minWithOrNull(compareBy({ pc[it] }, { it }))
        val even = v("even_s")
        val goal = mean(pc)!!
        val start = if (f.f("plan").b("harder")) max(goal, f.f("plan").d("pace_lo") ?: 0.0) else goal
        fun km(x: Int) = sp[x].d("km")
        return mapOf(
            "has" to true, "kind" to if (j != null && fade > even) "fast_start" else if (fade < -even) "negative" else if (fade <= even) "even" else "positive", "fade" to fade, "limit" to limit, "own" to (b != null), "own_n" to b?.n, "own_mean" to b?.mean,
            "first" to mean(pc.take(k)), "last" to mean(pc.takeLast(k)), "kms" to k, "fast_km" to km(fast), "fast_pace" to pc[fast], "slow_km" to km(slow), "slow_pace" to pc[slow], "spread" to pc[slow] - pc[fast], "last_pace" to pc.last(), "hr_first" to hrs.first(), "hr_last" to hrs.last(),
            "start_km" to j?.let(::km), "start_pace" to j?.let { pc[it] }, "start_hr" to j?.let { hrs[it] }, "start_diff" to j?.let { pc.last() - pc[it] }, "start_goal" to rint(start / 5) * 5,
            "at_start" to j?.let { kmAt(m, km(it)) }, "at_fast" to kmAt(m, km(fast)), "at_slow" to kmAt(m, km(slow)), "at_end" to span(kmAt(m, km(sp.size - k)), kmAt(m, km(sp.size - 1))),
        )
    }

    // --- 5. fáradás ---
    private fun fatigue(i: Obj, f: Obj): Obj {
        val m = i.f("metrics")
        val sp = fullSplits(m).filter { it.nz("avg_hr") != null }
        val steady = steady(f)
        val out = mapOf<String, Any?>("has" to false, "flag" to false, "drift" to if (steady) m.d("decoupling") else null)
        if (!steady || sp.size < 3 || Conf.isWalk(i.type())) return out
        val rest = i.nz("resting_hr") ?: v("default_rest_hr")
        val pc = sp.map(::flatPace)
        val hr = sp.map { it.d("avg_hr")!! }
        val a = pc.dropLast(1).idxMin()
        // a végén a tempóhoz „járó” pulzus: a sebesség a pulzustartalékkal arányos
        val due = rest + (hr[a] - rest) * pc[a] / pc.last()
        val slow = pc.last() - pc[a]
        val over = hr.last() - due
        return out + mapOf(
            "has" to true, "from_km" to sp[a].d("km"), "to_km" to sp.last().d("km"), "from_pace" to pc[a], "to_pace" to pc.last(), "from_hr" to hr[a], "to_hr" to hr.last(), "slow" to slow, "due_hr" to due, "over" to over,
            "eff" to pc.zip(hr) { p, h -> 1000 / p * 60 / h }, "at" to span(kmAt(m, sp[a].d("km")), kmAt(m, sp.last().d("km"))), "flag" to (slow >= v("fatigue_slow_s") && over >= v("fatigue_hr")),
        )
    }

    // --- 6. összevetés a korábbi futásokkal ---
    private val CMP = linkedMapOf<String, Pair<(Obj) -> Double?, String?>>(
        "pace" to (::paceOf to "cmp_pace_s"), "hr" to ({ m: Obj -> m.d("avg_hr") } to "cmp_hr"), "cadence" to ({ m: Obj -> m.d("avg_cadence") } to "cmp_cad"), "stride" to ({ m: Obj -> m.d("stride_m") } to "cmp_stride_m"),
        "z2" to ({ m: Obj -> m.d("z2_pace") } to "cmp_pace_s"), "km" to ({ m: Obj -> m.dist() / 1000 } to null), "eff" to ({ m: Obj -> m.nz("avg_hr")?.let { m.dist() / max(1.0, moving(m)) * 60 / it } } to null),
    )

    private fun compare(i: Obj, f: Obj): Obj {
        val m = f.f("m")
        val type = f.f("type")
        val now = CMP.keys.associateWith { m.d(if (it == "z2") "z2_pace" else it) }
        val hist = f.list("hist")
        val out = mutableMapOf<String, Any?>("any" to false)
        for ((k, c) in CMP) {
            val (key, floor) = c
            val b = baseOf(hist, type.s("actual")!!, k == "eff", key)
            val x = now[k]
            out[k] = null
            if (b == null || x == null) continue
            val d = x - b.mean
            val lim = max(b.sd * v("baseline_sd"), if (floor != null) v(floor) else b.mean * v("cmp_eff_pct") / 100)
            out[k] = mapOf("mean" to b.mean, "sd" to b.sd, "n" to b.n, "same" to b.same, "now" to x, "diff" to d, "pct" to if (b.mean != 0.0) d / b.mean * 100 else null, "up" to (d >= lim), "down" to (d <= -lim), "z" to min(5.0, abs(d) / lim))
            out["any"] = true
        }
        out["prev"] = hist.lastOrNull()?.let { last ->
            val o = CMP.mapValues { (_, c) -> c.first(last.f("metrics")) }
            fun diff(k: String): Double? = now[k]?.let { a -> o[k]?.let { a - it } }
            val eff = now["eff"].nz()?.let { a -> o["eff"].nz()?.let { (a / it - 1) * 100 } }
            val cad = diff("cadence")
            mapOf("date" to last.date(), "days" to daysBetween(last.date(), i.date()), "type" to last.type()) + o + listOf("pace", "hr", "cadence", "stride").associate { "d_$it" to diff(it) } + mapOf(
                "eff_pct" to eff,
                // gyorsabb és nem rövidebb futás, miközben egy szívverés nem visz rövidebbre: a kondíció többet bír
                "fitter" to (-diff("pace")!! >= 2 * v("cmp_pace_s") && now["km"]!! >= 0.95 * o["km"]!! && eff != null && eff >= -v("cmp_eff_pct") && !type.b("walk_run")),
                "same_kind" to (hard(last.type()) == type.b("hard")), "cad_sig" to (cad != null && abs(cad) >= v("cmp_cad")),
            )
        }
        val e = out.o("eff")
        out["hr_alarm"] = e != null && e.d("pct")!! <= -max(v("eff_alarm_pct"), 2 * e.d("sd")!! / e.d("mean")!! * 100) && m.d("walk_share")!! < v("walk_share") && type.s("actual") != "INTERVAL" && f.f("stops").d("share")!! < 10
        return out
    }

    // --- 7. bemelegítő és levezető séta ---
    private fun warmup(i: Obj, f: Obj): Obj {
        val out = mutableMapOf<String, Any?>("before" to null, "after" to null)
        var kcal = 0.0
        for (w in i.list("walks")) {
            val role = w.s("role")
            if (w.d("gap_min")!! > v("walk_gap_min") || (role != "before" && role != "after")) continue
            val hr = w.d("avg_hr")
            val kc = w.nz("kcal") ?: (Conf.runType("WALK").d("kcal")!! * (i.nz("weight_kg") ?: v("default_weight")) * w.dist() / 1000)
            out[role] = mapOf("km" to w.dist() / 1000, "duration_s" to w.dur(), "hr" to hr, "cadence" to w.d("avg_cadence"), "easy" to (hr != null && hr < bounds(i)[2]), "gap_min" to w.d("gap_min"), "kcal" to kc, "inside" to false)
            kcal += kc
        }
        val moves = i.f("metrics").list("segments").filter { it.s("kind") != "stand" }
        if (moves.size > 1 && !f.f("type").b("walk_run") && !Conf.isWalk(i.type())) for ((role, s) in listOf("before" to moves.first(), "after" to moves.last())) {
            val len = s.d("end_s")!! - s.d("start_s")!!
            if (s.s("kind") == "walk" && len >= 90 && out[role] == null) out[role] = mapOf("km" to s.dist() / 1000, "duration_s" to len, "hr" to null, "cadence" to null, "easy" to null, "gap_min" to 0.0, "kcal" to 0.0, "inside" to true)
        }
        return out + ("kcal" to kcal)
    }

    // --- 8. megállások ---
    private fun stops(i: Obj, f: Obj): Obj {
        val m = i.f("metrics")
        val b = f.f("m")
        val st = m.list("segments").filter { it.s("kind") == "stand" }
        val ps = m.list("pauses")
        val big = st.maxWithOrNull(compareBy({ it.d("end_s")!! - it.d("start_s")!! }, { -it.d("start_s")!! }))
        val tot = m.nz("stand_s") ?: max(0.0, b.dur() - b.d("moving_s")!!)
        return mapOf("n" to st.size, "total_s" to tot, "share" to tot / b.dur() * 100, "pauses" to ps.size, "paused_s" to ps.sumOf { it.d("len_s")!! }, "gain_s" to b.d("raw_pace")!! - b.d("pace")!!,
            "longest_s" to big?.let { it.d("end_s")!! - it.d("start_s")!! }, "at" to big?.let { at(it.d("start_s"), it.d("end_s")) })
    }

    // --- intervallok, dombok, környezet, rekordok ---
    private fun reps(i: Obj, f: Obj): Obj {
        val r = i.f("metrics").list("intervals")
        val len = mean(r.map { it.d("end_s")!! - it.d("start_s")!! })
        if (r.isEmpty() || f.f("type").b("walk_run")) return mapOf("n" to null, "run_n" to r.size.takeIf { it > 0 }, "run_s" to len)
        val pc = r.map { it.d("pace")!! }
        val avg = mean(pc)!!
        val hr = mean(r.mapNotNull { it.nz("avg_hr") })
        val sp = sd(pc) / avg * 100
        return mapOf(
            "n" to r.size, "distance_m" to mean(r.map { it.dist() }), "duration_s" to len, "pace" to avg, "best" to pc.min(), "worst" to pc.max(), "spread_pct" to sp, "even" to (sp <= v("interval_spread_pct") && (pc.last() - pc[0]) / avg * 100 <= 2 * v("interval_spread_pct")),
            "fade" to pc.last() - pc[0], "hr" to hr, "in_zone" to (hr != null && hr >= bounds(i)[Conf.runType("INTERVAL").d("zone_lo")!!.toInt() - 1]), "at" to at(r[0].d("start_s"), r.last().d("end_s")), "at_last" to at(r.last().d("start_s"), r.last().d("end_s")),
        )
    }

    private fun hills(i: Obj, f: Obj): Obj {
        val km = f.f("m").d("km")!!
        val top = fullSplits(i.f("metrics")).filter { it.d("gain_m") != null }.maxWithOrNull(compareBy({ it.d("gain_m") }, { -it.d("km")!! }))
        val per = f.f("m").d("gain")?.takeIf { km >= 1 }?.let { it / km }
        return mapOf("per_km" to per, "hilly" to (per != null && per >= v("hilly_m_km")), "km" to top?.d("km"), "gain" to top?.d("gain_m"), "cost_s" to per?.let { it * v("climb_s") / 10 }, "at" to top?.let { kmAt(i.f("metrics"), it.d("km")) })
    }

    /** Környezet és regeneráció: napszak, időjárás, előző napok terhelése, alvás, nyugalmi pulzus, közérzet, súly. */
    private fun body(i: Obj, f: Obj): Obj {
        val date = i.date()
        val ds = i.list("daily").filter { daysBetween(it.date(), date).let { d -> d >= 0 && d <= v("baseline_days") } }
        fun get(k: String, today: Boolean) = ds.filter { (daysBetween(it.date(), date) == 0) == today }.mapNotNull { it.nz(k) }
        val sl = get("sleep_min", true).lastOrNull()
        val slb = get("sleep_min", false)
        val rh = get("resting_hr", true).lastOrNull()
        val rhb = get("resting_hr", false)
        val bl = get("bloat_1_5", true).lastOrNull()
        val loads = i.list("loads").map { daysBetween(it.date(), date) to it.d("load")!! }
        val prev = loads.filter { it.first in 1..2 }.sumOf { it.second }
        val all = loads.filter { it.first in 3..28 }.map { it.second }
        val temp = i.d("temp_c")
        return mapOf(
            "unwell" to i.b("unwell"), "hour" to i.d("start_min")?.let { it / 60 }, "temp" to temp, "hot" to (temp != null && temp >= v("hot_c")), "sleep" to sl, "sleep_base" to mean(slb),
            "sleep_bad" to (sl != null && (sl < v("sleep_low_min") || (slb.size >= 5 && sl <= mean(slb)!! - v("sleep_drop_min")))), "rhr" to rh, "rhr_base" to mean(rhb),
            "rhr_high" to (rh != null && rhb.isNotEmpty() && rhb.size >= v("rhr_min_n") && rh - mean(rhb)!! >= max(v("rhr_delta"), v("rhr_sd") * sd(rhb))), "bloat" to bl, "bloat_high" to (bl != null && bl >= v("bloat_high")),
            "weight" to ds.mapNotNull { it.nz("weight_kg") }.lastOrNull(), "load2" to prev, "load2_high" to (all.size >= 5 && prev >= 2 * all.sum() / 26 * 2 && prev > 0), "days_off" to f.list("hist").lastOrNull()?.let { daysBetween(it.date(), date) },
        )
    }

    private fun records(i: Obj, f: Obj): Obj {
        val out = Conf.items("race_distances").filter { it.b("record") }.mapNotNull { x ->
            val k = x.d("distance_m")!!.toInt().toString()
            val a = i.f("metrics").o("best_efforts")?.nz(k)
            val b = i.o("records")?.nz(k)
            if (a != null && b != null && a < b) mapOf("name" to x.s("name"), "value" to a, "old" to b, "gain" to b - a) else null
        }
        val far = i.list("history").maxOfOrNull { it.f("metrics").dist() }.nz()
        val m = f.f("m")
        return mapOf("list" to out, "longest" to (far != null && i.list("history").size >= v("baseline_min") && m.dist() > far * 1.01), "far_km" to far?.let { it / 1000 }, "max_hr_new" to (m.d("max_hr") != null && m.d("max_hr")!! > i.d("max_hr")!!), "max_hr_old" to i.d("max_hr"))
    }

    // --- 9. hatás a heti tervre ---
    private fun zonesFor(i: Obj, f: Obj, hr: Double?, rest: Double?) = zonesIn(i) ?: Profile.paceZones(Profile.est5k(f.f("m").dist(), f.f("m").d("moving_s")!!, hr, i.d("max_hr")!!.toInt(), rest))

    /** Könnyű futás tervként: a tempó a saját zónákból vagy a mostani futás pulzusából. */
    private fun easyPlan(i: Obj, f: Obj, km: Double): Obj {
        val hr = Profile.hrBand("EASY", bounds(i))
        return mapOf("kind" to "EASY", "distance_km" to max(2.0, rnd(km * 2) / 2), "hr" to hr, "pace" to (easyPace(i, f, hr[0], hr[1]) ?: zonesFor(i, f, f.f("m").d("hr"), i.d("resting_hr"))[Conf.runType("EASY").s("pace")]), "sets" to null, "strides" to 0, "note" to "")
    }

    private fun week(i: Obj, f: Obj): Obj {
        val date = i.date()
        val type = f.f("type")
        val m = f.f("m")
        val mon = addDays(date, 1 - day(date).dayOfWeek.value)
        val wk = i.list("history").filter { it.date() >= mon }
        val hardN = wk.count { hard(it.type()) } + if (type.b("hard")) 1 else 0
        fun left(d: Obj) = daysBetween(date, d.date())
        fun kind(d: Obj) = d.o("run_plan")?.str("kind")
        fun isHard(d: Obj) = d.type() == "RUN" && hard(kind(d) ?: "EASY")
        val ahead = i.list("plan_days").filter { left(it) in 1..7 && !it.b("done") }
        val nxt = ahead.firstOrNull { left(it) == 1 }
        val nh = ahead.firstOrNull(::isHard)
        val ratio = acwr(i.list("loads"), date).ratio
        val unwell = f.f("body").b("unwell")
        val tired = unwell || f.f("compare").b("hr_alarm")
        val over = ratio != null && ratio > v("acwr_high")
        val why = when {
            unwell -> "unwell"
            tired -> "alarm"
            f.f("plan").b("harder") -> "harder"
            over -> "acwr"
            f.f("fatigue").b("flag") && nh != null && left(nh) <= 2 -> "tired"
            else -> null
        }
        val change = if (tired) ahead.firstOrNull { it.type() != "REST" }?.takeIf { left(it) <= 2 }?.let { mapOf("date" to it.date(), "from_type" to (kind(it) ?: it.type()), "to_type" to "REST", "run_plan" to null, "tomorrow" to (left(it) == 1)) }
        else if (why != null && nh != null) mapOf("date" to nh.date(), "from_type" to kind(nh), "to_type" to "EASY", "run_plan" to easyPlan(i, f, min(nh.f("run_plan").nz("distance_km") ?: m.d("km")!!, m.d("km")!! * 1.2)), "tomorrow" to (left(nh) == 1))
        else null
        return mapOf(
            "hard_n" to hardN, "counts" to type.b("hard"), "too_many" to (hardN > v("hard_per_week")), "km" to (wk.sumOf { it.f("metrics").dist() } + m.dist()) / 1000, "runs" to wk.size + 1, "ratio" to ratio, "over" to over, "under" to (ratio != null && ratio < v("acwr_low")),
            "tomorrow" to nxt?.let { kind(it) ?: it.type() }, "tomorrow_hard" to (nxt != null && isHard(nxt)), "tomorrow_run" to (nxt != null && nxt.type() == "RUN"), "has_plan" to ahead.isNotEmpty(), "reason" to why, "change" to change,
            "load" to RunAnalysis.load(i.f("metrics").nums("zones_s"), i.f("metrics").dur(), type.s("actual")!!),
        )
    }

    // --- 10. evés ---
    private fun food(i: Obj, f: Obj): Obj {
        val fd = i.o("food") ?: emptyMap()
        val w = i.nz("weight_kg") ?: v("default_weight")
        val m = f.f("m")
        val run = m.nz("kcal") ?: (Conf.runType(i.type()).d("kcal")!! * w * m.d("km")!!)
        val walk = f.f("walks").d("kcal")!!
        val loss = i.s("goal") == "fat_loss"
        val target = fd.d("kcal_target")
        val share = if (loss) v("eat_back_loss") else v("eat_back")
        val bonus = fd.d("train_bonus") ?: 0.0 // az edzésnapi cél ennyi mozgást már tartalmaz
        val extra = max(0.0, run + walk - bonus) * share / 100
        val eat = target.nz()?.let { it + extra }
        val had = fd.nz("kcal")
        val pt = fd.d("protein_target")
        val carbs = f.f("type").b("hard") || f.f("type").s("actual") == "LONG" || m.dur() >= 4500
        return mapOf(
            "run" to run, "walk" to walk, "walk_kcal" to walk.nz(), "total" to run + walk, "loss" to loss, "share" to share, "bonus" to bonus, "extra" to extra, "target" to target, "eat" to eat, "protein_target" to pt, "protein_meal" to rint(w * v("meal_protein_kg") / 5) * 5,
            "carbs_meal" to if (carbs) rint(w * v("meal_carbs_kg") / 5) * 5 else null, "logged" to (had != null), "left" to if (eat != null && had != null) eat - had else null, "protein_left" to if (pt.nz() != null && had != null) max(0.0, pt!! - (fd.d("protein") ?: 0.0)) else null,
        )
    }

    // --- 11. következő futás ---
    private fun nextRun(i: Obj, f: Obj): Obj {
        val m = f.f("m")
        val t = f.f("type").s("actual")!!
        val hard = f.f("type").b("hard")
        val b = bounds(i)
        val all = i.list("history").map { Triple(it.date(), it.type(), it.f("metrics").dist()) } + Triple(i.date(), t, i.f("metrics").dist())
        if (f.f("body").b("unwell") || f.f("compare").b("hr_alarm")) return mapOf("type" to "REST", "km" to null, "pace_lo" to null, "pace_hi" to null, "hr_lo" to null, "hr_hi" to null, "reason" to "safety")
        val avgKm = mean(all.takeLast(5).map { it.third })!! / 1000
        val since = all.lastOrNull { it.second == "LONG" }?.let { daysBetween(it.first, i.date()) }
        val dec = f.f("fatigue").d("drift")
        val (nt, why) = when {
            f.f("week").b("over") -> "EASY" to "over"
            hard || t == "LONG" -> "EASY" to "after_hard"
            f.f("fatigue").b("flag") || (dec != null && dec > v("drift_high_pct")) -> "EASY" to "tired"
            all.size >= v("baseline_min") && (since == null || since >= v("long_gap_days")) -> "LONG" to "long_due"
            Conf.find("goals", i.s("goal").orEmpty())?.b("quality") == true && f.f("week").d("hard_n")!! < v("hard_per_week") -> "TEMPO" to "goal"
            else -> "EASY" to "base"
        }
        val longest = all.takeLast(10).maxOf { it.third } / 1000
        val km = max(2.0, rnd(when (nt) { "EASY" -> avgKm * 0.95; "LONG" -> min(longest * (1 + v("grow_pct") / 100), avgKm * 1.5); else -> avgKm } * 2) / 2)
        val c = Conf.runType(nt)
        val (lo, hi) = Profile.hrBand(nt, b)
        val mid = (lo + hi) / 2.0
        val p0 = if (m.nz("hr") != null && t != "INTERVAL" && !f.f("type").b("walk_run")) paceFor(i, f, hi.toDouble(), mid).nz() else null
        val p = when {
            p0 != null -> if (c.b("hard")) listOf(rint(p0), rint(paceFor(i, f, lo.toDouble(), mid)!!)) else easyPace(i, f, lo, hi)!!
            zonesIn(i) == null && !c.b("hard") && !hard -> listOf(rint(m.d("pace")!! * 0.98), rint(m.d("pace")!! * 1.08)) // pulzus és zónák nélkül a mostani könnyű tempó a minta
            else -> zonesFor(i, f, null, null).getValue(c.s("pace")!!)
        }
        return mapOf("type" to nt, "km" to km, "pace_lo" to p[0], "pace_hi" to p[1], "hr_lo" to lo, "hr_hi" to hi, "reason" to why, "since_long" to since)
    }

    private fun missing(i: Obj, f: Obj): Obj {
        val m = i.f("metrics")
        val n = f.list("hist").size
        val cover = f.f("zones").d("coverage")
        return mapOf(
            "alt" to m.b("alt_bad"), "hr" to (m.nz("avg_hr") == null), "route" to (i["has_route"] == false), "cadence" to (m.nz("avg_cadence") == null), "splits" to m.list("splits").isEmpty(), "plan" to (i.o("plan") == null), "history" to (n < v("baseline_min")), "history_n" to v("baseline_min") - n,
            "resting" to (i.nz("resting_hr") == null), "sleep" to (f.f("body")["sleep"] == null), "hr_partial" to (m.nz("avg_hr") != null && cover != null && cover < 70), "food" to (i.o("food")?.nz("kcal_target") == null),
        )
    }

    // új elemző: egy függvény és egy sor ide; a szabályai a rules.json-ba kerülnek
    /** Kerékpár, úszás és a futásnak túl gyors mérés: táv nélkül is értelmes, csak a saját fajtájával mérhető össze. */
    private fun sport(i: Obj, f: Obj): Obj {
        val m = f.f("m")
        val ms = i.list("history").map { it.f("metrics") }
        val far = ms.maxOfOrNull { it.dist() }.nz()
        val best = ms.mapNotNull { it.nz("top_kmh") }.maxOrNull()
        val top = m.d("top")
        val has = m.dist() >= 10
        return mapOf("name" to Conf.runType(i.type()).s("name")!!.replaceFirstChar { it.uppercase() }, "km" to m.d("km").takeIf { has }, "kmh" to m.d("kmh").takeIf { has }, "far" to (far != null && has && m.dist() > far * 1.01), "far_km" to far?.let { it / 1000 },
            "week_km" to f.f("week").d("km")?.takeIf { it >= 0.05 }, "belt" to (Conf.sport(i.type()) == "treadmill" && !has), "top_new" to (best != null && top != null && top > best), "top_old" to best)
    }

    private val REGISTRY: List<Pair<String, (Obj, Obj) -> Obj>> = listOf(
        "m" to ::basics, "type" to ::runType, "plan" to ::planCheck, "zones" to ::zones, "pacing" to ::pacing, "fatigue" to ::fatigue, "stops" to ::stops, "walks" to ::warmup, "compare" to ::compare, "reps" to ::reps, "hills" to ::hills,
        "body" to ::body, "records" to ::records, "week" to ::week, "food" to ::food, "next" to ::nextRun, "missing" to ::missing, "sport" to ::sport,
    )

    /** Minden tény egy futásról. A `hist` a személyes alapszinthez használt, időben közeli futások listája. */
    fun facts(i: Obj): Obj {
        val (z, est) = zonesOf(i.f("metrics"), bounds(i))
        val f = mutableMapOf<String, Any?>("zones_raw" to z, "zones_est" to est, "goal" to i.s("goal").orEmpty(), "bounds" to i["bounds"], "hist" to recent(i))
        for ((name, fn) in REGISTRY) f[name] = fn(i, f)
        return f
    }
}
