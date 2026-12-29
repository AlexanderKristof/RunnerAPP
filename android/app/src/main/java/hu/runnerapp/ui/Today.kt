package hu.runnerapp.ui

import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import hu.runnerapp.core.*
import hu.runnerapp.data.*
import kotlinx.coroutines.launch

@Composable
fun TodayScreen() {
    val app = app(); val repo = app.repo; val nav = LocalNav.current; val scope = rememberCoroutineScope(); val snack = LocalSnack.current; val d = LocalData.current
    var menu by remember { mutableStateOf(false) }; val updater = app.updater; val upd by updater.state.collectAsStateWithLifecycle()
    val s = rememberSnapshot(); val t = today()
    val plan by remember(t) { repo.dao.planDays(t, addDays(t, 1)) }.collectAsStateWithLifecycle(emptyList()); val templates by repo.dao.templates().collectAsStateWithLifecycle(emptyList())
    val sets by repo.dao.overrides().collectAsStateWithLifecycle(emptyList()); val shoes = rememberShoes(); var range by androidx.compose.runtime.saveable.rememberSaveable { mutableIntStateOf(7) }
    val asks by produceState<List<Question>>(emptyList(), s, sets, plan) { value = repo.questions() }
    val logs by remember(t) { repo.dao.foodLogs(t) }.collectAsStateWithLifecycle(emptyList()); val look = rememberLookup(); val target = targetFor(t)
    Screen("Ma", false, actions = {
        SyncChip()
        AssistButton()
        Box { // a menü a gombjához igazodik
            IconButton({ menu = true }) { Icon(Icons.Rounded.Person, "Profil és beállítások") }
            DropdownMenu(menu, { menu = false }) { listOf("daily" to "Napi adatok", "sleep" to "Alvás", "profile" to "Profil", "goals" to "Célok", "shoes" to "Cipőid", "breaks" to "Szünetek és ünnepek", "settings" to "Beállítások").forEach { (r, l) -> DropdownMenuItem({ Text(l) }, { menu = false; nav.navigate(r) }) } }
        }
    }) {
        if (s == null) return@Screen
        val p = plan.firstOrNull { it.date == t }
        if (upd.found != null) item { Tile(title = "Új verzió: ${upd.found!!.version}") { UpdateButton(upd, updater) } }
        wide { SummaryTile(s, range) { range = it } }
        item {
            Tile(brush = LocalAccent.current.brush) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                    CompositionLocalProvider(LocalContentColor provides MaterialTheme.colorScheme.onSurface) { PlanIcon(p?.type ?: "REST", p?.status == "done") }
                    Column(Modifier.weight(1f)) { Text(p?.title(templates) ?: "Nincs mára terv", style = MaterialTheme.typography.titleLarge); if (p?.type == "RUN") parse<RunPlan>(p.run_plan)?.let { Text(it.summary()) } else if (p?.type == "REST") Text("Pihenj, vagy sétálj egyet.") }
                }
                val need by produceState<TimeNeed?>(null, p, sets, s) { value = repo.timeNeed(p?.takeIf { it.status != "done" }) }
                need?.let { Text(it.text(p?.type == "RUN"), style = MaterialTheme.typography.bodyMedium) }
                if (s.unwell()) Text("Betegséget vagy fájdalmat jeleztél: ma inkább pihenj.")
                when { p == null -> BigButton("Heti terv megnyitása", light = true) { nav.navigate("plan") }; p.status == "done" -> Text("Megvan, szép munka!")
                    p.type == "RUN" -> BigButton("Futás indítása", icon = Icons.Rounded.PlayArrow, light = true) { nav.navigate("record") }
                    p.type == "WORKOUT" -> BigButton("Edzés indítása", icon = Icons.Rounded.PlayArrow, light = true) { scope.launch { nav.navigate("workout/${repo.startWorkout(p.template_id)}") } } }
                plan.firstOrNull { it.date > t }?.let { Text("Holnap: ${it.title(templates)}", style = MaterialTheme.typography.bodyMedium) }
            }
        }
        item { RunTodayTile(s, p, templates) }
        asks.take(2).forEach { q -> item(q.key) { QuestionTile(q) } }
        item { NotifyTile() }
        item {
            val advice by produceState<List<Finding>?>(null, s) { value = repo.advice() }
            advice?.takeIf { it.isNotEmpty() }?.let { a -> Tile(title = "Napi tanács") { Findings(a, 3) } }
        }
        target?.let { (kcal, goal) -> item {
            val tot = Nutrition.total(logs.filter { it.date == t }.mapNotNull(look))
            Tile(title = "Mai étkezés", onClick = { nav.navigate("food") }) {
                Progress("Kalória", tot.kcal, kcal.toDouble(), "kcal", d.blue); Progress("Fehérje", tot.protein, goal.protein_g.toDouble(), "g", d.orange)
                val missing = mainSlots().filter { (k, _) -> logs.none { it.date == t && it.slot == k } }
                val fs by produceState<List<Finding>>(emptyList(), logs, kcal, goal, LocalConfig.current) { value = repo.foodReport(t) }
                Findings(fs.filter { it.section != "missing" }, 1)
                Muted(if (missing.isEmpty()) "Minden étkezés naplózva." else "Még nincs naplózva: ${missing.joinToString(", ") { it.second.lowercase() }}.")
            }
        } }
        item { SleepTile(s) }
        item { IdeasTile() }
        item {
            val day = s.daily.firstOrNull { it.date == t }; var w by remember(day?.weight_kg) { mutableStateOf(day?.weight_kg?.let { num(it) } ?: "") }
            Tile(title = "Napi adatok", trailing = { TextButton({ nav.navigate("daily") }) { Text("Részletek") } }) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    NumField(w, "Reggeli súly", Modifier.weight(1f), "kg", true) { w = it }
                    FilledTonalButton({ w.dbl()?.takeIf { it in 30.0..300.0 }?.let { scope.launch { repo.saveWeight(it); snack("Súly mentve.") } } ?: snack("Ez a súly nem tűnik jónak.") }, enabled = w.isNotBlank() && w.dbl() != day?.weight_kg) { Text("Mentés") }
                }
                StatGrid(listOfNotNull(day?.steps?.let { num(it.toDouble(), 0) to "lépés" }, day?.sleep_min?.let { "${it / 60} ó ${it % 60} p" to "alvás" }, day?.resting_hr?.let { num(it, 0) to "nyugalmi pulzus" }))
            }
        }
        s.runs.firstOrNull()?.let { r -> item { LastRun(r) } }
        item { RecordsTile(s) }
        if (shoes.any { it.shoe.retired == 0 }) item { ShoesTile(shoes) }
        item { HolidaysTile() }
    }
}

@Composable
private fun LastRun(r: Run) {
    val repo = repo(); val nav = LocalNav.current
    val rep by repo.dao.report(uid("report", "RUN:${r.id}")).collectAsStateWithLifecycle(null)
    Tile(title = "Legutóbbi futás", onClick = { nav.navigate("run/${r.id}") }) {
        Text("${num(r.distance_m / 1000, 2)} km · ${r.pace()} /km" + (r.avg_hr?.let { " · ${num(it, 0)} bpm" } ?: ""), style = MaterialTheme.typography.titleLarge)
        Muted("${relDate(localDate(r.start_time)).replaceFirstChar { it.uppercase() }}, ${typeHu(r.run_type).lowercase()}")
        parse<RunReport>(rep?.findings)?.let { x -> if (x.title.isNotEmpty()) Text(x.title, style = MaterialTheme.typography.titleMedium); x.findings.filter { it.main && it.section != "next" }.take(2).forEach { FindingRow(it) }; x.findings.firstOrNull { it.section == "next" }?.let { FindingRow(it) } }
    }
}

@Composable
fun DailyScreen() {
    val app = app(); val repo = app.repo; val scope = rememberCoroutineScope(); val snack = LocalSnack.current; val c = LocalData.current; val nav = LocalNav.current
    var date by remember { mutableStateOf(today()) }
    val all by repo.dao.daily().collectAsStateWithLifecycle(null); val goal by repo.dao.goal().collectAsStateWithLifecycle(null)
    val list = all ?: return
    val x = list.firstOrNull { it.date == date }
    Screen("Napi adatok") {
        item { DateButton(date, "Nap", Modifier.fillMaxWidth()) { date = it } }
        item { key(date) {
            fun n(v: Double?) = v?.let { num(it).replace(" ", "") }.orEmpty()
            var w by remember { mutableStateOf(n(x?.weight_kg)) }; var st by remember { mutableStateOf(x?.steps?.toString().orEmpty()) }; var sl by remember { mutableStateOf(n(x?.sleep_min?.div(60.0))) }; var hr by remember { mutableStateOf(n(x?.resting_hr)) }
            var bl by remember { mutableStateOf(x?.bloat_1_5) }; var un by remember { mutableStateOf(x?.unwell == 1) }; var note by remember { mutableStateOf(x?.note.orEmpty()) }
            Tile {
                Fields({ m -> NumField(w, "Reggeli súly", m, "kg", true) { w = it } }, { m -> NumField(st, "Lépések", m) { st = it } })
                Fields({ m -> NumField(sl, "Alvás", m, "óra", true) { sl = it } }, { m -> NumField(hr, "Nyugalmi pulzus", m, "bpm") { hr = it } })
                Text("Puffadás (1: semmi, 5: erős)"); ChipRow((1..5).map { it to "$it" }, { bl == it }) { bl = if (bl == it) null else it }
                SwitchRow("Beteg vagyok, vagy fáj valamim", "A Coach ilyenkor pihenést javasol.", un) { un = it }
                TextIn(note, "Megjegyzés", lines = 2) { note = it }
                BigButton("Mentés") {
                    val kg = w.dbl(); if (kg != null && kg !in 30.0..300.0) { snack("Ez a súly nem tűnik jónak."); return@BigButton }
                    scope.launch { repo.editDaily(date) { it.copy(weight_kg = kg, steps = st.dbl()?.toInt(), sleep_min = sl.dbl()?.let { h -> rint(h * 60) }, resting_hr = hr.dbl(), bloat_1_5 = bl, unwell = if (un) 1 else 0, note = note) }; snack("Mentve.") }
                }
                TextButton({ nav.navigate("health") }) { Text("Az óra adatai: lépés, alvás, pulzus") }
            }
        } }
        item { WeightTile(list.mapNotNull { r -> r.weight_kg?.takeIf { it > 0 }?.let { r.date to it } }, goal) }
        val days = (13 downTo 0).map { addDays(today(), -it) }; val by = list.associateBy { it.date }
        if (days.any { by[it]?.steps != null }) item { Tile(title = "Lépések") { BarChart(days.map { huDate(it) to (by[it]?.steps ?: 0).toDouble() }, fmt = { num(it, 0) }) } }
        if (days.any { by[it]?.sleep_min != null }) item { Tile(title = "Alvás", trailing = { TextButton({ nav.navigate("sleep") }) { Text("Részletek") } }) { BarChart(days.map { huDate(it) to (by[it]?.sleep_min ?: 0) / 60.0 }, fmt = { "${num(it)} ó" }, color = c.aqua) } }
    }
}
