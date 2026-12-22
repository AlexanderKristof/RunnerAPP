package hu.runnerapp.core

import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

@Serializable data class LoadDay(val date: String, val load: Double)
@Serializable data class Acwr(val acute: Double, val chronic: Double, val ratio: Double?)
@Serializable data class PastRun(val id: String, val date: String, val type: String, val metrics: RunMetrics)

@Serializable
data class RunReportInput(
    val type: String, val date: String, val metrics: RunMetrics = RunMetrics(), val bounds: List<Int>, val restingHr: Double? = null, val maxHr: Int,
    val history: List<PastRun> = emptyList(), val records: Map<String, Double> = emptyMap(), val unwell: Boolean = false,
    val loads: List<LoadDay> = emptyList(), val goal: String = "",
)

@Serializable
data class NextRun(val type: String, val distanceKm: Double?, val pace: List<Int>?, val hr: List<Int>?, val text: String, val why: String)

@Serializable data class RunReport(val findings: List<Finding>, val next: NextRun?)

@Serializable
data class AdviceRun(val id: String = "", val date: String, val type: String, val distanceM: Double, val avgCadence: Double? = null, val avgHr: Double? = null, val z2Pace: Double? = null)

@Serializable data class WorkoutDay(val date: String, val sets: Int, val volumeKg: Double = 0.0)

@Serializable
data class DailyData(
    val date: String, val weightKg: Double? = null, val restingHr: Double? = null, val sleepMin: Int? = null,
    @SerialName("bloat_1_5") val bloat: Int? = null, val unwell: Int? = null,
)

@Serializable data class LogEntry(val date: String, val ruleId: String)

@Serializable
data class AdviceInput(
    val today: String, val runs: List<AdviceRun>, val workouts: List<WorkoutDay>, val daily: List<DailyData>, val loads: List<LoadDay>, val log: List<LogEntry>,
)

@Serializable data class PeriodRun(val date: String, val type: String, val distanceM: Double, val durationS: Double, val zonesS: List<Double>? = null)
@Serializable data class FoodDay(val date: String, val kcal: Double, val protein: Double)
@Serializable data class GoalTargets(val primaryGoal: String, val kcalTrain: Int, val kcalRest: Int, val proteinG: Int)

@Serializable
data class PeriodInput(
    val date: String, val days: Int, val runs: List<PeriodRun>, val workouts: List<WorkoutDay>, val loads: List<LoadDay>, val daily: List<DailyData>,
    val food: List<FoodDay>, val goal: GoalTargets,
)

@Serializable
data class PeriodMetrics(
    val runs: Int, val km: Double, val kmPrev: Double, val zonesS: List<Double>, val workouts: Int, val volumeKg: Double, val acwr: Acwr,
    val weightAvg: Double?, val weightChangeWeek: Double?, val kcalAvg: Double?, val proteinAvg: Double?, val restingHr: Double?, val sleepMin: Double?, val bloat: Double?,
)

@Serializable data class PeriodReport(val metrics: PeriodMetrics, val findings: List<Finding>, val todo: List<String>)

object Coach {
    val TYPE_HU = mapOf("EASY" to "könnyű futás", "TEMPO" to "tempófutás", "INTERVAL" to "intervall", "LONG" to "hosszú futás", "RACE" to "verseny", "RECOVERY" to "regeneráló futás", "WALK" to "séta")
    private val TARGET_ZONES = mapOf("EASY" to (1 to 2), "RECOVERY" to (1 to 2), "LONG" to (1 to 2), "TEMPO" to (3 to 4))
    private val STEADY = setOf("EASY", "LONG", "RACE", "RECOVERY")

    /** Akut (7 nap) / krónikus (28 nap heti átlaga) terhelés; két hétnél rövidebb múltból nincs arány. */
    fun acwr(loads: List<LoadDay>, today: String): Acwr {
        var acute = 0.0
        var chronic = 0.0
        var first = -1
        for (x in loads) {
            val a = daysBetween(x.date, today)
            if (a < 0) continue
            first = max(first, a)
            if (a < 7) acute += x.load
            if (a < 28) chronic += x.load
        }
        return Acwr(rnd(acute, 1), rnd(chronic / 4, 1), if (first >= 14 && chronic > 0) rnd(acute / (chronic / 4), 2) else null)
    }

    /** Séta: aktív pihenő; a futások összehasonlításába és rekordjaiba nem számít, a terhelésbe igen. */
    private fun walk(inp: RunReportInput): List<Finding> {
        val fs = mutableListOf<Finding>()
        if (inp.unwell) fs += Finding("SAFETY_UNWELL", "alert", "Fájdalmat vagy betegséget jeleztél: a következő napokban pihenj. Ha a tünet pár napon túl is megmarad, vagy erősödik, menj orvoshoz.",
            "A mai naplóban bejelölted, hogy nem vagy jól.")
        val z = inp.metrics.zonesS
        val note = "A séta beszámít a heti terhelésbe, a futások átlagaiba és rekordjaiba nem."
        if (z != null && z.sum() > 0) {
            val low = (z[0] + z[1]) / z.sum() * 100
            val why = "Az idő ${rint(low)}%-a Z1–Z2-ben telt (${inp.bounds[2]} ütés/perc alatt). $note"
            fs += if (low >= 50) Finding("W_EASY", "good", if (low >= 90) "Jó aktív pihenő: a pulzusod végig alacsony maradt." else "Jó aktív pihenő, többnyire alacsony pulzussal.", why)
            else Finding("W_HARD", "info", "Ez a séta már edzésnek is beillik: a pulzusod többnyire a Z2 fölött volt. Ha pihenőnek szántad, menj lassabban.", why)
        } else fs += Finding("W_DONE", "good", "${num(inp.metrics.distanceM / 1000)} km séta megvan.", note)
        return fs
    }

    fun runReport(inp: RunReportInput): RunReport {
        val m = inp.metrics
        val t = inp.type
        val b = inp.bounds
        if (t == "WALK") return RunReport(walk(inp), null)
        val fs = mutableListOf<Finding>()
        val sim = inp.history.filter { it.type == t }.takeLast(5)
        val walky = m.walkS + m.standS > 0.15 * m.durationS
        if (inp.unwell) fs += Finding("SAFETY_UNWELL", "alert", "Fájdalmat vagy betegséget jeleztél: a következő napokban pihenj. Ha a tünet pár napon túl is megmarad, vagy erősödik, menj orvoshoz.",
            "A mai naplóban bejelölted, hogy nem vagy jól.")

        // tempóbeosztás
        val full = m.splits.filter { it.distanceM >= 999 }
        if (full.size >= 4 && t in STEADY) {
            val first = mean(full.take(2).map { it.pace })!!
            val last = mean(full.takeLast(2).map { it.pace })!!
            val d = last - first
            val h1 = full.first().avgHr.nz()
            val h2 = full.last().avgHr.nz()
            val hrTxt = if (h1 != null && h2 != null) ", közben a pulzusod ${rint(h1)} → ${rint(h2)} lett" else ""
            val why = "Első 2 km átlaga ${pace(first)}/km, utolsó 2 km ${pace(last)}/km."
            if (d > 15) {
                val start = (first + last) / 2
                fs += Finding("R_START_FAST", "warn", "Túl gyorsan kezdtél: az első 2 km ${rint(d)} mp/km-rel gyorsabb volt a végénél$hrTxt. Kezdj ${pace(start + 5)} körül, így végig tarthatod a ${pace(start)} tempót.", "$why Küszöb: 15 mp/km.")
            } else if (d < -5) {
                fs += Finding("R_NEG_SPLIT", "good", "Szép beosztás: a végén ${rint(-d)} mp/km-rel gyorsabb voltál, mint az elején.", why)
            } else fs += Finding("R_EVEN", "good", "Egyenletes tempót futottál.", "$why Küszöb: 15 mp/km.")
        }

        // zónafegyelem
        val z = m.zonesS
        val target = TARGET_ZONES[t]
        if (z != null && z.sum() > 0 && target != null) {
            val (lo, hi) = target
            val tot = z.sum()
            val share = z.subList(lo - 1, hi).sum() / tot * 100
            val above = z.drop(hi).sum() / tot * 100
            val why = "Célzóna Z$lo–Z$hi (${b[lo - 1]}–${b[hi]} ütés/perc): ${rint(share)}% benne, ${rint(above)}% felette."
            if (t != "TEMPO" && above > 50) {
                val mid = (b[1] + b[2]) / 2.0
                var txt = if (above > 80) "Lassíts, a könnyű futás legyen tényleg könnyű." else "Vegyél vissza egy zónát."
                m.avgHr.nz()?.let {
                    val p = RunAnalysis.paceAtHr(m.avgPace, it, mid, inp.restingHr)
                    txt += " A Z2 közepéhez (${rint(mid)}) nálad kb. ${pace(p)}/km tartozik" + if (p > 510) ", ezt futás–séta váltással tarthatod." else "."
                }
                fs += Finding("R_ZONE_HIGH", "warn", txt, "$why Küszöb: 50%.")
            } else if (t == "TEMPO" && share < 40) {
                fs += Finding("R_TEMPO_OFF", "info", "A tempófutás " + (if (above > 30) "túl erős volt: kicsit lassabban tovább bírnád." else "túl könnyű volt: a fő részben emeld a pulzust Z3–Z4-be."), why)
            } else if (share >= 70) {
                fs += Finding("R_ZONE_OK", "good", "Jó zónafegyelem: az idő ${rint(share)}%-a a célzónában telt.", why)
            }
        }

        // pulzusdrift
        val dec = m.decoupling
        if (dec != null && t in STEADY) {
            val why = "A tempó/pulzus arány az első félidőhöz képest ${num(dec)}%-kal romlott; 5% alatt jó."
            if (dec > 5) fs += Finding("R_DRIFT", "warn", "Magas pulzusdrift: még kevés az alapállóképesség, vagy meleg volt, vagy fáradt voltál. Tarts több Z2 futást, és igyál előtte eleget.", why)
            else if (m.durationS >= 1800) fs += Finding("R_DRIFT_OK", "good", "Stabil maradt a pulzusod a tempóhoz képest.", if (dec > 0) why else "A második félidőben nem romlott a tempó/pulzus arány; 5% alatt jó.")
        }

        // aerob hatékonyság
        val prev = sim.mapNotNull { it.metrics.z2Pace.nz() }
        val z2 = m.z2Pace.nz()
        if (z2 != null && prev.size >= 2) {
            val avg = mean(prev)!!
            val d = avg - z2
            val why = "Z2-tempó most ${pace(z2)}/km, az előző ${prev.size} hasonló futás átlaga ${pace(avg)}/km."
            if (d >= 5) fs += Finding("R_EFF_UP", "good", "Fejlődik az állóképességed: azonos pulzuson ${rint(d)} mp/km-rel gyorsabb voltál.", why)
            else if (d <= -15) fs += Finding("R_EFF_DOWN", "info", "Azonos pulzuson most ${rint(-d)} mp/km-rel lassabb voltál. Meleg, szintemelkedés vagy fáradtság is okozhatja.", why)
        }
        val effs = sim.mapNotNull { it.metrics.efficiency.nz() }
        val eff = m.efficiency.nz()
        if (eff != null && !walky && effs.size >= 3 && eff < 0.88 * mean(effs)!!) {
            fs += Finding("SAFETY_HR", "alert", "Szokatlanul magas volt a pulzusod ehhez a tempóhoz. Tarts pihenőnapot, utána könnyű futás jöjjön; ha pihenés után is így marad, vagy panaszod van, kérj orvosi ellenőrzést.",
                "Méter/szívverés: ${num(eff, 2)}, az előző ${effs.size} hasonló futás átlaga ${num(mean(effs)!!, 2)}; küszöb: 12% romlás.")
        }

        // kadencia, lépéshossz
        val cads = sim.mapNotNull { it.metrics.avgCadence.nz() }
        val cad = m.avgCadence.nz()
        if (cad != null && cads.size >= 2 && t != "INTERVAL") {
            val avg = mean(cads)!!
            val d = cad - avg
            if (abs(d) >= 3) {
                val st = m.strideM.nz()?.let { " Lépéshossz most ${num(it, 2)} m." }.orEmpty()
                fs += Finding("R_CAD", if (d > 0) "good" else "info", "A kadenciád ${rint(cad)} lépés/perc, ${num(abs(d), 0)} lépéssel ${if (d > 0) "magasabb" else "alacsonyabb"} a szokásosnál.", "Az előző ${cads.size} hasonló futás átlaga ${rint(avg)}.$st")
            }
        }
        if (walky && t != "INTERVAL") fs += Finding("R_WALK", "info", "Sokat sétáltál vagy álltál. Kezdj lassabban, vagy tervezz futás–séta váltást (pl. 4 perc futás, 1 perc séta).",
            "Séta ${pace(m.walkS)}, állás ${pace(m.standS)} perc a ${pace(m.durationS)} percből; küszöb: 15%.")

        for ((k, label) in listOf("1000" to "1 km", "5000" to "5 km", "10000" to "10 km")) {
            val v = m.bestEfforts[k].nz()
            val old = inp.records[k].nz()
            if (v != null && old != null && v < old) fs += Finding("R_PR", "good", "Új $label-es rekord: ${pace(v)}!", "Az eddigi legjobb ${pace(old)} volt.")
        }
        val order = mapOf("alert" to 0, "warn" to 1, "good" to 2, "info" to 3)
        val top = fs.sortedBy { order.getValue(it.severity) }.take(6)
        return RunReport(top, nextRun(inp, top.any { it.severity == "alert" }))
    }

    private fun nextRun(inp: RunReportInput, alert: Boolean): NextRun {
        val m = inp.metrics
        val t = inp.type
        val b = inp.bounds
        if (alert) return NextRun("REST", null, null, null, "Következő: 1–2 pihenőnap, utána rövid könnyű futás.", "Biztonsági jelzés a mostani futásnál.")
        val all = inp.history + PastRun("", inp.date, t, m)
        val avgKm = mean(all.takeLast(5).map { it.metrics.distanceM })!! / 1000
        val ratio = acwr(inp.loads, inp.date).ratio
        val lastLong = all.lastOrNull { it.type == "LONG" }?.date
        val sinceLong = lastLong?.let { daysBetween(it, inp.date) } ?: 99
        val dec = m.decoupling
        val (nt, why) = when {
            ratio != null && ratio > 1.3 -> "EASY" to "A 7 napos terhelésed a szokásos ${num(ratio, 2)}-szorosa (biztonságos: 0,8–1,3)."
            t in setOf("TEMPO", "INTERVAL", "RACE", "LONG") -> "EASY" to "Kemény nap után könnyű jön: most ${TYPE_HU[t]} volt."
            dec != null && dec > 8 -> "EASY" to "A pulzusdrift ${num(dec)}% volt, előbb az alap erősödjön."
            sinceLong >= 6 -> "LONG" to if (lastLong != null) "Legalább 6 napja nem volt hosszú futás." else "Még nem volt hosszú futásod."
            inp.goal in setOf("speed", "race", "sport") -> "TEMPO" to "A gyorsasági célodhoz könnyű futás után jöhet minőségi edzés."
            else -> "EASY" to "Az állóképességet a rendszeres Z2 futás építi."
        }
        val longest = all.takeLast(10).maxOf { it.metrics.distanceM } / 1000
        val raw = when (nt) { "EASY" -> avgKm * 0.95; "LONG" -> min(longest * 1.1, avgKm * 1.5); else -> avgKm }
        val km = max(2.0, rnd(raw * 2) / 2)
        val hr = if (nt != "TEMPO") listOf(b[1], b[2]) else listOf(b[3] - 5, b[4] - 5)
        val avgHr = m.avgHr.nz()
        val p = if (avgHr != null) {
            val low = if (nt == "TEMPO") hr[0].toDouble() else (hr[0] + hr[1]) / 2.0
            listOf(hr[1].toDouble(), low).map { rint(RunAnalysis.paceAtHr(m.avgPace, avgHr, it, inp.restingHr)) }
        } else Profile.paceZones(Profile.est5k(m.distanceM, m.durationS, null, inp.maxHr)).getValue(if (nt == "TEMPO") "tempo" else "easy")
        return NextRun(nt, km, p, hr, "Következő: ${TYPE_HU[nt]}, ${num(km)} km, ${pace(p[0].toDouble())}–${pace(p[1].toDouble())}/km, pulzus ${hr[0]}–${hr[1]}.", why)
    }

    /** Napi tanácsok; ugyanazt a (nem biztonsági) szabályt 7 napon belül nem ismétli. */
    fun dailyAdvice(inp: AdviceInput): List<Finding> {
        val today = inp.today
        val fs = mutableListOf<Finding>()
        fun ago(d: String) = daysBetween(d, today)
        val runs = inp.runs.filter { ago(it.date) >= 0 }
        val daily = inp.daily.filter { ago(it.date) in 0 until 30 }
        if (daily.any { (it.unwell ?: 0) != 0 && ago(it.date) <= 1 }) fs += Finding("SAFETY_UNWELL", "alert", "Nem vagy jól: ma pihenj. Tartós vagy erősödő tünetnél menj orvoshoz.", "A naplóban fájdalmat vagy betegséget jeleztél.")
        val rhr = daily.filter { ago(it.date) > 1 }.mapNotNull { it.restingHr.nz() }
        val cur = daily.filter { ago(it.date) <= 1 }.mapNotNull { it.restingHr.nz() }
        if (cur.isNotEmpty() && rhr.size >= 5 && cur.last() - mean(rhr)!! >= 7) fs += Finding("A_RHR", "warn", "Magas a nyugalmi pulzusod: pihenőnap vagy könnyebb futás javasolt.", "Most ${rint(cur.last())}, az elmúlt hetek átlaga ${rint(mean(rhr)!!)}; küszöb: +7.")
        val km7 = runs.filter { ago(it.date) < 7 }.sumOf { it.distanceM } / 1000
        val prev7 = runs.filter { ago(it.date) in 7 until 14 }.sumOf { it.distanceM } / 1000
        if (prev7 >= 5 && km7 > 1.15 * prev7) fs += Finding("A_KM_JUMP", "warn", "Túl gyorsan nő a heti kilométered. A jövő héten tartsd a mostani szintet vagy kicsit alatta.",
            "Az utóbbi 7 nap ${num(km7)} km, az előző 7 nap ${num(prev7)} km (+${rint((km7 / prev7 - 1) * 100)}%); ajánlott: legfeljebb +10%.")
        val ratio = acwr(inp.loads, today).ratio
        if (ratio != null && ratio > 1.3) fs += Finding("A_ACWR", "warn", "Hirtelen megnőtt az összterhelésed, legyen most könnyebb pár nap.", "Akut/krónikus arány ${num(ratio, 2)}; biztonságos: 0,8–1,3.")
        val hard = runs.map { it.date.take(10) }.toSet() + inp.workouts.filter { it.sets >= 10 }.map { it.date.take(10) }
        var streak = 0
        var i = 0
        while (addDays(today, -i) in hard || (i == 0 && addDays(today, -1) in hard)) {
            if (addDays(today, -i) in hard) streak++
            i++
        }
        if (streak >= 4) fs += Finding("A_RECOVERY", "warn", "Több napja nem volt pihenőnapod: iktass be egyet, az izom pihenés közben épül.", "$streak egymást követő edzésnap; javaslat: legfeljebb 3.")
        val slp = daily.filter { ago(it.date) < 7 }.mapNotNull { it.sleepMin?.toDouble().nz() }
        if (slp.size >= 3 && mean(slp)!! < 390) fs += Finding("A_SLEEP", "info", "Keveset alszol, ez rontja a regenerációt és a fogyást is. Célozz 7–9 órát.", "Az utóbbi ${slp.size} mért éjszaka átlaga ${num(mean(slp)!! / 60)} óra; küszöb: 6,5.")
        val cads = runs.filter { it.type != "INTERVAL" }.mapNotNull { it.avgCadence.nz() }.takeLast(3)
        if (cads.size == 3 && cads.max() < 160) fs += Finding("A_CADENCE", "info", "Próbálj rövidebb, gyorsabb lépésekkel futni: az első cél +5 lépés/perc.", "Az utolsó 3 futás kadenciája ${cads.joinToString(", ") { rint(it).toString() }}; küszöb: 160.")
        val tr = RunAnalysis.z2Trend(runs.map { DatedPace(it.date, it.z2Pace) }, today)
        if (tr != null && tr <= -1) fs += Finding("A_EFF", "good", "Működik az edzés: azonos pulzuson hetente kb. ${num(-tr)} mp/km-rel gyorsulsz.", "A Z2-tempó trendje az utóbbi 8 hétben.")
        val said = inp.log.filter { ago(it.date) in 1..6 }.map { it.ruleId }.toSet()
        return fs.filter { it.severity == "alert" || it.rule !in said }
    }

    fun periodReport(inp: PeriodInput): PeriodReport {
        val n = inp.days
        fun within(d: String, a: Int = 0) = daysBetween(d, inp.date) in a until a + n
        val runs = inp.runs.filter { within(it.date) }
        val wo = inp.workouts.filter { within(it.date) }
        val daily = inp.daily.filter { within(it.date) }
        val dailyPrev = inp.daily.filter { within(it.date, n) }
        val food = inp.food.filter { within(it.date) }
        val km = runs.sumOf { it.distanceM } / 1000
        val kmPrev = inp.runs.filter { within(it.date, n) }.sumOf { it.distanceM } / 1000
        val zones = DoubleArray(5)
        for (r in runs) r.zonesS?.forEachIndexed { i, v -> zones[i] += v }
        val wNow = mean(daily.mapNotNull { it.weightKg.nz() })
        val wPrev = mean(dailyPrev.mapNotNull { it.weightKg.nz() })
        val kcal = mean(food.map { it.kcal })
        val prot = mean(food.map { it.protein })
        val rhr = mean(daily.mapNotNull { it.restingHr.nz() })
        val rhrPrev = mean(dailyPrev.mapNotNull { it.restingHr.nz() })
        val slp = mean(daily.mapNotNull { it.sleepMin?.toDouble().nz() })
        val bloat = mean(daily.mapNotNull { it.bloat?.toDouble().nz() })
        val g = inp.goal
        val a = acwr(inp.loads, inp.date)
        val dw = if (wNow != null && wPrev != null) (wNow - wPrev) / (n / 7.0) else null
        val volume = wo.sumOf { it.volumeKg }
        val fs = mutableListOf(Finding("P_SUM", "info", "${if (n == 7) "A héten" else "A hónapban"} ${runs.size} futás (${num(km)} km) és ${wo.size} edzés volt.",
            "Előző időszak: ${num(kmPrev)} km. Edzésvolumen: ${num(volume, 0)} kg, ${wo.sumOf { it.sets }} sorozat."))
        val todo = mutableListOf<String>()
        if (daily.any { (it.unwell ?: 0) != 0 }) {
            fs += Finding("SAFETY_UNWELL", "alert", "Volt nap, amikor nem voltál jól. Csak panaszmentesen építs tovább; tartós tünetnél menj orvoshoz.", "Napi napló.")
            todo += "Pihenj, amíg teljesen jól nem vagy, utána könnyű héttel kezdj."
        }
        if (a.ratio != null) {
            val why = "7 nap: ${num(a.acute, 0)}, 28 nap heti átlaga: ${num(a.chronic, 0)}; arány ${num(a.ratio, 2)}."
            if (a.ratio > 1.3) {
                fs += Finding("P_ACWR_HIGH", "warn", "A terhelésed gyorsabban nőtt a biztonságosnál.", "$why Biztonságos: 0,8–1,3.")
                todo += "Vegyél vissza kb. 20%-ot a terhelésből, minden futás legyen könnyű."
            } else if (a.ratio < 0.8) {
                fs += Finding("P_ACWR_LOW", "info", "A szokásosnál kevesebbet edzettél.", why)
                todo += "Térj vissza a szokásos edzésszámhoz, de ne pótold be egyszerre a kimaradtakat."
            } else fs += Finding("P_ACWR_OK", "good", "A terhelésed a biztonságos sávban van.", why)
        }
        val tz = zones.sum()
        if (tz > 0 && (zones[0] + zones[1]) / tz < 0.65) {
            fs += Finding("P_POLAR", "warn", "Túl sok a közepes és erős futás.", "Z1–Z2 az idő ${rint((zones[0] + zones[1]) / tz * 100)}%-a; cél: kb. 80%.")
            todo += "Legalább minden második futás maradjon végig Z2-ben."
        }
        if (dw != null) {
            val why = "Átlagsúly ${num(wNow!!)} kg, előtte ${num(wPrev!!)} kg (${if (dw >= 0) "+" else ""}${num(dw, 2)} kg/hét)."
            if (g.primaryGoal == "fat_loss") {
                if (dw < -0.01 * wPrev) {
                    fs += Finding("P_WEIGHT_FAST", "warn", "Túl gyorsan fogysz, ez izomvesztéssel járhat.", "$why Ajánlott: legfeljebb heti 1%.")
                    todo += "Emeld a napi bevitelt 150–200 kcal-lal."
                } else if (dw <= -0.2) fs += Finding("P_WEIGHT_OK", "good", "Jó ütemben fogysz.", why)
                else {
                    fs += Finding("P_WEIGHT_STALL", "info", "A súlyod alig változott.", why)
                    todo += "Mérd pontosan az ételeket egy hétig; ha így sem mozdul, vegyél le napi 100–150 kcal-t."
                }
            } else fs += Finding("P_WEIGHT", "info", "Testsúlytrend.", why)
        }
        if (prot != null && kcal != null && food.size >= min(4, n)) {
            val target = (g.kcalTrain + g.kcalRest) / 2.0
            val why = "Napi átlag ${rint(kcal)} kcal és ${rint(prot)} g fehérje ${food.size} naplózott napból; cél ${rint(target)} kcal és ${g.proteinG} g."
            if (prot < 0.85 * g.proteinG) {
                fs += Finding("P_PROTEIN", "warn", "Kevés a fehérje.", why)
                todo += "Egyél naponta kb. ${rint((g.proteinG - prot) / 5) * 5} g-mal több fehérjét, pl. skyr vagy túró formájában."
            } else if (abs(kcal - target) <= 0.07 * target) fs += Finding("P_FOOD_OK", "good", "Az étrended a célon van.", why)
            else fs += Finding("P_KCAL", "info", "A kalóriabeviteled " + (if (kcal > target) "a cél felett" else "a cél alatt") + " volt.", why)
        }
        if (rhr != null && rhrPrev != null) {
            val d = rhr - rhrPrev
            val why = "Nyugalmi pulzus ${num(rhr)}, előtte ${num(rhrPrev)}."
            if (d >= 4) {
                fs += Finding("P_RHR", "warn", "Emelkedik a nyugalmi pulzusod: fáradtságot jelezhet.", why)
                todo += "Iktass be egy plusz pihenőnapot."
            } else if (d <= -2) fs += Finding("P_RHR_OK", "good", "Csökken a nyugalmi pulzusod, jól regenerálódsz.", why)
        }
        if (slp != null && slp < 420) {
            fs += Finding("P_SLEEP", "info", "Kevés az alvás.", "Átlag ${num(slp / 60)} óra; cél 7–9.")
            todo += "Feküdj le 30 perccel korábban."
        }
        if (bloat != null && bloat >= 3.5) fs += Finding("P_BLOAT", "info", "Gyakran volt puffadásod: nézd meg, melyik ételek után jön.", "Átlagpont ${num(bloat)} az 5-ből.")
        if (todo.isEmpty()) todo += "Folytasd így: a jövő héten legfeljebb 10%-kal több kilométer jöhet."
        return PeriodReport(
            PeriodMetrics(runs.size, rnd(km, 2), rnd(kmPrev, 2), zones.map { rnd(it, 1) }, wo.size, rnd(volume, 1), a, rndN(wNow, 2), rndN(dw, 2), rndN(kcal), rndN(prot, 1), rndN(rhr, 1), rndN(slp), rndN(bloat, 1)),
            fs, todo.take(3))
    }
}
