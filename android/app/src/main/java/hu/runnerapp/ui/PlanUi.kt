package hu.runnerapp.ui

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.automirrored.rounded.DirectionsBike
import androidx.compose.material.icons.rounded.Pool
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
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import hu.runnerapp.core.*
import hu.runnerapp.data.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

fun typeHu(kind: String) = when (kind) { "REST" -> "Pihenő"; "WORKOUT" -> "Edzés"; else -> Conf.runType(kind).s("name")!!.replaceFirstChar { it.uppercase() } }
/** A választható típusok kódjai (a beállításokban szerkeszthetők). */
fun runTypes(all: Boolean = true) = Conf.items("run_types").filter { all || Conf.sport(it.s("code")!!) == "run" }.map { it.s("code")!! }
/** Rekord- és versenytávok: kulcs, név, méter. flag: record vagy predict. */
fun distances(flag: String) = Conf.items("race_distances").filter { it.b(flag) }.map { Triple(it.s("code")!!, it.s("name")!!, it.d("distance_m")!!) }
fun RunPlan.summary() = "${num(distanceKm)} km · ${hu.runnerapp.core.pace(pace[0].toDouble())}–${hu.runnerapp.core.pace(pace[1].toDouble())} /km · ${hr[0]}–${hr[1]} bpm"

fun PlanRow.title(templates: List<WorkoutTemplate>): String = when (type) {
    "RUN" -> (parse<RunPlan>(run_plan)?.let { typeHu(it.kind) } ?: "Futás") + (templates.firstOrNull { it.id == template_id }?.let { " + " + it.name.substringBefore(" – ") } ?: "")
    "WORKOUT" -> templates.firstOrNull { it.id == template_id }?.name ?: "Edzés"
    else -> "Pihenőnap"
}

@Composable
fun PlanIcon(type: String, done: Boolean) {
    val c = MaterialTheme.colorScheme
    val (icon, bg) = when (type) { "RUN" -> Icons.AutoMirrored.Rounded.DirectionsRun to c.primaryContainer; "WALK" -> Icons.AutoMirrored.Rounded.DirectionsWalk to c.secondaryContainer; "BIKE" -> Icons.AutoMirrored.Rounded.DirectionsBike to c.secondaryContainer; "SWIM" -> Icons.Rounded.Pool to c.secondaryContainer; "WORKOUT" -> Icons.Rounded.FitnessCenter to c.tertiaryContainer; else -> Icons.Rounded.Hotel to c.surfaceContainerHighest }
    Box(Modifier.size(40.dp).clip(CircleShape).background(if (done) LocalData.current.good else bg), Alignment.Center) { Icon(if (done) Icons.Rounded.Check else icon, null, tint = if (done) androidx.compose.ui.graphics.Color.White else c.onSurface) }
}

/** Egy hét napjai csempéken: csak a dátum és a lényeg. A mai nap színes, a kiválasztott keretet kap. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun WeekStrip(days: List<PlanRow>, templates: List<WorkoutTemplate>, sel: String, onPick: (String) -> Unit) = BoxWithConstraints(Modifier.fillMaxWidth()) {
    val cols = if (maxWidth.value / 7 >= 42 * LocalDensity.current.fontScale) 7 else 4; val a = LocalAccent.current; val c = MaterialTheme.colorScheme; val now = today()
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        days.chunked(cols).forEach { row ->
            Row(Modifier.height(IntrinsicSize.Max), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                row.forEach { d ->
                    val t = d.date == now; val on = d.date == sel; val ink = if (t) a.on else c.onSurface; val done = d.status == "done"
                    val extra = d.type == "RUN" && templates.any { it.id == d.template_id }
                    Column(Modifier.weight(1f).fillMaxHeight().clip(MaterialTheme.shapes.medium).then(if (t) Modifier.background(a.brush) else Modifier.background(c.surfaceContainerHigh))
                        .border(2.dp, if (on) (if (t) a.on.copy(alpha = 0.85f) else c.primary) else androidx.compose.ui.graphics.Color.Transparent, MaterialTheme.shapes.medium)
                        .selectable(on, role = Role.Tab) { onPick(d.date) }.semantics(mergeDescendants = true) { contentDescription = "${huDate(d.date, true)}${if (t) ", ma" else ""}: ${d.title(templates)}${if (done) ", kész" else ""}" }
                        .padding(vertical = 10.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        CompositionLocalProvider(LocalContentColor provides ink) {
                            Text(if (t) "Ma" else DAYS_SHORT[dayIndex(d.date)], style = MaterialTheme.typography.labelMedium)
                            Text("${d.date.takeLast(2).toInt()}", style = MaterialTheme.typography.titleMedium)
                            Row { listOfNotNull(when { done -> Icons.Rounded.Check; d.type == "RUN" -> Icons.AutoMirrored.Rounded.DirectionsRun; d.type == "WORKOUT" -> Icons.Rounded.FitnessCenter; else -> Icons.Rounded.Hotel }, Icons.Rounded.FitnessCenter.takeIf { extra })
                                .forEach { Icon(it, null, Modifier.size(if (extra) 16.dp else 20.dp), tint = if (t) ink else if (done) LocalData.current.good else if (d.type == "REST") c.onSurfaceVariant else c.primary) } }
                            Text(if (d.type == "RUN") parse<RunPlan>(d.run_plan)?.let { "${num(it.distanceKm)} km" }.orEmpty() else "", style = MaterialTheme.typography.labelSmall)
                        }
                    }
                }
                repeat(cols - row.size) { Spacer(Modifier.weight(1f)) }
            }
        }
    }
}

/** Heti naptár, alatta a kiválasztott nap részletei. Alapból a mai nap van kijelölve, és másnap magától továbblép. */
@Composable
fun WeekView(start: String, week: List<PlanRow>, templates: List<WorkoutTemplate>) {
    val nav = LocalNav.current; val now = today()
    var pick by rememberSaveable(start, now) { mutableStateOf<String?>(null) }; var edit by remember { mutableStateOf<PlanRow?>(null) }
    val by = week.associateBy { it.date }
    val days = (0..6).map { i -> addDays(start, i).let { by[it] ?: PlanRow(date = it, type = "REST") } }
    val d = days.firstOrNull { it.date == (pick ?: now) } ?: days.first()
    WeekStrip(days, templates, d.date) { pick = it }
    val rp = parse<RunPlan>(d.run_plan)?.takeIf { d.type == "RUN" }
    Muted(huDate(d.date, true) + (if (d.date == now) " · ma" else "") + when (d.status) { "done" -> " · kész"; "moved" -> " · ide került át"; "missed" -> " · kimaradt"; else -> "" }, Modifier.padding(top = 8.dp))
    Text(d.title(templates), style = MaterialTheme.typography.titleLarge)
    if (rp != null) {
        FlowRow(horizontalArrangement = Arrangement.spacedBy(24.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            listOf("Táv" to "${num(rp.distanceKm)} km", "Tempó" to "${rp.pace.clock()} /km", "Pulzus" to "${rp.hr[0]}–${rp.hr[1]}").forEach { (k, v) -> Column { Text(v, style = MaterialTheme.typography.titleMedium); Muted(k) } }
        }
        rp.note.split(Regex("\\.\\s+")).map { it.trim(' ', '.') }.filter { it.isNotEmpty() }.forEach { Text("•  " + it.replaceFirstChar { x -> x.uppercase() }) }
    }
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        FilledTonalButton({ edit = d }) { Text("Módosítás") }
        templates.firstOrNull { it.id == d.template_id && d.type != "REST" }?.let { t -> TextButton({ nav.navigate("template/${t.id}") }) { Text("Edzés megnyitása") } }
    }
    edit?.let { PlanDaySheet(it, days) { edit = null } }
}

private fun List<Int>.clock() = "${pace(this[0].toDouble())}–${pace(this[1].toDouble())}"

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
    var tempo by remember { mutableStateOf(old?.pace?.clock().orEmpty()) }; var hr by remember { mutableStateOf(old?.hr?.joinToString("–").orEmpty()) }; var note by remember { mutableStateOf(old?.note.orEmpty()) }
    var extra by remember { mutableStateOf(day.template_id.takeIf { day.type == "RUN" }) }
    val s = rememberSnapshot()
    LaunchedEffect(kind, s != null) {  // más fajta futásnál annak a tempója és pulzusa az alap
        if (s != null) { val same = old?.takeIf { it.kind == kind }; tempo = (same?.pace ?: Profile.paceZones(s.est5k()).getValue(Conf.runType(kind).s("pace")!!)).clock(); hr = (same?.hr ?: Profile.hrBand(kind, s.bounds)).joinToString("–") }
    }
    val p = PlanFile.paceIn(tempo); val h = Regex("\\s*(\\d{2,3})\\s*[-–]\\s*(\\d{2,3})\\s*").matchEntire(hr)?.groupValues?.drop(1)?.map { it.toInt() }?.takeIf { it[0] in 60 until it[1] && it[1] <= 230 }
    Sheet(onDismiss) {
        Text(huDate(day.date, true), style = MaterialTheme.typography.titleLarge)
        ChipRow(listOf("RUN" to "Futás", "WORKOUT" to "Edzés", "REST" to "Pihenő"), { type == it }) { type = it }
        if (type == "WORKOUT") ChipFlow(templates.map { it.id to it.name }, { tpl == it }) { tpl = it }
        if (type == "RUN") {
            ChipFlow(runTypes(false).map { it to typeHu(it) }, { kind == it }) { kind = it }
            if (kind != "INTERVAL") NumField(km, "Táv", Modifier.fillMaxWidth(), "km", true) { km = it }
            TextIn(tempo, "Tempó (perc/km)") { tempo = it }
            if (p == null) Muted("A tempót így írd be: 6:30–6:50")
            TextIn(hr, "Pulzus") { hr = it }
            if (h == null) Muted("A pulzust így írd be: 125–145")
            Text("Edzés a futás mellé", style = MaterialTheme.typography.titleMedium)
            ChipFlow(listOf<Pair<String?, String>>(null to "Nincs") + templates.map { it.id to it.name }, { extra == it }) { extra = it }
            TextIn(note, "Megjegyzés") { note = it }
        }
        BigButton("Mentés", enabled = type == "REST" || (type == "WORKOUT" && tpl != null) || (type == "RUN" && s != null && p != null && h != null && (km.dbl() ?: 0.0) > 0)) {
            scope.launch {
                val rp = if (type == "RUN") (old?.takeIf { it.kind == kind }?.let { if (kind == "INTERVAL") it else it.copy(distanceKm = km.dbl()!!) } ?: Planner.buildRun(kind, km.dbl()!!, Profile.paceZones(s!!.est5k()), s.bounds))
                    .let { it.copy(pace = p!!, hr = h!!, note = if (old?.kind != kind && note == old?.note.orEmpty()) it.note else note.trim()) } else null
                repo.editPlanDay(PlanDay(day.date, type, null, when (type) { "WORKOUT" -> tpl; "RUN" -> extra; else -> null }, rp)); onDismiss()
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
    Tile(title = title, trailing = { TextButton({ nav.navigate("plan") }) { Text("Naptár") } }) {
        if (days.isEmpty()) Muted("Ehhez a héthez még nincs terv.") else WeekView(start, days, templates)
    }
}

@Composable
fun PlanScreen() {
    val repo = repo(); val scope = rememberCoroutineScope(); val snack = LocalSnack.current
    var start by remember { mutableStateOf(monday()) }
    val days by remember(start) { repo.dao.planDays(start, addDays(start, 6)) }.collectAsStateWithLifecycle(emptyList())
    val plans by repo.dao.generatedPlans().collectAsStateWithLifecycle(emptyList())
    val templates by repo.dao.templates().collectAsStateWithLifecycle(emptyList())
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
        else item { Tile { WeekView(start, days, templates) } }
        parse<WeekPlan>(gen?.days)?.let { w -> item { Tile(title = "Miért ez a terv?") { w.notes.forEach { Text("•  $it") } } } }
        item { Muted("A kézzel átírt napokat a generátor megtartja.") }
    }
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
