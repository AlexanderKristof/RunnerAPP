package hu.runnerapp.ui

import android.Manifest
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import hu.runnerapp.core.*
import hu.runnerapp.data.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Étkezés bemondása: hallgatás, értelmezés, javítás, és csak a Mentés gombra kerül a naplóba. text: máshol már kimondott mondat. */
@Composable
fun MealVoiceScreen(date: String, slot: String, text: String) {
    val app = app(); val repo = app.repo; val ctx = LocalContext.current; val nav = LocalNav.current; val snack = LocalSnack.current; val scope = rememberCoroutineScope()
    val p by app.settings.flow.collectAsStateWithLifecycle(); val d = remember { MealDraft(repo, date.ifEmpty { today() }, slot) }
    var raw by rememberSaveable { mutableStateOf(text) }; var live by remember { mutableStateOf("") }; var error by remember { mutableStateOf<Ear.Heard?>(null) }; var on by remember { mutableStateOf(false) }; var started by rememberSaveable { mutableStateOf(false) }
    var swap by remember { mutableStateOf<MealLine?>(null) }; var gram by remember { mutableStateOf<MealLine?>(null) }; var macro by remember { mutableStateOf<MealLine?>(null) }; var leave by remember { mutableStateOf(false) }; var busy by remember { mutableStateOf(false) }
    val logs by remember(d.date) { repo.dao.foodLogs(d.date) }.collectAsStateWithLifecycle(emptyList()); val look = rememberLookup(); val target = targetFor(d.date)
    val ri by repo.dao.recipeItems().collectAsStateWithLifecycle(emptyList()); val foods by repo.dao.foods().collectAsStateWithLifecycle(emptyList()); val byId = remember(foods) { foods.associateBy { it.id } }

    fun read() { if (raw.isNotBlank()) scope.launch { d.read(raw) } }
    fun listen(add: Boolean = false) {
        error = null; live = ""; Wake.hold("meal", true)
        on = true; scope.launch { try {
            Wake.free(); val h = Ear.hear(ctx, p.earLocal) { live = it }
            if (h.text.isNotBlank()) { raw = if (add && raw.isNotBlank()) raw.trimEnd('.', ' ') + ", " + h.text else h.text; d.read(raw) }
            if (h.error != null) error = h
        } finally { on = false; live = ""; Wake.hold("meal", false) } }
    }
    val ask = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { ok -> if (ok) listen() else error = Ear.Heard("", "A mikrofon nincs engedélyezve. A telefon beállításaiban később is megadhatod, addig írd be.") }
    fun mic(add: Boolean = false) { if (on) Ear.finish() else if (Ear.allowed(ctx) || Ear.fake != null) listen(add) else ask.launch(Manifest.permission.RECORD_AUDIO) }
    LaunchedEffect(Unit) { if (raw.isNotBlank()) read() else if (!started) { started = true; mic() } }
    DisposableEffect(Unit) { onDispose { Wake.hold("meal", false) } }

    fun data(l: MealLine): FoodAmount? = (l.food?.data() ?: l.recipe?.let { recipeFood(it, ri, byId) })?.let { FoodAmount(it, l.grams) }
    val new = Nutrition.total(d.ready.mapNotNull(::data)); val before = remember(logs, look, d.date) { Nutrition.total(logs.filter { it.date == d.date }.mapNotNull(look)) }
    fun back() { if (d.lines.isNotEmpty()) leave = true else nav.popBackStack() }
    androidx.activity.compose.BackHandler(d.lines.isNotEmpty()) { leave = true }

    fun save() { busy = true; scope.launch {
        val had = before; val n = new; val ls = d.save(); busy = false
        if (ls.isNotEmpty()) withContext(Dispatchers.Main) { snack("Elmentve: ${ls.size} tétel, +${num(n.kcal, 0)} kcal. " + (if (ls[0].date == today()) "Ma" else "Aznap") + " összesen ${num(had.kcal + n.kcal, 0)}${target?.let { " / ${it.first}" }.orEmpty()} kcal, ${num(had.protein + n.protein, 0)} g fehérje."); nav.popBackStack() }
    } }

    Screen("Mit ettél?") {
        wide { Tile {
            Column(Modifier.fillMaxWidth(), Arrangement.spacedBy(10.dp), Alignment.CenterHorizontally) {
                FilledIconButton({ mic() }, Modifier.size(96.dp), colors = if (on) IconButtonDefaults.filledIconButtonColors(MaterialTheme.colorScheme.tertiary, MaterialTheme.colorScheme.onTertiary) else IconButtonDefaults.filledIconButtonColors()) { Icon(if (on) Icons.Rounded.Stop else Icons.Rounded.Mic, if (on) "Kész, ennyi" else "Mondom", Modifier.size(44.dp)) }
                if (on) Listening(live) else Text(if (raw.isEmpty()) "Koppints, és mondd el, mit ettél." else "Újramondom", Modifier.semantics { liveRegion = LiveRegionMode.Polite }, style = MaterialTheme.typography.titleMedium)
                if (!on && raw.isEmpty()) Muted("Például: „Reggelire két tojást és két szelet kenyeret ettem, meg egy kávét tejjel”, vagy „a szokásos reggelim”.")
            }
            error?.let { e ->
                Text(e.error.orEmpty(), color = MaterialTheme.colorScheme.tertiary)
                if (e.local && !p.earLocal) LocalEar()
                if (e.local && p.earLocal) TextButton({ app.settings.update { it.copy(earLocal = false) } }) { Text("Vissza a telefon felismerőjére") }
                OutlinedButton({ nav.popBackStack() }) { Text("Inkább kézzel viszem be") }
            }
            if (!on) {
                TextIn(raw, "Amit értettem", lines = 2) { raw = it }
                if (raw.isNotBlank()) Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) { if (raw.trim() != d.text) Button({ read() }) { Text("Értelmezés újra") }; OutlinedButton({ mic(true) }) { Icon(Icons.Rounded.Mic, null, Modifier.size(18.dp)); Text(" Hozzáteszek") } }
            }
        } }
        if (d.lines.isNotEmpty()) {
            if (d.unclear.isNotEmpty()) item { Tile(title = "Ezt nem tudtam értelmezni", color = MaterialTheme.colorScheme.tertiaryContainer) {
                d.unclear.forEach { l -> ListRow("„${l.said}”", "Ez így nem kerül a naplóba", trailing = { IconButton({ d.drop(l) }) { Icon(Icons.Rounded.Close, "Nem kell: ${l.said}") } }) { swap = l }; Button({ swap = l }) { Text("Kiválasztom az ételt") } }
            } }
            val by = d.lines.filter { it.food != null || it.recipe != null }.groupBy { it.slot }
            slots(by.keys.toList()).filter { it.first in by }.forEach { (code, name) -> item { Tile(title = name) {
                by.getValue(code).forEach { l -> data(l)?.let { a -> MealRow(l, a, { gram = l }, { d.drop(l) }, { swap = l }, { macro = l }) { v -> d.put(l.copy(keep = v)) } } }
                TextButton({ swap = MealLine(-1, "", "", null, 0.0, "", code) }) { Icon(Icons.Rounded.Add, null); Text(" Tétel hozzáadása") }
            } } }
            item { Tile(title = if (d.date == today()) "A mai nap ezzel együtt" else "${relDate(d.date).replaceFirstChar { it.uppercase() }} ezzel együtt") {
                Text("+${num(new.kcal, 0)} kcal, +${num(new.protein, 0)} g fehérje, +${num(new.carbs, 0)} g szénhidrát, +${num(new.fat, 0)} g zsír", style = MaterialTheme.typography.titleMedium)
                val sum = Macros(before.kcal + new.kcal, before.protein + new.protein, before.carbs + new.carbs, before.fat + new.fat)
                target?.let { (k, g) -> MacroBars(sum, k, g) } ?: Text("Összesen ${num(sum.kcal, 0)} kcal")
            } }
            wide { Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                BigButton("Mentés", icon = Icons.Rounded.Check, enabled = !busy && !on && d.ready.isNotEmpty() && raw.trim() == d.text) { save() }
                if (raw.trim() != d.text) Muted("Átírtad a szöveget: előbb értelmezd újra.") else if (d.unclear.isNotEmpty()) Muted("A kiemelt rész nélkül mentem el.")
            } }
        } else if (d.text.isNotEmpty() && !on) item { Muted("Ebben nem találtam ételt. Írd át a szöveget, vagy mondd újra.") }
    }
    swap?.let { l -> FoodPicker({ swap = null }, start = MealTalk.forms(l.name).minByOrNull { it.length }.orEmpty().takeIf { l.food == null || l.made }.orEmpty()) { f, r, g -> d.pick(l, f, r, if (l.grams > 0 && !l.guessAmount && f != null) l.grams else g); swap = null } }
    gram?.let { l -> data(l)?.let { a -> GramSheet(a.food, l.grams, { gram = null }, { d.drop(l); gram = null }) { x -> d.put(l.copy(grams = x, amount = "", guessAmount = false)); gram = null } } }
    macro?.let { l -> MacroSheet(l, { macro = null }) { d.put(l.copy(food = it)); macro = null } }
    if (leave) Confirm("Kilépsz mentés nélkül?", "A felismert tételek elvesznek.", "Kilépek", { leave = false }) { d.lines.clear(); nav.popBackStack() }
}

@Composable
private fun MealRow(l: MealLine, a: FoodAmount, grams: () -> Unit, drop: () -> Unit, swap: () -> Unit, macro: () -> Unit, keep: (Boolean) -> Unit) = Column {
    val m = Nutrition.total(listOf(a))
    Row(verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) { Text(a.food.name, style = MaterialTheme.typography.titleMedium); if (l.usual) Muted("szokásos") else if (l.said.isNotEmpty()) Muted("„${l.said}”") }
        IconButton(swap) { Icon(Icons.Rounded.SwapHoriz, "Másik étel: ${a.food.name}") }; IconButton(drop) { Icon(Icons.Rounded.Close, "Törlés: ${a.food.name}") }
    }
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        OutlinedButton(grams) { Text("${num(l.grams, if (l.grams < 10) 1 else 0)} g") }
        Text("${num(m.kcal, 0)} kcal · F ${num(m.protein, 0)} · Sz ${num(m.carbs, 0)} · Zs ${num(m.fat, 0)}", Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
    }
    if (l.guessAmount || l.guessFood) Text(if (l.made) "Becslés: ezt az ételt nem ismerem" else if (l.guessFood && l.guessAmount) "Becslés: hasonló étel, szokásos adag" else if (l.guessFood) "Becslés: a legközelebbi étel" else "Becslés: szokásos adag${l.amount.takeIf { it.isNotEmpty() }?.let { " ($it)" }.orEmpty()}", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.tertiary)
    if (l.made) { TextButton(macro) { Text("Tápértékek megadása") }; SwitchRow("Elmentem az ételeim közé", null, l.keep, keep) }
}

/** Ismeretlen étel tápértékei 100 grammra. */
@Composable
private fun MacroSheet(l: MealLine, close: () -> Unit, ok: (Food) -> Unit) = Sheet(close) {
    val f = l.food ?: return@Sheet; var name by remember { mutableStateOf(f.name) }; val v = remember { mutableStateListOf(*listOf(f.kcal_100g, f.protein_100g, f.carbs_100g, f.fat_100g).map { num(it).replace(" ", "") }.toTypedArray()) }
    Text("Tápértékek 100 grammban", style = MaterialTheme.typography.titleLarge); Muted("A mostani számok csak közelítések, a kész ételek középértékei.")
    TextIn(name, "Név") { name = it }
    listOf("Kalória" to "kcal", "Fehérje" to "g", "Szénhidrát" to "g", "Zsír" to "g").chunked(2).forEachIndexed { r, two -> Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) { two.forEachIndexed { c, (n, u) -> NumField(v[r * 2 + c], n, Modifier.weight(1f), u, true) { v[r * 2 + c] = it } } } }
    val x = v.map { it.dbl() ?: -1.0 }; val good = name.isNotBlank() && x.all { it >= 0 } && x[1] + x[2] + x[3] <= 105 && x[0] <= 950
    BigButton("Kész", enabled = good) { ok(f.copy(name = name.trim(), kcal_100g = x[0], protein_100g = x[1], carbs_100g = x[2], fat_100g = x[3])) }
    if (!good) Muted("A fehérje, szénhidrát és zsír együtt legfeljebb 100 gramm lehet.")
}

/** Mit csinál épp a mikrofon, és hogy tényleg hall-e: a sáv a hangerővel mozog. */
@Composable
fun Listening(live: String) {
    val ph by Ear.phase.collectAsStateWithLifecycle(); val lv by Ear.level.collectAsStateWithLifecycle()
    if (ph == Ear.Phase.READ) LinearProgressIndicator(Modifier.fillMaxWidth()) else LinearProgressIndicator({ lv }, Modifier.fillMaxWidth())
    Text(when { ph == Ear.Phase.READ -> "Leírom, amit mondtál…"; live.isNotEmpty() -> live; ph == Ear.Phase.LISTEN -> "Hallgatlak, beszélj!"; else -> "Bekapcsolom a mikrofont…" }, Modifier.semantics { liveRegion = LiveRegionMode.Polite }, style = MaterialTheme.typography.titleMedium)
}

/** Egy letölthető beszédcsomag állapota. */
@Composable
fun PackState(pack: Pack, ready: String, wait: String, done: () -> Unit = {}) {
    val app = app(); val ok by pack.ready.collectAsStateWithLifecycle(); val at by pack.progress.collectAsStateWithLifecycle(); var bad by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(Unit) { pack.check(app) }
    if (ok) Muted(ready)
    else if (at != null) { Text("Letöltés: $at%"); LinearProgressIndicator({ at!! / 100f }, Modifier.fillMaxWidth()) }
    else { Muted(wait); OutlinedButton({ bad = null; app.scope.launch { bad = pack.download(app); if (bad == null) done() } }) { Text("Letöltöm (${pack.mb} MB)") }; bad?.let { Text(it, color = MaterialTheme.colorScheme.error) } }
}

/** Az internet nélküli beszédfelismerő bekapcsolása. */
@Composable
fun LocalEar() {
    val app = app(); val p by app.settings.flow.collectAsStateWithLifecycle(); val ok by Ear.pack.ready.collectAsStateWithLifecycle()
    PackState(Ear.pack, "Az internet nélküli felismerő letöltve.", "Van internet nélküli, a telefonon futó felismerő is. Magyarul többet téveszt, mint a telefoné.") { app.settings.update { it.copy(earLocal = true) } }
    if (ok) SwitchRow("Internet nélküli felismerő", "A hang el sem hagyja a telefont, de többet téveszt", p.earLocal) { v -> app.settings.update { it.copy(earLocal = v) } }
}
