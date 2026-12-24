package hu.runnerapp.ui

import android.Manifest
import android.content.pm.PackageManager
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.staggeredgrid.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.DirectionsRun
import androidx.compose.material.icons.automirrored.rounded.VolumeUp
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import hu.runnerapp.core.*
import hu.runnerapp.data.*
import java.time.Duration
import kotlin.random.Random
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

val RANGES = listOf(7 to "Ez a hét", 30 to "Utóbbi 30 nap")
private fun String.cap() = replaceFirstChar { it.uppercase() }
private fun signed(x: Double) = (if (x > 0) "+" else "") + num(x)

/** Másodlagos válasz színes kártyán: fehér felirat, jól látható keret. */
@Composable
private fun SideButton(text: String, onClick: () -> Unit) = OutlinedButton(onClick, colors = ButtonDefaults.outlinedButtonColors(contentColor = LocalContentColor.current), border = BorderStroke(1.dp, LocalContentColor.current.copy(alpha = 0.6f))) { Text(text) }

// --- összegzés ---
/** Hány egymást követő héten volt mozgás; a még üres mostani hét nem szakítja meg. */
fun streak(s: Snapshot): Int {
    val ws = ((s.runs + s.walks + s.others).map { localDate(it.start_time) } + s.sessions.filter { it.id in s.setsBySession }.map { it.date }).map { monday(it) }.toSet()
    var w = if (monday() in ws) monday() else addDays(monday(), -7); var n = 0
    while (w in ws) { n++; w = addDays(w, -7) }
    return n
}

/** A hét (hétfőtől) vagy az utóbbi 30 nap számai, az előző ugyanilyen hosszú időszakhoz mérve. */
@Composable
fun SummaryTile(s: Snapshot, days: Int, onDays: (Int) -> Unit) {
    val repo = repo(); var open by remember { mutableStateOf(false) }
    val t = today(); val a = if (days == 7) monday() else addDays(t, 1 - days); val n = daysBetween(a, t) + 1; val b = addDays(a, -days)
    val food by produceState<List<FoodDay>>(emptyList(), s, a) { value = repo.foodDays(a).filter { it.kcal > 0 } }
    val plan by remember { repo.dao.planDays(monday(), addDays(monday(), 6)) }.collectAsStateWithLifecycle(emptyList())
    Tile(title = "Összegzés", trailing = {
        Box {
            FilledTonalButton({ open = true }, contentPadding = PaddingValues(start = 16.dp, end = 10.dp)) { Text(RANGES.first { it.first == days }.second); Icon(Icons.Rounded.ArrowDropDown, null) }
            DropdownMenu(open, { open = false }) { RANGES.forEach { (d, l) -> DropdownMenuItem({ Text(l) }, { open = false; onDays(d) }, trailingIcon = if (d == days) ({ Icon(Icons.Rounded.Check, "Kiválasztva") }) else null) } }
        }
    }) {
        fun of(xs: List<Run>, from: String) = xs.filter { localDate(it.start_time) in from..addDays(from, n - 1) }
        fun km(xs: List<Run>) = xs.sumOf { it.distance_m } / 1000
        val runs = of(s.runs, a); val walks = of(s.walks, a); val others = of(s.others, a); val ses = s.sessions.filter { it.id in s.setsBySession && it.date in a..t }
        val moved = (runs + walks + others).sumOf { it.duration_s } + ses.sumOf { x -> x.end_time?.let { Duration.between(parseInstant(x.start_time), parseInstant(it)).seconds.toDouble().coerceIn(0.0, 4 * 3600.0) } ?: 0.0 } // nyitva felejtett edzés ne torzítson
        fun weight(from: String) = s.daily.filter { it.date in from..addDays(from, n - 1) }.mapNotNull { x -> x.weight_kg?.takeIf { it > 0 } }.takeIf { it.isNotEmpty() }?.average()
        val kg = weight(a); val kg0 = weight(b); val kcal = (runs + walks + others).sumOf { it.kcal ?: 0.0 }
        val active = ((runs + walks + others).map { localDate(it.start_time) } + ses.map { it.date }).toSet().size
        StatGrid(listOfNotNull("${num(km(runs))} km" to "${runs.size} futás", "${num(km(walks))} km" to "${walks.size} séta", *others.filter { !Conf.isRun(it.run_type) || it.sport == "treadmill" }.groupBy { it.run_type }.map { (k, v) -> val n = typeHu(k).lowercase(); if (km(v) >= 0.05) "${num(km(v))} km" to "${v.size} $n" else "${v.size}" to n }.toTypedArray(), "${ses.size}" to "edzés", clock(moved) to "mozgás", "$active" to "aktív nap", if (kcal > 0) num(kcal, 0) to "elégetett kcal" else null,
            food.takeIf { it.isNotEmpty() }?.let { f -> num(f.map { it.kcal }.average(), 0) to "átlag kcal" }, food.takeIf { it.isNotEmpty() }?.let { f -> "${num(f.map { it.protein }.average(), 0)} g" to "átlag fehérje" },
            kg?.let { "${num(it)} kg" to "átlagsúly" }, if (kg != null && kg0 != null) "${signed(kg - kg0)} kg" to "súlyváltozás" else null))
        if (runs.isNotEmpty()) {
            val by = runs.groupBy { localDate(it.start_time) }.mapValues { km(it.value) }
            BarChart((0 until days).map { i -> addDays(a, i).let { d -> (if (days == 7) DAYS_SHORT[i] else huDate(d)) to (by[d] ?: 0.0) } }, height = 120.dp, title = "Futott km naponta")
        }
        val good = buildList {
            val now = km(runs); val before = km(of(s.runs, b))
            if (now > before && before > 0) add("${num(now - before)} km-rel többet futottál, mint az előző időszak ugyanennyi napján.")
            val planned = plan.filter { it.type != "REST" }; val ok = planned.count { it.status == "done" }
            if (days == 7 && ok > 0) add("A heti tervből $ok/${planned.size} edzés megvan." + if (ok == planned.size) " Teljes hét, gratulálok!" else "")
            streak(s).takeIf { it > 1 }?.let { add("$it hete minden héten mozogsz.") }
        }
        if (good.isEmpty()) Muted("Az első mozgásod után itt gyűlnek a számok.") else good.forEach { Text(it) }
    }
}

// --- kérdések ---
private val ANSWERS = mapOf("away" to listOf("Betegség volt, legyen könnyebb" to "ill", "Szünet volt, legyen könnyebb" to "break", "Mehet a rendes terv" to "no"), "plan" to listOf("Marad" to "keep", "Változtatok" to "change"),
    "missed" to listOf("Igen, rendezd át" to "yes", "Nem kell" to "no"), "holiday" to listOf("Legyen pihenő" to "OFF", "Legyen könnyebb" to "LIGHT", "Marad az edzés" to "keep"))

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun QuestionTile(q: Question) {
    val repo = repo(); val scope = rememberCoroutineScope(); val snack = LocalSnack.current; var plan by remember { mutableStateOf(false) }
    Tile(title = q.title, color = MaterialTheme.colorScheme.secondaryContainer) {
        if (q.text.isNotEmpty()) Text(q.text)
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            ANSWERS.getValue(q.kind).forEachIndexed { i, (l, v) ->
                val go = { if (v == "change") plan = true else { scope.launch { snack(repo.answer(q.key, v)) }; Unit } }
                if (i == 0) Button(go) { Text(l) } else SideButton(l, go)
            }
        }
    }
    if (plan) ReplanSheet({ plan = false }) { scope.launch { repo.answer(q.key, "change"); snack("Elkészült az új terv.") } }
}

/** Vezetett újratervezés: cél, mód, napok, idő. */
@Composable
fun ReplanSheet(onDismiss: () -> Unit, onDone: () -> Unit) = Sheet(onDismiss) {
    val app = app(); val scope = rememberCoroutineScope(); var err by remember { mutableStateOf<String?>(null) }
    val form by produceState<ProfileForm?>(null) { value = loadForm(app) }
    val f = form ?: return@Sheet
    Text("Új terv", style = MaterialTheme.typography.titleLarge)
    Text("Mi legyen most az elsődleges cél?", style = MaterialTheme.typography.titleMedium)
    ChipFlow(goals().filter { it.first != "race" || f.evDate.isNotBlank() }, { f.primary == it }) { v -> if (v != f.primary) { f.secondary.remove(v); f.secondary += f.primary; f.primary = v } }
    Text("Mit szeretnél csinálni?", style = MaterialTheme.typography.titleMedium); ChipFlow(MODES, { f.mode == it }) { f.mode = it }
    Text("Mely napokon érsz rá?", style = MaterialTheme.typography.titleMedium); DaysPart(f)
    err?.let { Text(it, color = MaterialTheme.colorScheme.error) }
    BigButton("Új terv készítése", icon = Icons.Rounded.Check) { err = f.daysError(); if (err == null) scope.launch { app.repo.save(f.profile()); app.repo.saveGoal(f.goal()); onDone(); onDismiss() } }
}

// --- futsz ma? ---
@Composable
fun RunTodayTile(s: Snapshot, plan: PlanRow?, templates: List<WorkoutTemplate>) {
    val app = app(); val repo = app.repo; val scope = rememberCoroutineScope(); val ctx = LocalContext.current
    val sets by repo.dao.overrides().collectAsStateWithLifecycle(emptyList()); val ask by app.askRun.collectAsStateWithLifecycle()
    val state = remember(sets) { sets.firstOrNull { it.key == "s:run_today" }?.let { r -> runCatching { CoreJson.parseToJsonElement(r.value).obj() }.getOrNull() }?.takeIf { it.s("date") == today() } }
    var sheet by remember { mutableStateOf(false) }
    val perm = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { sheet = true }
    fun set(run: Boolean) = scope.launch { repo.setSetting("s:run_today", mapOf("date" to today(), "run" to run)) }
    fun yes() { set(true); if (ContextCompat.checkSelfPermission(ctx, Manifest.permission.ACCESS_COARSE_LOCATION) == PackageManager.PERMISSION_GRANTED) sheet = true else perm.launch(Manifest.permission.ACCESS_COARSE_LOCATION) }
    LaunchedEffect(ask) { if (ask) { app.askRun.value = false; yes() } }
    val planned = plan?.type == "RUN" && plan.status != "done"
    val prefs by app.settings.flow.collectAsStateWithLifecycle(); val ran = s.runs.firstOrNull()?.let { localDate(it.start_time) } == today()
    // naponta egyszer, az app megnyitásakor felugrik; a válasz után a kártyán marad
    var pop by remember { mutableStateOf(false) }; var loaded by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) { repo.dao.overrides().first(); loaded = true }
    LaunchedEffect(loaded, state == null, ask) { if (loaded && state == null && !ask && !ran && prefs.notifyRun && Reminders.told(prefs)["pop"] != today()) pop = true }
    if (pop && state == null) {
        fun close() { pop = false; app.settings.update { it.copy(told = Reminders.mark(it, "pop", today())) } }
        AlertDialog(::close, { Button({ close(); yes() }) { Text("Igen, futok") } }, dismissButton = { Row { TextButton(::close) { Text("Később") }; TextButton({ close(); set(false) }) { Text("Ma nem") } } },
            icon = { Icon(Icons.AutoMirrored.Rounded.DirectionsRun, null) }, title = { Text("Ma futsz?") }, text = { Text((if (planned) "A mai tervben futás van. " else "") + "Ha igen, megnézem az időjárást, és megmondom, mit érdemes felvenned.") })
    }
    when {
        state == null && ran -> {}
        state == null -> Tile(title = "Ma futsz?", color = MaterialTheme.colorScheme.secondaryContainer) {
            Text((if (planned) "A mai tervben futás van. " else "") + "Igen esetén megnézem az időjárást, és megmondom, hány réteget érdemes felvenni.")
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) { Button(::yes) { Text("Igen, futok") }; SideButton("Ma nem") { set(false) } }
        }
        !state.b("run") -> Tile(title = "Ma futsz?") { Text("Ma nem futsz, a pihenés is az edzés része."); TextButton(::yes) { Text("Mégis futok") } }
        ran -> {}
        else -> Tile(title = "Ma futsz") { Text("Jó futást! Az öltözési tanácsot újra megnézheted."); Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) { FilledTonalButton(::yes) { Text("Időjárás és ruha") }; TextButton({ set(false) }) { Text("Mégsem futok") } } }
    }
    if (sheet) OutfitSheet(if (planned) listOfNotNull(plan!!.title(templates), parse<RunPlan>(plan.run_plan)?.summary()).joinToString(", ") else null) { sheet = false }
}

/** Időjárás és öltözési tanács, felolvasva. Internet nélkül kimarad. */
@Composable
fun OutfitSheet(plan: String?, onDismiss: () -> Unit) {
    val app = app(); val ctx = LocalContext.current; val speech = rememberSpeech()
    val r by produceState<Pair<Outfit?, String>?>(null) {
        val at = WeatherApi.place(ctx, app.repo)
        val w = at?.let { WeatherApi.fetchDay(it.first, it.second) }
        value = if (at == null) null to "Az időjáráshoz engedélyezd a helyadatot, vagy fuss egyet GPS-szel." else if (w == null) null to "Most nem érem el az időjárást, a ruhatanács ezúttal kimarad. Jó futást!" else app.repo.outfit(w.first, plan, w.second).let { it to it.speech }
        value?.first?.let { speech.say(it.speech) }
    }
    Sheet(onDismiss) {
        Text("Mielőtt elindulsz", style = MaterialTheme.typography.titleLarge)
        val x = r
        if (x == null) Row(verticalAlignment = Alignment.CenterVertically) { CircularProgressIndicator(Modifier.size(24.dp)); Spacer(Modifier.width(12.dp)); Text("Megnézem az időjárást…") }
        else if (x.first == null) Text(x.second)
        else {
            x.first!!.lines.forEachIndexed { i, l -> Text(l, style = if (i == 0) MaterialTheme.typography.titleMedium else MaterialTheme.typography.bodyLarge) }
            Row { TextButton({ speech.say(x.second) }) { Icon(Icons.AutoMirrored.Rounded.VolumeUp, null); Text(" Felolvasás újra") } }
            Muted("Időjárás: Open-Meteo.com (CC BY 4.0)")
        }
        val nav = LocalNav.current
        BigButton("Futás indítása", icon = Icons.Rounded.PlayArrow) { onDismiss(); nav.navigate("record") }
    }
}

// --- ételötletek ---
@Composable
private fun IdeaRow(m: MealIdea, label: String?, onDice: () -> Unit, onLog: () -> Unit) = Row(verticalAlignment = Alignment.CenterVertically) {
    Column(Modifier.weight(1f)) {
        if (label != null) Text(label, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.primary)
        Text(m.name); Muted(m.items.joinToString(", ") { "${it.name} ${num(it.grams, 0)} g" } + " · ${num(m.totals.kcal, 0)} kcal")
    }
    IconButton(onDice) { Icon(Icons.Rounded.Casino, "Másik ötlet: ${m.name}") }
    IconButton(onLog) { Icon(Icons.Rounded.Add, "Naplózom: ${m.name}") }
}

@Composable
fun IdeasTile() {
    val repo = repo(); val scope = rememberCoroutineScope(); val snack = LocalSnack.current
    var json by rememberSaveable { mutableStateOf("") }
    val day = remember(json) { if (json.isEmpty()) null else parse<IdeaDay>(json) }
    fun put(d: IdeaDay?) { if (d == null) snack("Az engedélyezett ételekből nem jött ki ötlet. Pipálj be többet az Ételek képernyőn.") else json = CoreJson.encodeToString(IdeaDay.serializer(), d) }
    Tile(title = "Mit ennél ma?") {
        if (day == null) { Text("Dobj a kockával: egy teljes napnyi ötletet kapsz a kalóriacélodhoz igazítva."); Muted("Nem muszáj megenned, csak ötletelni.") }
        else {
            val names = slots(day.meals.map { it.slot }).toMap()
            day.meals.forEachIndexed { i, m ->
                IdeaRow(m, names[m.slot], { scope.launch { repo.mealIdea(m.slot, Random.nextLong(1L shl 30), day.meals.map { it.code })?.let { n ->
                    val ms = day.meals.toMutableList().also { it[i] = n }; fun sum(f: (Macros) -> Double) = ms.sumOf { f(it.totals) }
                    put(IdeaDay(ms, Macros(sum { it.kcal }, sum { it.protein }, sum { it.carbs }, sum { it.fat }, sum { it.fiber }, sum { it.salt })))
                } } }) { scope.launch { repo.logIdea(m); snack("Naplózva: ${m.name}") } }
            }
            Text("Összesen ${num(day.totals.kcal, 0)} kcal, ${num(day.totals.protein, 0)} g fehérje.", style = MaterialTheme.typography.titleSmall)
        }
        BigButton(if (day == null) "Napi ötletek" else "Új nap", icon = Icons.Rounded.Casino, tonal = day != null) { scope.launch { put(repo.dayIdeas(Random.nextLong(1L shl 30))) } }
    }
}

/** Egy étkezéshez dobott ötlet. */
@Composable
fun MealIdeaSheet(slot: String, name: String, date: String, onDismiss: () -> Unit) = Sheet(onDismiss) {
    val repo = repo(); val scope = rememberCoroutineScope(); val snack = LocalSnack.current
    var idea by remember { mutableStateOf<MealIdea?>(null) }; var none by remember { mutableStateOf(false) }
    suspend fun roll() { val n = repo.mealIdea(slot, Random.nextLong(1L shl 30), listOfNotNull(idea?.code)); if (n != null) idea = n; none = idea == null }
    LaunchedEffect(slot) { roll() }
    Text("Ötlet: ${name.lowercase()}", style = MaterialTheme.typography.titleLarge)
    if (none) Text("Ehhez az étkezéshez nincs elég engedélyezett étel. Pipálj be többet az Ételek képernyőn.")
    idea?.let { m ->
        Text(m.name, style = MaterialTheme.typography.titleMedium)
        m.items.forEach { ListRow(it.name, trailing = { Muted("${num(it.grams, 0)} g") }) }
        Muted("${num(m.totals.kcal, 0)} kcal, ${num(m.totals.protein, 0)} g fehérje. Ötlet, nem előírás.")
        BigButton("Másikat dobok", icon = Icons.Rounded.Casino) { scope.launch { roll() } }
        BigButton("Ezt ettem, naplózom", icon = Icons.Rounded.Add, tonal = true) { scope.launch { repo.logIdea(m, date); snack("Naplózva: ${m.name}"); onDismiss() } }
    }
}

// --- rekordok ---
/** Erőrekordok: gyakorlatonként a legjobb becsült 1RM (vagy ismétlés, idő). */
private fun lifts(repo: Repo, s: Snapshot, n: Int = 3) = s.exercises.values.mapNotNull { e ->
    val h = repo.history(s, e.id, null).map { (x, sets) -> x.date to Strength.stats(sets.map { it.core() }, e.measure_type) }
    h.maxByOrNull { it.second.best }?.takeIf { it.second.best > 0 }?.let { (d, b) -> Triple(h.size, e, Triple(d, num(b.best), if (e.measure_type == "time") "mp" else if ((b.e1rm ?: 0.0) > 0) "kg 1RM" else "ism.")) }
}.sortedByDescending { it.first }.take(n)

@Composable
fun RecordsTile(s: Snapshot) {
    val nav = LocalNav.current; val repo = repo()
    val runs = remember(s) { RunAnalysis.records(s.runsAsc.map { Triple(it.id, localDate(it.start_time), s.metricsOf(it)) }) }; val lift = remember(s) { lifts(repo, s) }
    if (runs.isEmpty() && lift.isEmpty()) return
    Tile(title = "Egyéni rekordjaid") {
        (distances("record").map { it.first to it.second } + ("longest" to "Leghosszabb") + ("top" to "Legnagyobb sebesség")).forEach { (k, l) -> runs[k]?.let { r -> ListRow(l, huDate(r.date), { Icon(Icons.Rounded.EmojiEvents, null, tint = LocalData.current.warn) }, { Text(if (k == "longest") "${num(r.value / 1000, 2)} km" else if (k == "top") "${num(r.value)} km/h" else clock(r.value), style = MaterialTheme.typography.titleMedium) }) { nav.navigate("run/${r.runId}") } } }
        lift.forEach { (_, e, b) -> ListRow(e.name, huDate(b.first), { Icon(Icons.Rounded.FitnessCenter, null, tint = MaterialTheme.colorScheme.secondary) }, { Text("${b.second} ${b.third}", style = MaterialTheme.typography.titleMedium) }) { nav.navigate("exercise/${e.id}") } }
    }
}

// --- cipők ---
@Composable
fun rememberShoes(): List<ShoeView> {
    val repo = repo(); val a by repo.dao.shoes().collectAsStateWithLifecycle(emptyList()); val b by repo.dao.runInfos().collectAsStateWithLifecycle(emptyList()); val c by repo.dao.runs().collectAsStateWithLifecycle(emptyList())
    return produceState(emptyList(), a, b, c) { value = repo.shoes() }.value
}

@Composable
fun ShoesTile(xs: List<ShoeView>) {
    val nav = LocalNav.current
    Tile(title = "Cipőid", onClick = { nav.navigate("shoes") }) { xs.filter { it.shoe.retired == 0 }.take(3).forEach { x -> ListRow(x.shoe.name, x.stats.lines.joinToString(" "), trailing = { Text("${num(x.stats.km, 0)} km", style = MaterialTheme.typography.titleMedium) }) } }
}

@Composable
fun ShoeSheet(old: Shoe?, onDismiss: () -> Unit, onSaved: suspend (Shoe) -> Unit = {}) = Sheet(onDismiss) {
    val repo = repo(); val scope = rememberCoroutineScope(); var name by remember { mutableStateOf(old?.name.orEmpty()) }; var km by remember { mutableStateOf(old?.start_km?.takeIf { it > 0 }?.let { num(it).replace(" ", "") }.orEmpty()) }
    Text(if (old == null) "Új cipő" else "Cipő", style = MaterialTheme.typography.titleLarge)
    TextIn(name, "Név, pl. Pegasus 41") { name = it }; NumField(km, "Eddigi km, ha nem új", Modifier.fillMaxWidth(), "km", true) { km = it }
    BigButton("Mentés", enabled = name.isNotBlank()) { scope.launch { val x = (old ?: Shoe()).copy(name = name.trim(), start_km = km.dbl() ?: 0.0); repo.save(x); onSaved(x); onDismiss() } }
    if (old != null) TextButton({ scope.launch { repo.save(old.copy(retired = 1 - old.retired)); onDismiss() } }) { Text(if (old.retired == 0) "Nyugdíjba megy" else "Újra használom") }
}

@Composable
fun ShoesScreen() {
    val xs = rememberShoes(); var edit by remember { mutableStateOf<Shoe?>(null) }; var add by remember { mutableStateOf(false) }
    Screen("Cipőid", actions = { IconButton({ add = true }) { Icon(Icons.Rounded.Add, "Új cipő") } }) {
        if (xs.isEmpty()) item { Empty(Icons.AutoMirrored.Rounded.DirectionsRun, "Melyik cipőben futsz?", "Vedd fel, és számoljuk a közös kilométereiteket, rekordjaitokat.", "Cipő hozzáadása") { add = true } }
        items(xs, { it.shoe.id }) { x -> Tile(title = x.shoe.name + if (x.shoe.retired != 0) " (nyugdíjas)" else "", onClick = { edit = x.shoe }) { Text("${num(x.stats.km, 0)} km", style = MaterialTheme.typography.headlineSmall); x.stats.lines.forEach { Text(it) } } }
    }
    if (add) ShoeSheet(null, { add = false }); edit?.let { ShoeSheet(it, { edit = null }) }
}

// --- szünetek és ünnepek ---
private val BREAK_MODES = listOf("OFF" to "Pihenés, nincs edzés", "LIGHT" to "Könnyebb edzések", "MORE" to "Több edzés, most ráérek", "RETURN" to "Fokozatos visszatérés")

@Composable
fun BreaksScreen() {
    val repo = repo(); val scope = rememberCoroutineScope(); val snack = LocalSnack.current
    val xs by repo.dao.breaks().collectAsStateWithLifecycle(emptyList()); var add by remember { mutableStateOf<Pair<String, String>?>(null) }; var drop by remember { mutableStateOf<BreakRow?>(null) }
    Screen("Szünetek és ünnepek", actions = { IconButton({ add = today() to addDays(today(), 6) }) { Icon(Icons.Rounded.Add, "Új időszak") } }) {
        item { Tile(title = "Időszakaid") {
            if (xs.none { it.date_to >= today() }) Muted("Szabadság, vizsgaidőszak, karácsonyi szünet: add meg, mikor legyen pihenő, könnyebb vagy épp több edzés, és a terv igazodik hozzá.")
            xs.filter { it.date_to >= today() }.forEach { b -> ListRow("${huDate(b.date_from)} – ${huDate(b.date_to)}", listOfNotNull(BREAK_MODES.toMap()[b.mode], b.reason.ifEmpty { null }).joinToString(" · "), trailing = { IconButton({ drop = b }) { Icon(Icons.Rounded.Delete, "Törlés") } }) }
            BigButton("Új időszak", icon = Icons.Rounded.Add) { add = today() to addDays(today(), 6) }
        } }
        item { Tile(title = "Közelgő ünnepek") { Life.holidays(today(), addDays(today(), 120)).take(8).forEach { h -> ListRow(h.name.cap(), relDate(h.date), trailing = { TextButton({ add = h.date to h.date }) { Text("Beállítom") } }) } } }
    }
    add?.let { (a, b) -> BreakSheet(a, b, { add = null }) }
    drop?.let { b -> Confirm("Törlöd ezt az időszakot?", "A terv visszaáll a rendes edzésekre.", "Törlés", { drop = null }) { scope.launch { repo.removeBreak(b); snack("Törölve, a terv frissült.") } } }
}

@Composable
fun BreakSheet(from: String, to: String, onDismiss: () -> Unit) = Sheet(onDismiss) {
    val repo = repo(); val scope = rememberCoroutineScope(); val snack = LocalSnack.current
    var a by remember { mutableStateOf(from) }; var b by remember { mutableStateOf(to) }; var mode by remember { mutableStateOf("OFF") }; var why by remember { mutableStateOf(if (from == to) Life.holiday(from).orEmpty() else "") }
    Text("Szünet vagy más időszak", style = MaterialTheme.typography.titleLarge)
    DateButton(a, "Mettől", Modifier.fillMaxWidth()) { a = it; if (b < it) b = it }; DateButton(b, "Meddig", Modifier.fillMaxWidth()) { b = it }
    ChipFlow(BREAK_MODES, { mode == it }) { mode = it }; TextIn(why, "Miért? (nem kötelező)") { why = it }
    if (b < a) Text("A vége nem lehet a kezdete előtt.", color = MaterialTheme.colorScheme.error)
    BigButton("Mentés", enabled = b >= a) { scope.launch { repo.addBreak(a, b, mode, why.trim()); snack("Mentve, a terv igazodik hozzá."); onDismiss() } }
}

@Composable
fun HolidaysTile() {
    val hs = remember { Life.holidays(today(), addDays(today(), 45)).take(3) }; val nav = LocalNav.current
    if (hs.isEmpty()) return
    Tile(title = "Közelgő ünnepek") { hs.forEach { ListRow(it.name.cap(), relDate(it.date)) }; TextButton({ nav.navigate("breaks") }) { Text("Szünet beállítása") } }
}

/** Egyszer kérjük az értesítési engedélyt; elutasítás után a Beállításokból pótolható. */
@Composable
fun NotifyTile() {
    val app = app(); val ctx = LocalContext.current; val p by app.settings.flow.collectAsStateWithLifecycle()
    fun hide() = app.settings.update { it.copy(folded = it.folded + ",notify") }
    val ask = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { hide() }
    if (Build.VERSION.SDK_INT < 33 || "notify" in p.folded.split(',') || ContextCompat.checkSelfPermission(ctx, Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED) return
    Tile(title = "Szóljak, ha van valami?") {
        Text("Reggel megkérdezem, futsz-e, jelzem, ha a tervről döntened kell, vasárnap pedig összegzem a hetet.")
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) { Button({ ask.launch(Manifest.permission.POST_NOTIFICATIONS) }) { Text("Kérek értesítést") }; TextButton(::hide) { Text("Most nem") } }
    }
}

// --- futás után ---
val FEEL = listOf(1 to "Melegem volt", 0 to "Jó volt", -1 to "Fáztam")

/** Időjárás, hőérzet és cipő; mind utólag is megadható. */
@Composable
fun RunExtraTile(r: Run) {
    val repo = repo(); val scope = rememberCoroutineScope(); val x by remember(r.id) { repo.dao.runInfo(uid("run_info", r.id)) }.collectAsStateWithLifecycle(null)
    val shoes = rememberShoes().filter { it.shoe.retired == 0 || it.shoe.id == x?.shoe_id }; var add by remember { mutableStateOf(false) }
    val belt = r.sport == "treadmill"
    Tile(title = if (belt) "Cipő" else "Milyen volt a ruhád?") {
        val w = listOfNotNull(x?.temp_c?.let { "${num(it, 0)} °C" to "hőmérséklet" }, x?.feels_c?.let { "${num(it, 0)} °C" to "hőérzet" }, x?.wind_kmh?.let { "${num(it, 0)} km/h" to "szél" })
        if (!belt && w.isNotEmpty()) StatGrid(w)
        if (!belt) ChipFlow(FEEL, { x?.feel == it }) { v -> scope.launch { repo.editRunInfo(r.id) { it.copy(feel = v) } } }
        if (!belt) Muted("Ebből tanulja meg az öltözési tanács, mi való neked.")
        if (shoes.isEmpty()) TextButton({ add = true }) { Icon(Icons.Rounded.Add, null); Text(" Melyik cipőben futottál?") }
        else {
            if (!belt) Text("Cipő", style = MaterialTheme.typography.titleSmall)
            ChipFlow(shoes.map { it.shoe.id to it.shoe.name }, { x?.shoe_id == it }) { v -> scope.launch { repo.editRunInfo(r.id) { it.copy(shoe_id = v.takeIf { _ -> it.shoe_id != v }) } } }
            shoes.firstOrNull { it.shoe.id == x?.shoe_id }?.stats?.lines?.forEach { Text(it) }
        }
    }
    if (add) ShoeSheet(null, { add = false }) { s -> repo.editRunInfo(r.id) { it.copy(shoe_id = s.id) } }
}
