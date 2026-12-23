package hu.runnerapp.ui

import android.os.SystemClock
import android.view.WindowManager
import androidx.activity.compose.LocalActivity
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.staggeredgrid.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import hu.runnerapp.RestTimer
import hu.runnerapp.core.*
import hu.runnerapp.data.*
import kotlin.math.max
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

@Composable
fun TrainScreen() {
    val repo = repo(); val nav = LocalNav.current; val scope = rememberCoroutineScope()
    val templates by repo.dao.templates().collectAsStateWithLifecycle(emptyList())
    val day by remember { repo.dao.planDays(today(), today()) }.collectAsStateWithLifecycle(emptyList())
    val sessions by repo.dao.sessions().collectAsStateWithLifecycle(emptyList())
    val sets by repo.dao.allSets().collectAsStateWithLifecycle(emptyList())
    val exercises by repo.dao.exercises().collectAsStateWithLifecycle(emptyList())
    val open = sessions.firstOrNull { it.end_time.isNullOrEmpty() && daysBetween(it.date, today()) <= 1 }
    val plan by remember { repo.dao.planDays(monday(), addDays(monday(), 60)) }.collectAsStateWithLifecycle(emptyList())
    var more by androidx.compose.runtime.saveable.rememberSaveable { mutableStateOf(false) }
    val d = LocalData.current
    Screen("Edzés", false, actions = { TextButton({ nav.navigate("library") }) { Text("Gyakorlatok") } }) {
        if (open != null) item { Tile(title = "Folyamatban lévő edzés", color = MaterialTheme.colorScheme.primaryContainer) { Text(templates.firstOrNull { it.id == open.template_id }?.name ?: "Szabad edzés"); BigButton("Folytatás", icon = Icons.Rounded.PlayArrow) { nav.navigate("workout/${open.id}") } } }
        else {
            val t = day.firstOrNull()?.takeIf { p -> if (p.type == "RUN") sessions.none { it.date == p.date && it.template_id == p.template_id && !it.end_time.isNullOrEmpty() } else p.type == "WORKOUT" && p.status != "done" }?.let { p -> templates.firstOrNull { it.id == p.template_id } }
            if (t != null) item { Tile(title = "Ma: ${t.name}", color = MaterialTheme.colorScheme.primaryContainer) { Text(t.note); BigButton("Edzés indítása", icon = Icons.Rounded.PlayArrow) { scope.launch { nav.navigate("workout/${repo.startWorkout(t.id)}") } } } }
        }
        item { WeekPlanCard() }
        item {
            Tile(title = "Sablonok", trailing = { TextButton({ scope.launch { val x = WorkoutTemplate(name = "Új edzés"); repo.save(x); nav.navigate("template/${x.id}") } }) { Text("Új sablon") } }) {
                val used = remember(plan) { plan.filter { it.type != "REST" && it.template_id != null }.groupBy({ it.template_id!! }, { it.date }) }
                val (now, rest) = templates.partition { it.id in used }
                @Composable fun row(t: WorkoutTemplate, sub: String) = ListRow(t.name, sub, onClick = { nav.navigate("template/${t.id}") }, trailing = { FilledTonalIconButton({ scope.launch { nav.navigate("workout/${repo.startWorkout(t.id)}") } }, enabled = open == null) { Icon(Icons.Rounded.PlayArrow, "${t.name} indítása") } })
                Text("A heti tervedben", color = MaterialTheme.colorScheme.primary, style = MaterialTheme.typography.titleSmall)
                if (now.isEmpty()) Muted("Most nincs benne edzés.")
                now.sortedBy { used.getValue(it.id).first() }.forEach { t -> row(t, used.getValue(t.id).joinToString(", ") { if (it == today()) "ma" else huDate(it) }) }
                if (rest.isNotEmpty()) TextButton({ more = !more }) { Text(if (more) "További sablonok elrejtése" else "További sablonok (${rest.size})") }
                if (more) Column(Modifier.alpha(0.7f)) { rest.forEach { t -> row(t, t.note) } }
                if (open == null) TextButton({ scope.launch { nav.navigate("workout/${repo.startWorkout(null)}") } }) { Text("Szabad edzés sablon nélkül") }
            }
        }
        item {
            val week = remember(sessions, sets, exercises) {
                val ids = sessions.filter { daysBetween(it.date, today()) in 0..6 }.map { it.id }.toSet(); val ex = exercises.associateBy { it.id }
                Strength.muscleSets(sets.filter { it.session_id in ids }.groupBy { it.exercise_id }.mapNotNull { (id, s) -> ex[id]?.let { MuscleItem(it.pattern, strings(it.primary_muscles), strings(it.secondary_muscles), s.size.toDouble()) } })
            }
            var sel by remember { mutableStateOf<String?>(null) }
            Tile(title = "Izmok az elmúlt 7 napban") {
                val hi = week.values.maxOrNull() ?: 0.0
                MuscleMap(color = { m -> week[m]?.takeIf { it > 0 }?.let { d.ramp[((it / max(hi, Conf.v("muscle_goal_sets"))) * 4).toInt().coerceIn(0, 4)] } }) { sel = it }
                Text(sel?.let { "${MUSCLES[it]?.replaceFirstChar { c -> c.uppercase() }}: ${num(week[it] ?: 0.0)} sorozat" } ?: if (week.isEmpty()) "Még nem naplóztál edzést ezen a héten." else "Koppints egy izomra. Minél sötétebb, annál többet edzetted.", color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
        item {
            val snap = rememberSnapshot()
            Tile(title = "Edzésnaptár") {
                val by = remember(snap) { snap?.loads().orEmpty().groupBy({ it.date }, { it.load }).mapValues { it.value.sum() } }
                CalendarHeat(by) { date, v -> "${huDate(date, true)}: " + if (v > 0) "terhelés ${num(v, 0)}" else "pihenő" }
            }
        }
        val past = sessions.filter { !it.end_time.isNullOrEmpty() }.take(10)
        if (past.isNotEmpty()) item { Tile(title = "Korábbi edzések") { past.forEach { s -> ListRow(templates.firstOrNull { it.id == s.template_id }?.name ?: "Szabad edzés", "${huDate(s.date, true)} · ${sets.count { it.session_id == s.id }} sorozat") { nav.navigate("report/${uid("report", "WORKOUT:${s.id}")}") } } } }
    }
}

// a ListRow záró lambdája kattintásként
@Composable private fun ListRow(title: String, sub: String, onClick: () -> Unit) = ListRow(title, sub, null, null, onClick)

fun TemplateItem.goalText(e: Exercise?): String = "$sets × " + (if (rep_min == rep_max) "$rep_min" else "$rep_min–$rep_max") + when (e?.measure_type) { "time" -> " mp"; "distance" -> " m"; else -> "" } + if (e?.unilateral == 1) " oldalanként" else ""

@Composable
fun TemplateScreen(id: String) {
    val repo = repo(); val nav = LocalNav.current; val scope = rememberCoroutineScope()
    val t by repo.dao.template(id).collectAsStateWithLifecycle(null)
    val items by repo.dao.templateItems(id).collectAsStateWithLifecycle(emptyList())
    val exercises by repo.dao.exercises().collectAsStateWithLifecycle(emptyList())
    val ex = remember(exercises) { exercises.associateBy { it.id } }
    var edit by remember { mutableStateOf<String?>(null) }; var swap by remember { mutableStateOf<TemplateItem?>(null) }; var pick by remember { mutableStateOf(false) }; var ask by remember { mutableStateOf(false) }
    val tpl = t
    Screen(tpl?.name.orEmpty(), actions = { IconButton({ ask = true }) { Icon(Icons.Rounded.Delete, "Sablon törlése") } }, fab = { ExtendedFloatingActionButton({ Text("Gyakorlat") }, { Icon(Icons.Rounded.Add, null) }, { pick = true }) }) {
        if (tpl == null) return@Screen
        item {
            var name by remember(tpl.id) { mutableStateOf(tpl.name) }; var note by remember(tpl.id) { mutableStateOf(tpl.note) }
            fun save() { scope.launch { repo.save(tpl.copy(name = name.ifBlank { "Edzés" }, note = note)) } }
            Tile { TextIn(name, "Név") { name = it; save() }; TextIn(note, "Megjegyzés") { note = it; save() } }
        }
        if (items.isEmpty()) item { Empty(Icons.Rounded.FitnessCenter, "Még üres", "Adj hozzá gyakorlatokat, és állítsd be a sorozatokat.", "Gyakorlat hozzáadása") { pick = true } }
        items(items, { it.id }) { it2 ->
            val e = ex[it2.exercise_id]; val i = items.indexOf(it2)
            val linked = it2.superset_group != null && items.getOrNull(i - 1)?.superset_group == it2.superset_group
            Column(Modifier.animateItem()) {
                if (linked) Row(Modifier.padding(start = 24.dp, bottom = 4.dp), verticalAlignment = Alignment.CenterVertically) { Icon(Icons.Rounded.Link, null, Modifier.size(18.dp), MaterialTheme.colorScheme.primary); Spacer(Modifier.width(6.dp)); Text("szuperszett", style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary) }
                Tile(onClick = { edit = if (edit == it2.id) null else it2.id }) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        PoseThumb(e); Spacer(Modifier.width(12.dp))
                        Column(Modifier.weight(1f)) { Text(e?.name ?: "Törölt gyakorlat", style = MaterialTheme.typography.titleMedium); Muted("${it2.goalText(e)} · ${it2.rir} ismétlés maradjon benned · pihenő ${it2.rest_s} mp" + if (it2.note.isNotEmpty()) "\n${it2.note}" else "") }
                    }
                    if (edit == it2.id) {
                        fun save(x: TemplateItem) { scope.launch { repo.save(x) } }
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            var a by remember { mutableStateOf("${it2.sets}") }; var b by remember { mutableStateOf("${it2.rep_min}") }; var c by remember { mutableStateOf("${it2.rep_max}") }
                            fun s() { val n = a.toIntOrNull(); val lo = b.toIntOrNull(); val hi = c.toIntOrNull(); if (n != null && lo != null && hi != null && n in 1..20 && lo in 1..hi) save(it2.copy(sets = n, rep_min = lo, rep_max = hi)) }
                            NumField(a, "Sorozat", Modifier.weight(1f)) { a = it; s() }; NumField(b, "Min.", Modifier.weight(1f)) { b = it; s() }; NumField(c, "Max.", Modifier.weight(1f)) { c = it; s() }
                        }
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            var a by remember { mutableStateOf("${it2.rir}") }; var b by remember { mutableStateOf("${it2.rest_s}") }
                            NumField(a, "Tartalék", Modifier.weight(1f)) { a = it; it.toIntOrNull()?.let { v -> save(it2.copy(rir = v)) } }; NumField(b, "Pihenő", Modifier.weight(1f), "mp") { b = it; it.toIntOrNull()?.let { v -> save(it2.copy(rest_s = v)) } }
                        }
                        var n by remember { mutableStateOf(it2.note) }
                        TextIn(n, "Megjegyzés") { n = it; save(it2.copy(note = it)) }
                        if (i > 0) SwitchRow("Párban az előzővel, pihenő nélkül", checked = linked) { on ->
                            scope.launch {
                                val prev = items[i - 1]
                                if (on) { val g = prev.superset_group ?: prev.id; repo.save(prev.copy(superset_group = g), it2.copy(superset_group = g)) } else repo.save(it2.copy(superset_group = null))
                            }
                        }
                        Row {
                            fun move(d: Int) { val o = items[i + d]; scope.launch { repo.save(it2.copy(position = o.position), o.copy(position = it2.position)) } }
                            IconButton({ move(-1) }, enabled = i > 0) { Icon(Icons.Rounded.ArrowUpward, "Feljebb") }; IconButton({ move(1) }, enabled = i < items.lastIndex) { Icon(Icons.Rounded.ArrowDownward, "Lejjebb") }
                            Spacer(Modifier.weight(1f)); TextButton({ swap = it2 }, enabled = e != null) { Icon(Icons.Rounded.SwapHoriz, null); Text(" Csere") }; IconButton({ scope.launch { repo.delete(it2) } }) { Icon(Icons.Rounded.Delete, "Eltávolítás") }
                        }
                    }
                }
            }
        }
    }
    if (pick) ExercisePicker({ pick = false }) { e -> scope.launch { val time = e.measure_type == "time"; repo.save(TemplateItem(template_id = id, exercise_id = e.id, position = (items.maxOfOrNull { it.position } ?: -1) + 1, sets = 3, rep_min = if (time) 30 else 8, rep_max = if (time) 60 else 12, rir = 2, rest_s = 90)) } }
    swap?.let { s -> ex[s.exercise_id]?.let { e -> SwapSheet(e, { swap = null }) { n -> scope.launch { repo.save(s.copy(exercise_id = n.id)) } } } }
    if (ask && tpl != null) Confirm("Törlöd a sablont?", "A korábbi edzéseid megmaradnak.", "Törlés", { ask = false }) { scope.launch { repo.delete(tpl, *items.toTypedArray()); nav.popBackStack() } }
}

/** Egy gyakorlat az edzés közben: sablonsor, vagy menet közben hozzáadott. */
private class Active(val exerciseId: String, val item: TemplateItem?)

@Composable
fun WorkoutScreen(id: String) {
    val repo = repo(); val nav = LocalNav.current; val scope = rememberCoroutineScope(); val ctx = LocalContext.current
    val session by repo.dao.session(id).collectAsStateWithLifecycle(null)
    val sets by repo.dao.sets(id).collectAsStateWithLifecycle(emptyList())
    val templates by repo.dao.templates().collectAsStateWithLifecycle(emptyList())
    val exercises by repo.dao.exercises().collectAsStateWithLifecycle(emptyList())
    val ex = remember(exercises) { exercises.associateBy { it.id } }
    val items by produceState(emptyList<TemplateItem>(), session?.template_id) { session?.template_id?.let { value = repo.dao.templateItems(it).first() } }
    val hist by produceState<Snapshot?>(null) { value = repo.snapshot() }
    val maxW by produceState<Double?>(null) { value = repo.maxWeight() }
    val swaps = remember { mutableStateMapOf<String, String>() }
    val extra = remember { mutableStateListOf<String>() }
    var openId by remember { mutableStateOf<String?>(null) }; var pick by remember { mutableStateOf(false) }; var swap by remember { mutableStateOf<Active?>(null) }; var ask by remember { mutableStateOf(false) }

    val act = LocalActivity.current
    DisposableEffect(Unit) { act?.window?.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON); onDispose { act?.window?.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON) } }

    val planned = items.map { Active(swaps[it.id] ?: it.exercise_id, it) }
    val list = planned + (extra + sets.map { it.exercise_id }).distinct().filter { x -> planned.none { it.exerciseId == x } }.map { Active(it, null) }
    fun count(a: Active) = sets.count { it.exercise_id == a.exerciseId }
    // szuperszettnél a kevesebb sorozattal álló tag jön
    val next = list.firstOrNull { count(it) < (it.item?.sets ?: 1) }?.let { a ->
        val g = a.item?.superset_group
        if (g == null) a else list.filter { it.item?.superset_group == g && count(it) < it.item!!.sets }.minBy { count(it) }
    }
    val current = openId?.takeIf { o -> list.any { it.exerciseId == o } } ?: next?.exerciseId

    Screen(templates.firstOrNull { it.id == session?.template_id }?.name ?: "Szabad edzés", actions = { TextButton({ if (list.any { it.item != null && count(it) < it.item.sets }) ask = true else scope.launch { finish(repo, id, nav, ctx) } }) { Text("Befejezés") } }, bottom = { RestBar() }) {
        if (list.isEmpty()) item { Empty(Icons.Rounded.FitnessCenter, "Mivel kezded?", "Válassz egy gyakorlatot a könyvtárból.", "Gyakorlat hozzáadása") { pick = true } }
        items(list, { it.exerciseId }) { a ->
            val e = ex[a.exerciseId] ?: return@items
            val mine = sets.filter { it.exercise_id == a.exerciseId }
            val isOpen = a.exerciseId == current
            val target = a.item?.sets ?: 3
            Tile(Modifier.animateItem(), onClick = { openId = if (isOpen) null else a.exerciseId }, color = if (isOpen) MaterialTheme.colorScheme.surfaceContainerHigh else MaterialTheme.colorScheme.surfaceContainer) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    PoseThumb(e, if (isOpen) 72 else 48); Spacer(Modifier.width(12.dp))
                    Column(Modifier.weight(1f)) { Text(e.name, style = MaterialTheme.typography.titleMedium); Muted(a.item?.goalText(e) ?: "szabadon") }
                    if (a.item != null && mine.size >= target) Icon(Icons.Rounded.CheckCircle, "Kész", tint = LocalData.current.good) else Text("${mine.size}/$target", style = MaterialTheme.typography.titleMedium)
                }
                if (isOpen) {
                    val last = hist?.let { h -> repo.history(h, e.id, session).lastOrNull() }
                    val prog = Strength.progression(PlanItem(a.item?.sets ?: 3, a.item?.rep_min ?: 8, a.item?.rep_max ?: 12), last?.second.orEmpty().map { it.core() }, e.measure_type, maxW)
                    if (last != null) Muted("Legutóbb (${huDate(last.first.date)}): " + last.second.joinToString(" · ") { it.core().text(e.measure_type) })
                    if (a.item != null) Text(prog.text, color = MaterialTheme.colorScheme.primary)
                    if (!a.item?.note.isNullOrEmpty()) Muted(a.item!!.note)
                    mine.forEach { s -> Row(verticalAlignment = Alignment.CenterVertically) { Text("${s.set_no}.", Modifier.width(28.dp), color = MaterialTheme.colorScheme.onSurfaceVariant); Text(s.core().text(e.measure_type) + (s.rir?.let { "  ·  RIR $it" } ?: ""), Modifier.weight(1f), style = MaterialTheme.typography.titleMedium); IconButton({ scope.launch { repo.delete(s) } }) { Icon(Icons.Rounded.Close, "Sorozat törlése") } } }
                    SetInput(e, prog, mine.lastOrNull()?.core(), a.item?.rir) { d ->
                        openId = null
                        scope.launch {
                            repo.save(WorkoutSet(session_id = id, exercise_id = e.id, set_no = (mine.maxOfOrNull { it.set_no } ?: 0) + 1, reps = d.reps, weight_kg = d.weightKg, duration_s = d.durationS, distance_m = d.distanceM, rir = d.rir))
                            // szuperszetten belül csak a kör végén van pihenő
                            val g = a.item?.superset_group
                            val inRound = g != null && list.any { it.item?.superset_group == g && it !== a && count(it) < mine.size + 1 && count(it) < it.item!!.sets }
                            if (!inRound) RestTimer.start(ctx, a.item?.rest_s?.takeIf { it > 0 } ?: 90)
                        }
                    }
                    Row { TextButton({ nav.navigate("exercise/${e.id}") }) { Text("Kivitelezés") }; if (mine.isEmpty()) TextButton({ swap = a }) { Text("Csere") } }
                }
            }
        }
        if (list.isNotEmpty()) item { OutlinedButton({ pick = true }, Modifier.fillMaxWidth().height(52.dp)) { Icon(Icons.Rounded.Add, null); Text(" Gyakorlat hozzáadása") } }
        if (list.isNotEmpty()) item { BigButton("Edzés befejezése", icon = Icons.Rounded.Check, tonal = next != null) { if (next != null && next.item != null) ask = true else scope.launch { finish(repo, id, nav, ctx) } } }
    }
    if (pick) ExercisePicker({ pick = false }) { if (it.id !in extra) extra += it.id; openId = it.id }
    swap?.let { a -> ex[a.exerciseId]?.let { e -> SwapSheet(e, { swap = null }) { n -> if (a.item != null) swaps[a.item.id] = n.id else { extra -= e.id; extra += n.id }; openId = n.id } } }
    if (ask) Confirm("Befejezed az edzést?", if (sets.isEmpty()) "Még nem rögzítettél sorozatot, ezért az edzés nem mentődik el." else "Maradt még hátralévő sorozat. Az eddigieket elmentjük.", "Befejezés", { ask = false }) { scope.launch { finish(repo, id, nav, ctx) } }
}

private suspend fun finish(repo: Repo, id: String, nav: androidx.navigation.NavController, ctx: android.content.Context) {
    RestTimer.stop(ctx)
    val r = repo.finishWorkout(id)
    kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Main) {
        nav.popBackStack()
        if (r != null) nav.navigate("report/$r")
    }
}

@Composable
private fun Stepper(value: String, label: String, step: Double, modifier: Modifier, onChange: (String) -> Unit) = Column(modifier, horizontalAlignment = Alignment.CenterHorizontally) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        fun bump(d: Double) = onChange(num(max(0.0, (value.dbl() ?: 0.0) + d)))
        FilledTonalIconButton({ bump(-step) }, Modifier.size(48.dp)) { Icon(Icons.Rounded.Remove, "$label csökkentése") }
        androidx.compose.foundation.text.BasicTextField(value, { s -> onChange(s.filter { it.isDigit() || it in ",." }) }, Modifier.weight(1f), singleLine = true, cursorBrush = androidx.compose.ui.graphics.SolidColor(MaterialTheme.colorScheme.primary),
            textStyle = MaterialTheme.typography.headlineMedium.copy(textAlign = androidx.compose.ui.text.style.TextAlign.Center, color = MaterialTheme.colorScheme.onSurface), keyboardOptions = androidx.compose.foundation.text.KeyboardOptions(keyboardType = androidx.compose.ui.text.input.KeyboardType.Decimal))
        FilledTonalIconButton({ bump(step) }, Modifier.size(48.dp)) { Icon(Icons.Rounded.Add, "$label növelése") }
    }
    Text(label, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
}

@Composable
private fun SetInput(e: Exercise, p: Progression, last: SetData?, rir: Int?, onDone: (SetData) -> Unit) {
    val time = e.measure_type == "time"; val dist = e.measure_type == "distance"
    var main by remember(e.id, last) { mutableStateOf(num((if (time) last?.durationS?.toDouble() else if (dist) last?.distanceM else last?.reps?.toDouble()) ?: p.target.toDouble())) }
    var w by remember(e.id, last) { mutableStateOf(num(last?.weightKg ?: p.weightKg ?: 0.0)) }
    var left by remember(e.id) { mutableIntStateOf(rir ?: 2) }
    Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        if (e.measure_type == "weight") Stepper(w, "kg", 1.0, Modifier.weight(1f)) { w = it }
        Stepper(main, if (time) "mp" else if (dist) "m" else "ismétlés", if (time) 5.0 else if (dist) 50.0 else 1.0, Modifier.weight(1f)) { main = it }
    }
    if (!time && !dist) Row(verticalAlignment = Alignment.CenterVertically) { Muted("Maradt még:"); Spacer(Modifier.width(8.dp)); ChipRow((0..4).map { it to if (it == 4) "4+" else "$it" }, { left == it }) { left = it } }
    val v = main.dbl()
    BigButton("Sorozat kész", icon = Icons.Rounded.Check, enabled = v != null && v > 0) {
        onDone(when { time -> SetData(durationS = rint(v!!)); dist -> SetData(distanceM = v); else -> SetData(reps = rint(v!!), weightKg = w.dbl()?.takeIf { e.measure_type == "weight" && it > 0 }, rir = left) })
    }
}

@Composable
private fun RestBar() {
    val ctx = LocalContext.current
    val r by RestTimer.flow.collectAsStateWithLifecycle()
    var now by remember { mutableLongStateOf(SystemClock.elapsedRealtime()) }
    LaunchedEffect(r) { while (r != null) { now = SystemClock.elapsedRealtime(); delay(200) } }
    val rest = r ?: return
    val left = (rest.endAt - now) / 1000.0
    val over = left <= 0
    Surface(color = if (over) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.secondaryContainer, shape = MaterialTheme.shapes.large.copy(bottomStart = androidx.compose.foundation.shape.CornerSize(0.dp), bottomEnd = androidx.compose.foundation.shape.CornerSize(0.dp))) {
        Column(Modifier.navigationBarsPadding().padding(20.dp, 12.dp)) {
            if (!over) LinearProgressIndicator({ (left / rest.total).toFloat().coerceIn(0f, 1f) }, Modifier.fillMaxWidth())
            Row(Modifier.fillMaxWidth().padding(top = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(if (over) "Mehet a következő!" else clock(kotlin.math.ceil(left)), Modifier.weight(1f), style = MaterialTheme.typography.headlineMedium)
                if (!over) { TextButton({ RestTimer.add(ctx, -15) }) { Text("−15") }; TextButton({ RestTimer.add(ctx, 15) }) { Text("+15") } }
                IconButton({ RestTimer.stop(ctx) }) { Icon(if (over) Icons.Rounded.Close else Icons.Rounded.SkipNext, "Pihenő vége") }
            }
        }
    }
}
