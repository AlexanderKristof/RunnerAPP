package hu.runnerapp.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Flag
import androidx.compose.material.icons.rounded.Insights
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import hu.runnerapp.core.*
import hu.runnerapp.data.*
import kotlin.math.max
import kotlinx.coroutines.launch

/** 7 napos mozgóátlag a megadott napokra (hiányzó napokat kihagyva). */
fun movingAverage(xs: List<Pair<String, Double>>, n: Int = 7): List<Pair<String, Double>> = xs.map { (d, _) -> d to xs.filter { daysBetween(it.first, d) in 0 until n }.map { it.second }.average() }

private val TABS = listOf("Áttekintés", "Állóképesség", "Gyorsaság", "Erő", "Fogyás", "Tanítás")
private val TAB_GOAL = listOf(null, "endurance", "speed", "strength", "fat_loss", null)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun CoachScreen(first: Int = 0) {
    val pager = rememberPagerState(first) { TABS.size }; val scope = rememberCoroutineScope()
    val s = rememberSnapshot()
    Column(Modifier.fillMaxSize().statusBarsPadding()) {
        Row(Modifier.padding(20.dp, 8.dp, 12.dp, 0.dp), verticalAlignment = Alignment.CenterVertically) { Text("Coach", Modifier.weight(1f), style = MaterialTheme.typography.headlineMedium); AssistButton() }
        PrimaryScrollableTabRow(pager.currentPage, edgePadding = 12.dp, containerColor = MaterialTheme.colorScheme.surface) { TABS.forEachIndexed { i, t -> Tab(pager.currentPage == i, { scope.launch { pager.animateScrollToPage(i) } }, text = { Text(t, maxLines = 1, softWrap = false) }) } }
        HorizontalPager(pager, Modifier.fillMaxSize(), key = { it }) { i ->
            CardGrid(Modifier.fillMaxSize(), padding = PaddingValues(16.dp, 12.dp, 16.dp, 32.dp)) {
                if (s == null) return@CardGrid
                when (i) { 0 -> overview(s); 1 -> endurance(s); 2 -> speed(s); 3 -> strength(s); 4 -> fatLoss(s); 5 -> { item { TeachTile() }; item { TaughtTile() } } }
            }
        }
    }
}

/** Az elsődleges cél átállítása és a következő, célhoz illő edzés. */
@Composable
private fun GoalHeader(s: Snapshot, goal: String, kinds: Set<String>?, workout: Boolean = false) {
    val repo = repo(); val scope = rememberCoroutineScope(); val snack = LocalSnack.current; val nav = LocalNav.current
    val days by remember { repo.dao.planDays(today(), addDays(today(), 7)) }.collectAsStateWithLifecycle(emptyList())
    val templates by repo.dao.templates().collectAsStateWithLifecycle(emptyList())
    val g = s.goal ?: return
    val next = days.firstOrNull { d -> d.status != "done" && if (workout) d.type == "WORKOUT" else d.type == "RUN" && (kinds == null || parse<RunPlan>(d.run_plan)?.kind in kinds) }
    // az elsődleges cél kék, a további célok lilák
    val main = g.primary_goal == goal; val second = goal in strings(g.secondary_goals); val c = MaterialTheme.colorScheme
    Tile(color = if (main) c.primaryContainer else if (second) c.secondaryContainer else c.surfaceContainer) {
        if (main || second) Text(if (main) "Elsődleges cél" else "További cél", Modifier.background(if (main) LocalAccent.current.strong else LocalAccent.current.strong2, MaterialTheme.shapes.small).padding(12.dp, 4.dp), color = LocalAccent.current.on, style = MaterialTheme.typography.labelLarge)
        Text("Következő lépés", style = MaterialTheme.typography.titleMedium)
        if (next != null) { Text("${relDate(next.date).replaceFirstChar { it.uppercase() }}: ${next.title(templates)}", style = MaterialTheme.typography.titleLarge); parse<RunPlan>(next.run_plan)?.takeIf { next.type == "RUN" }?.let { Text(it.summary()); if (it.note.isNotEmpty()) Text(it.note, style = MaterialTheme.typography.bodyMedium) } }
        else Text(if ((workout && g.mode == "RUN") || (!workout && g.mode == "STRENGTH")) "A mostani módban nincs ilyen edzés a tervben." else "A következő egy hétben nincs ilyen edzés a tervben.")
        Row {
            if (next == null && ((workout && g.mode == "RUN") || (!workout && g.mode == "STRENGTH"))) Button({ scope.launch { repo.saveGoal(g.copy(mode = "BOTH")); snack("Mostantól futás és edzés is lesz a tervben.") } }) { Text("Futás + edzés mód") }
            else if (g.primary_goal != goal && Conf.find("goals", goal) != null) Button({ scope.launch { val f = loadForm(repo, goal); repo.saveGoal(f); snack("Az elsődleges cél: ${goalHu(goal)}. A heti terv és a napi célok frissültek.") } }) { Icon(Icons.Rounded.Flag, null); Text(" Legyen ez az elsődleges cél") }
            else TextButton({ nav.navigate("goals") }) { Icon(Icons.Rounded.Flag, null, Modifier.size(18.dp)); Text(" Célok módosítása") }
        }
    }
}

/** A meglévő cél új elsődleges céllal; a napi célértékek újraszámolva, ha nem kézzel adták meg. */
private suspend fun loadForm(repo: Repo, primary: String): Goal {
    val s = repo.snapshot(); val g = s.goal!!; val p = s.profile!!
    val sec = (strings(g.secondary_goals) + g.primary_goal).distinct().filter { it != primary }
    val t = repo.computeTargets(p.sex, p.birth_year, p.height_cm, s.weight, p.weekly_sessions, primary)
    val x = g.copy(primary_goal = primary, secondary_goals = CoreJson.encodeToString(kotlinx.serialization.serializer(), sec))
    return if (g.manual_targets != 0) x else x.copy(kcal_train = t.kcalTrain, kcal_rest = t.kcalRest, protein_g = t.proteinG, carbs_g = t.carbsG, fat_g = t.fatG)
}

private fun Cells.overview(s: Snapshot) {
    item {
        val repo = repo(); val advice by produceState<List<Finding>?>(null, s.runs.size, s.sessions.size) { value = repo.advice() }
        Tile(title = "Mai tanácsok") { val a = advice; if (a == null) Muted("…") else if (a.isEmpty()) Muted("Ma nincs külön teendő, haladj a terv szerint.") else Findings(a) }
    }
    item {
        val d = LocalData.current; val loads = remember(s) { s.loads() }
        val a = remember(loads) { Coach.acwr(loads, today()) }
        Tile(title = "Terhelési arány") {
            val r = a.ratio
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(r?.let { num(it, 2) } ?: "–", style = MaterialTheme.typography.displaySmall); Spacer(Modifier.width(14.dp))
                Text(if (r == null) "Legalább két hét edzés kell hozzá." else if (r > Conf.v("acwr_high") + 0.2) "Hirtelen sok lett. Pihenj, mielőtt megsérülsz." else if (r > Conf.v("acwr_high")) "Kicsit sok, a hét hátralévő része legyen könnyebb." else if (r < Conf.v("acwr_low")) "Kevesebbet edzel a megszokottnál, van tartalékod." else "Biztonságos sávban vagy.", Modifier.weight(1f))
            }
            val pts = remember(loads) { (27 downTo 0).map { i -> addDays(today(), -i) }.map { x -> epoch(x) to Coach.acwr(loads.filter { it.date <= x }, x).ratio } }
            if (pts.any { it.second != null }) LineChart(listOf(Line("Arány", pts, d.blue)), yFmt = { num(it) }, xFmt = epochFmt, xDates = true, refs = listOf(Ref("felső határ", Conf.v("acwr_high")), Ref("alsó határ", Conf.v("acwr_low"))), height = 140.dp)
            Muted("Az utolsó 7 nap terhelése a 28 napos átlaghoz képest. ${num(Conf.v("acwr_low"))} és ${num(Conf.v("acwr_high"))} között a legkisebb a sérülésveszély.")
        }
    }
    item { WeekPlanCard() }
    item {
        val repo = repo(); val nav = LocalNav.current; val scope = rememberCoroutineScope(); val snack = LocalSnack.current
        val reports by repo.dao.reports().collectAsStateWithLifecycle(emptyList())
        Tile(title = "Jelentések") {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                listOf("WEEK" to "Heti jelentés", "MONTH" to "Havi jelentés").forEach { (k, l) -> FilledTonalButton({ scope.launch { if (repo.periodReport(k, today()) != null) nav.navigate("report/${uid("report", "$k:${today()}")}") else snack("Előbb állíts be célt.") } }) { Text(l) } }
            }
            reports.filter { it.scope == "WEEK" || it.scope == "MONTH" }.take(6).forEach { r -> ListRow(if (r.scope == "WEEK") "Heti jelentés" else "Havi jelentés", "${huDate(r.date)}-ig") { nav.navigate("report/${r.id}") } }
        }
    }
}

/** A feltételnek megfelelő futástípusok kódjai. */
private fun runKinds(f: (Obj) -> Boolean) = Conf.items("run_types").filter { Conf.isRun(it.s("code")!!) && f(it) }.map { it.s("code")!! }.toSet()

private fun weeks(n: Int = 8) = (n - 1 downTo 0).map { addDays(monday(), -7 * it) }

private fun Cells.endurance(s: Snapshot) {
    item { GoalHeader(s, "endurance", runKinds { !it.b("hard") }) }
    item {
        Tile(title = "Z2-idő hetente") {
            val w = weeks(); BarChart(w.map { m -> huDate(m) to s.runs.filter { monday(localDate(it.start_time)) == m }.sumOf { s.metricsOf(it).zonesS?.getOrNull(1) ?: 0.0 } / 60 }, fmt = { num(it, 0) }, color = LocalData.current.zones[1], title = "perc a Z2-ben")
            Muted("Ez építi az alapállóképességet. Csak a pulzussal mért futások számítanak.")
        }
    }
    item {
        Tile(title = "Hosszú futás") {
            val w = weeks(); val v = w.map { m -> huDate(m) to (s.runs.filter { monday(localDate(it.start_time)) == m }.maxOfOrNull { it.distance_m } ?: 0.0) / 1000 }
            BarChart(v, title = "a hét leghosszabb futása, km")
            v.maxOf { it.second }.takeIf { it > 0 }?.let { Muted("Az utóbbi 8 hét leghosszabbja ${num(it)} km. Hetente legfeljebb 10–15%-kal nyújtsd.") }
        }
    }
    item {
        val t = RunAnalysis.z2Trend(s.runs.map { DatedPace(localDate(it.start_time), s.metricsOf(it).z2Pace) }, today())
        Tile(title = "Aerob hatékonyság") {
            LineChart(listOf(Line("Z2-tempó", s.runsAsc.mapNotNull { r -> s.metricsOf(r).z2Pace?.let { epoch(localDate(r.start_time)) to it } }, LocalData.current.pace, dots = true)), yFmt = { pace(it) }, seconds = true, invertY = true, xFmt = epochFmt, xDates = true, unit = " /km")
            Text(if (t == null) "Három pulzussal mért futás után itt látod, gyorsulsz-e azonos pulzuson." else if (t < -0.5) "Hetente ${num(-t)} mp/km-rel gyorsulsz azonos pulzuson." else if (t > 0.5) "Hetente ${num(t)} mp/km-rel lassulsz azonos pulzuson. Több pihenés vagy több könnyű futás segíthet." else "Azonos pulzuson nagyjából ugyanolyan gyors vagy.")
        }
    }
}

private fun Cells.speed(s: Snapshot) {
    item { GoalHeader(s, "speed", runKinds { it.b("hard") }) }
    item {
        val t = s.est5k()
        Tile(title = "Becsült idők most") {
            StatGrid(distances("predict").map { (_, l, m) -> m to l }.map { (m, l) -> clock(Profile.riegel(t, 5000.0, m)) to l }, 4)
            parse<TargetEvent>(s.goal?.target_event)?.let { e ->
                val left = daysBetween(today(), e.date); val now = Profile.riegel(t, 5000.0, e.distanceM)
                HorizontalDivider()
                Text("Célverseny: ${num(e.distanceM / 1000)} km, ${huDate(e.date)}" + if (left >= 0) " (még $left nap)" else "", style = MaterialTheme.typography.titleMedium)
                e.timeS?.let { g -> Text(if (now <= g) "A célidő (${clock(g.toDouble())}) már most reális, a becslésed ${clock(now)}." else "A célidő ${clock(g.toDouble())}, a becslésed ${clock(now)}: még ${num((now - g) / (e.distanceM / 1000), 0)} mp/km a különbség.") }
            }
        }
    }
    item {
        Tile(title = "Legjobb 1 km futásonként") {
            LineChart(listOf(Line("1 km", s.runsAsc.mapNotNull { r -> s.metricsOf(r).bestEfforts["1000"]?.let { epoch(localDate(r.start_time)) to it } }, LocalData.current.pace, dots = true)), yFmt = { clock(it) }, seconds = true, invertY = true, xFmt = epochFmt, xDates = true)
        }
    }
    item {
        val z = Profile.paceZones(s.est5k())
        Tile(title = "Tempózónáid") {
            listOf("easy" to "Könnyű", "tempo" to "Tempófutás", "interval" to "Intervall (800–1000 m)", "rep" to "Rövid ismétlés (400 m)").forEach { (k, l) -> Row(Modifier.padding(vertical = 3.dp)) { Text(l, Modifier.weight(1f)); Text("${pace(z.getValue(k)[0].toDouble())}–${pace(z.getValue(k)[1].toDouble())} /km") } }
            Muted("A legutóbbi futásaidból számolva, magától frissül.")
        }
    }
    item {
        val repo = repo(); val nav = LocalNav.current; val quality = s.runs.filter { Conf.runType(s.actual(it)).b("hard") }.take(5)
        Tile(title = "Gyors edzéseid") { if (quality.isEmpty()) Muted("Még nincs tempó- vagy intervallfutásod.") else quality.forEach { r -> RunRow(r) { nav.navigate("run/${r.id}") } } }
    }
}

private fun Cells.strength(s: Snapshot) {
    item { GoalHeader(s, "strength", null, true) }
    item {
        val week = remember(s) { val ids = s.sessions.filter { daysBetween(it.date, today()) in 0..6 }.map { it.id }; Strength.muscleSets(ids.flatMap { s.setsBySession[it].orEmpty() }.groupBy { it.exercise_id }.mapNotNull { (id, x) -> s.exercises[id]?.let { MuscleItem(it.pattern, strings(it.primary_muscles), strings(it.secondary_muscles), x.size.toDouble()) } }) }
        val d = LocalData.current
        Tile(title = "Sorozatok izomcsoportonként, 7 nap") {
            if (week.isEmpty()) Muted("Ezen a héten még nem naplóztál edzést.")
            MUSCLES.forEach { (k, l) -> week[k]?.let { v -> Progress(l, v, Conf.v("muscle_goal_sets"), "sorozat", d.blue) } }
            Muted("Izomnöveléshez heti 10–20 sorozat jó célszám, szinten tartáshoz 4–6 is elég. A segítő izom fél sorozatot kap.")
            Findings(Strength.balance(s.recentMuscles()))
        }
    }
    item {
        val nav = LocalNav.current
        val prog = remember(s) {
            s.exercises.values.mapNotNull { e ->
                val h = s.sessions.filter { daysBetween(it.date, today()) <= Conf.v("baseline_days") }.sortedBy { it.start_time }.mapNotNull { x -> s.setsBySession[x.id]?.filter { it.exercise_id == e.id }?.takeIf { it.isNotEmpty() }?.let { Strength.stats(it.map { q -> q.core() }, e.measure_type) } }
                if (h.size < 2 || h.first().best <= 0) null else Triple(e, h, (h.last().best / h.first().best - 1) * 100)
            }.sortedByDescending { it.second.size }.take(12)
        }
        Tile(title = "Fejlődés gyakorlatonként, ${Conf.n("baseline_days") / 7} hét") {
            if (prog.isEmpty()) Muted("Ugyanannak a gyakorlatnak a második alkalma után jelenik meg.")
            prog.forEach { (e, h, p) -> val u = if (e.measure_type == "time") "mp" else if (h.last().e1rm != null) "kg 1RM" else "ism."; ListRow(e.name, "${num(h.first().best)} → ${num(h.last().best)} $u · ${h.size} alkalom", { PoseThumb(e, 44) }, { Text((if (p > 0) "+" else "") + "${num(p, 0)}%", style = MaterialTheme.typography.titleMedium) }) { nav.navigate("exercise/${e.id}") } }
        }
    }
    item {
        Tile(title = "Heti volumen") { val w = weeks(); val v = s.workoutDays(); BarChart(w.map { m -> huDate(m) to v.filter { monday(it.date) == m }.sumOf { it.sets }.toDouble() }, title = "sorozat hetente", fmt = { num(it, 0) }) }
    }
}

private fun Cells.fatLoss(s: Snapshot) {
    val w = s.daily.mapNotNull { d -> d.weight_kg?.takeIf { it > 0 }?.let { d.date to it } }
    item { GoalHeader(s, "fat_loss", null, s.goal?.mode == "STRENGTH") }
    item { WeightTile(w, s.goal) }
    item {
        val repo = repo(); val d = LocalData.current
        val food by produceState<List<FoodDay>>(emptyList(), s) { value = repo.foodDays(addDays(today(), -55)) }
        Tile(title = "Kalória és testsúly hetente") {
            val ws = weeks()
            val kcal = ws.map { m -> food.filter { monday(it.date) == m }.map { it.kcal }.ifEmpty { listOf(0.0) }.average() }
            BarChart(ws.mapIndexed { i, m -> huDate(m) to kcal[i] }, title = "napi átlag kcal", fmt = { num(it, 0) }, ref = s.goal?.let { Ref("cél", (it.kcal_train + it.kcal_rest) / 2.0) })
            LineChart(listOf(Line("Átlagsúly", ws.map { m -> epoch(m) to w.filter { monday(it.first) == m }.map { it.second }.takeIf { it.isNotEmpty() }?.average() }, d.blue, dots = true)), title = "heti átlagsúly", yFmt = { num(it) }, xFmt = epochFmt, xDates = true, unit = " kg", height = 130.dp)
            Muted("Csak a naplózott napok számítanak az átlagba.")
        }
    }
}

@Composable
fun WeightTile(w: List<Pair<String, Double>>, goal: Goal?) {
    val d = LocalData.current
    Tile(title = "Súlytrend") {
        val last = w.filter { daysBetween(it.first, today()) <= 90 }
        if (last.size < 2) { Muted("Két mérés után jelenik meg. A reggeli súlyt a Napi adatok képernyőn írhatod be."); return@Tile }
        val ma = movingAverage(last)
        LineChart(listOf(Line("mért", last.map { epoch(it.first) to it.second }, d.blue.copy(alpha = 0.4f)), Line("7 napos átlag", ma.map { epoch(it.first) to it.second }, d.orange)), yFmt = { num(it) }, xFmt = epochFmt, xDates = true, unit = " kg")
        val m = ma.filter { daysBetween(it.first, today()) <= 28 }
        val per = slope(m.map { epoch(it.first) }, m.map { it.second })?.times(7)
        if (per != null && m.size >= 7) {
            val pct = -per / m.last().second * 100
            Text("Heti változás: ${if (per > 0) "+" else ""}${num(per, 2)} kg." + if (goal?.primary_goal != "fat_loss") "" else if (pct > Conf.v("loss_max_pct")) " Ez gyors, izmot is veszíthetsz: egyél kicsit többet." else if (-per >= Conf.v("loss_min_kg")) " Jó ütem az izom megtartásához." else " A fogyáshoz ez kevés: pontosítsd a naplózást, vagy vegyél vissza egy keveset.")
        }
    }
}
