package hu.runnerapp.ui

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.DirectionsRun
import androidx.compose.material.icons.automirrored.rounded.DirectionsWalk
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowLeft
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowRight
import androidx.compose.material.icons.rounded.BeachAccess
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.UploadFile
import androidx.compose.material.icons.rounded.FitnessCenter
import androidx.compose.material.icons.rounded.Hotel
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import hu.runnerapp.core.*
import hu.runnerapp.data.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

fun typeHu(kind: String) = when (kind) { "REST" -> "Pihenő"; "WORKOUT" -> "Edzés"; else -> Conf.runType(kind).s("name")!!.replaceFirstChar { it.uppercase() } }
/** A választható típusok kódjai (a beállításokban szerkeszthetők). */
fun runTypes(walk: Boolean = true) = Conf.items("run_types").filter { walk || !it.b("walk") }.map { it.s("code")!! }
/** Rekord- és versenytávok: kulcs, név, méter. flag: record vagy predict. */
fun distances(flag: String) = Conf.items("race_distances").filter { it.b(flag) }.map { Triple(it.s("code")!!, it.s("name")!!, it.d("distance_m")!!) }
fun RunPlan.summary() = "${num(distanceKm)} km · ${hu.runnerapp.core.pace(pace[0].toDouble())}–${hu.runnerapp.core.pace(pace[1].toDouble())} /km · ${hr[0]}–${hr[1]} bpm"

fun PlanRow.title(templates: List<WorkoutTemplate>): String = when (type) {
    "RUN" -> parse<RunPlan>(run_plan)?.let { typeHu(it.kind) } ?: "Futás"
    "WORKOUT" -> templates.firstOrNull { it.id == template_id }?.name ?: "Edzés"
    else -> "Pihenőnap"
}

@Composable
fun PlanIcon(type: String, done: Boolean) {
    val c = MaterialTheme.colorScheme
    val (icon, bg) = when (type) { "RUN" -> Icons.AutoMirrored.Rounded.DirectionsRun to c.primaryContainer; "WALK" -> Icons.AutoMirrored.Rounded.DirectionsWalk to c.secondaryContainer; "WORKOUT" -> Icons.Rounded.FitnessCenter to c.tertiaryContainer; else -> Icons.Rounded.Hotel to c.surfaceContainerHighest }
    Box(Modifier.size(40.dp).clip(CircleShape).background(if (done) LocalData.current.good else bg), Alignment.Center) { Icon(if (done) Icons.Rounded.Check else icon, null, tint = if (done) androidx.compose.ui.graphics.Color.White else c.onSurface) }
}

@Composable
fun PlanDayRow(d: PlanRow, templates: List<WorkoutTemplate>, onClick: () -> Unit) {
    val note = when (d.status) { "done" -> "kész"; "moved" -> "ide került át"; "missed" -> "átütemezve"; else -> if (d.edited != 0) "kézzel módosítva" else null }
    ListRow("${DAYS[dayIndex(d.date)].replaceFirstChar { it.uppercase() }} · ${d.title(templates)}", listOfNotNull(parse<RunPlan>(d.run_plan)?.takeIf { d.type == "RUN" }?.summary(), note).joinToString("\n"), { PlanIcon(d.type, d.status == "done") }, onClick = onClick)
}

fun dayIndex(date: String) = java.time.LocalDate.parse(date).dayOfWeek.value - 1

/** Egy nap átírása: pihenő, sablon vagy futás, illetve csere a hét egy másik napjával. */
@Composable
fun PlanDaySheet(day: PlanRow, week: List<PlanRow>, onDismiss: () -> Unit) {
    val repo = repo(); val scope = rememberCoroutineScope(); val snack = LocalSnack.current
    val templates by repo.dao.templates().collectAsStateWithLifecycle(emptyList())
    val old = parse<RunPlan>(day.run_plan)
    var type by remember { mutableStateOf(day.type) }
    var tpl by remember { mutableStateOf(day.template_id) }
    var kind by remember { mutableStateOf(old?.kind ?: "EASY") }
    var km by remember { mutableStateOf(num(old?.distanceKm ?: 5.0)) }
    Sheet(onDismiss) {
        Text(huDate(day.date, true), style = MaterialTheme.typography.titleLarge)
        old?.takeIf { day.type == "RUN" }?.let { Text(it.summary()); if (it.note.isNotEmpty()) Muted(it.note) }
        ChipRow(listOf("RUN" to "Futás", "WORKOUT" to "Edzés", "REST" to "Pihenő"), { type == it }) { type = it }
        if (type == "WORKOUT") ChipFlow(templates.map { it.id to it.name }, { tpl == it }) { tpl = it }
        if (type == "RUN") {
            ChipFlow(runTypes(false).map { it to typeHu(it) }, { kind == it }) { kind = it }
            NumField(km, "Táv", Modifier.fillMaxWidth(), "km", true) { km = it }
        }
        BigButton("Mentés", enabled = type == "REST" || (type == "WORKOUT" && tpl != null) || (type == "RUN" && (km.dbl() ?: 0.0) > 0)) {
            scope.launch {
                val rp = if (type == "RUN") repo.snapshot().let { s -> Planner.buildRun(kind, km.dbl()!!, Profile.paceZones(s.est5k()), s.bounds) } else null
                repo.setPlanDay(PlanDay(day.date, type, null, tpl.takeIf { type == "WORKOUT" }, rp)); onDismiss()
            }
        }
        val others = week.filter { it.date != day.date && it.date >= today() && it.status != "done" }
        if (day.status != "done" && others.isNotEmpty()) {
            Text("Csere másik nappal", style = MaterialTheme.typography.titleMedium)
            ChipFlow(others.map { it to "${DAYS_SHORT[dayIndex(it.date)]} · ${it.title(templates)}" }, { false }) { o ->
                scope.launch { repo.setPlanDay(day.core().copy(date = o.date)); repo.setPlanDay(o.core().copy(date = day.date)); snack("Megcserélve."); onDismiss() }
            }
        }
    }
}

@Composable
fun WeekPlanCard(start: String = monday(), title: String = "Heti terv") {
    val repo = repo()
    val nav = LocalNav.current
    val days by remember(start) { repo.dao.planDays(start, addDays(start, 6)) }.collectAsStateWithLifecycle(emptyList())
    val templates by repo.dao.templates().collectAsStateWithLifecycle(emptyList())
    var edit by remember { mutableStateOf<PlanRow?>(null) }
    Tile(title = title, trailing = { TextButton({ nav.navigate("plan") }) { Text("Részletek") } }) {
        if (days.isEmpty()) Muted("Ehhez a héthez még nincs terv.")
        days.forEach { d -> PlanDayRow(d, templates) { edit = d } }
    }
    edit?.let { PlanDaySheet(it, days) { edit = null } }
}

@Composable
fun PlanScreen() {
    val repo = repo(); val scope = rememberCoroutineScope(); val snack = LocalSnack.current
    var start by remember { mutableStateOf(monday()) }
    val days by remember(start) { repo.dao.planDays(start, addDays(start, 6)) }.collectAsStateWithLifecycle(emptyList())
    val plans by repo.dao.generatedPlans().collectAsStateWithLifecycle(emptyList())
    val templates by repo.dao.templates().collectAsStateWithLifecycle(emptyList())
    var edit by remember { mutableStateOf<PlanRow?>(null) }
    var ask by remember { mutableStateOf(false) }
    val nav = LocalNav.current; val ctx = androidx.compose.ui.platform.LocalContext.current; var file by remember { mutableStateOf<PlanFileData?>(null) }
    val open = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { u ->
        if (u != null) scope.launch {
            runCatching { withContext(Dispatchers.IO) { PlanFile.parse(ctx.contentResolver.openInputStream(u)!!.use { PlanFile.read(it) }) } }
                .onSuccess { if (it.days.isEmpty()) snack("Nem találtam napokra bontott tervet a fájlban.") else file = it }.onFailure { snack("Nem sikerült: ${it.message ?: "hibás fájl"}.") }
        }
    }
    val gen = plans.firstOrNull { it.week_start == start }
    Screen("Heti terv", actions = {
        IconButton({ nav.navigate("breaks") }) { Icon(Icons.Rounded.BeachAccess, "Szünetek és ünnepek") }
        IconButton({ open.launch(arrayOf("application/vnd.openxmlformats-officedocument.spreadsheetml.sheet", "application/octet-stream")) }) { Icon(Icons.Rounded.UploadFile, "Terv beolvasása Excelből") }
        if (start >= monday()) IconButton({ ask = true }) { Icon(Icons.Rounded.Refresh, "Újragenerálás") } }) {
        item {
            Row(verticalAlignment = Alignment.CenterVertically) {
                IconButton({ start = addDays(start, -7) }) { Icon(Icons.AutoMirrored.Rounded.KeyboardArrowLeft, "Előző hét") }
                Text("${huDate(start)} – ${huDate(addDays(start, 6))}", Modifier.weight(1f), textAlign = androidx.compose.ui.text.style.TextAlign.Center, style = MaterialTheme.typography.titleMedium)
                IconButton({ start = addDays(start, 7) }, enabled = start <= monday()) { Icon(Icons.AutoMirrored.Rounded.KeyboardArrowRight, "Következő hét") }
            }
        }
        if (days.isEmpty()) item { Tile { Muted("Ehhez a héthez még nincs terv."); if (start >= monday()) BigButton("Terv készítése") { scope.launch { repo.generateWeek(start) } } } }
        else item { Tile { days.forEach { d -> PlanDayRow(d, templates) { edit = d } } } }
        parse<WeekPlan>(gen?.days)?.let { w -> item { Tile(title = "Miért ez a terv?") { w.notes.forEach { Text("•  $it") } } } }
        item { Muted("Koppints egy napra a módosításhoz. A kézzel átírt napokat a generátor megtartja.") }
    }
    edit?.let { PlanDaySheet(it, days) { edit = null } }
    file?.let { f -> PlanFileSheet(f, { file = null }) { start = f.week() } }
    if (ask) Confirm("Újratervezzük a hetet?", "A kézzel módosított és a már elvégzett napok megmaradnak.", "Újratervezés", { ask = false }) { scope.launch { repo.generateWeek(start); snack("Elkészült az új terv.") } }
}

/** A beolvasott Excel-terv összegzése; csak jóváhagyás után kerül a naptárba. */
@Composable
fun PlanFileSheet(p: PlanFileData, onDismiss: () -> Unit, onDone: () -> Unit) = Sheet(onDismiss) {
    val app = app(); val scope = rememberCoroutineScope(); val snack = LocalSnack.current; var busy by remember { mutableStateOf(false) }
    Text("Ezt találtam a fájlban", style = MaterialTheme.typography.titleLarge)
    PlanFile.summary(p, today()).forEach { Text("•  $it") }
    p.problems.take(6).forEach { Muted(it) }
    Muted("A már elvégzett napokat és a kézzel vagy órával rögzített adataidat nem írja felül.")
    BigButton(if (busy) "Mentés…" else "Beteszem a naptárba", icon = Icons.Rounded.Check, enabled = !busy) {
        busy = true
        scope.launch { runCatching { withContext(Dispatchers.Default) { app.repo.importPlan(p) } }.onSuccess { onDone(); onDismiss(); snack("Bekerült a terv.") }.onFailure { busy = false; snack("Nem sikerült menteni: ${it.message}") } }
    }
}
