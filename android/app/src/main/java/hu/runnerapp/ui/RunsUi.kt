package hu.runnerapp.ui

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.staggeredgrid.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.DirectionsRun
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import hu.runnerapp.core.*
import hu.runnerapp.data.*
import hu.runnerapp.track.RecState
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Az elemzéshez kellő állapot, ami minden változásra frissül. */
@Composable
fun rememberSnapshot(): Snapshot? {
    val repo = repo()
    val f = remember { combine(repo.dao.runs(), repo.dao.reports(), repo.dao.daily(), repo.dao.goal(), combine(repo.dao.allSets(), repo.dao.overrides()) { _, _ -> }) { _, _, _, _, _ -> repo.snapshot() }.flowOn(Dispatchers.Default) }
    return f.collectAsStateWithLifecycle(null).value
}

val Run.walk get() = Conf.isWalk(run_type)
val Run.sport get() = Conf.sport(run_type)
/** Futásnál tempó, minden másnál sebesség. */
fun Run.speed() = if (sport != "run") "${num(if (duration_s > 0) distance_m / duration_s * 3.6 else 0.0)} km/h" else "${pace()} /km"
fun Run.pace() = if (distance_m > 0) pace(duration_s / distance_m * 1000) else "–"
private val HM = DateTimeFormatter.ofPattern("HH:mm")

@Composable
fun RunRow(r: Run, top: Double? = null, proof: Proof? = null, onClick: () -> Unit) = ListRow(if (r.distance_m < 10 && r.sport != "run") typeHu(r.run_type) else "${num(r.distance_m / 1000, 2)} km · ${r.speed()}", "${relDate(localDate(r.start_time)).replaceFirstChar { it.uppercase() }} ${localDateTime(r.start_time).format(HM)} · ${typeHu(r.run_type)}" + (top?.let { " · max ${num(it)} km/h" } ?: ""),
    { PlanIcon(when (r.sport) { "walk" -> "WALK"; "bike" -> "BIKE"; "swim" -> "SWIM"; else -> "RUN" }, false) }, { if (proof?.level == "ok") Icon(Icons.Rounded.Verified, proof.title, Modifier.padding(end = 10.dp).size(18.dp), MaterialTheme.colorScheme.primary)
        Column(horizontalAlignment = Alignment.End) { Text(clock(r.duration_s)); r.avg_hr?.let { Muted("${num(it, 0)} bpm") } } }, onClick)

@Composable
fun RunsScreen() {
    val app = app(); val repo = app.repo; val nav = LocalNav.current; val snack = LocalSnack.current; val scope = rememberCoroutineScope(); val ctx = LocalContext.current
    val all by repo.dao.runs().collectAsStateWithLifecycle(emptyList())
    val live by app.recorder.flow.collectAsStateWithLifecycle(); val prefs by app.settings.flow.collectAsStateWithLifecycle()
    val s = rememberSnapshot()
    val runs = s?.runs ?: all.filter { Conf.sport(it.run_type) == "run" }
    var menu by remember { mutableStateOf(false) }
    val open = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris ->
        app.scope.launch {
            var ok = 0; var err = ""
            for (u in uris) runCatching { repo.importTrack(ctx.contentResolver.openInputStream(u)!!.use { it.readBytes().decodeToString() }) }.onSuccess { ok++ }.onFailure { err = it.message ?: "hibás fájl" }
            withContext(Dispatchers.Main) { snack("$ok futás importálva." + if (err.isNotEmpty()) " Kimaradt: $err." else "") }
        }
    }
    val rec = remember(s) { s?.let { x -> RunAnalysis.records(x.runsAsc.map { Triple(it.id, localDate(it.start_time), x.metricsOf(it)) }) }.orEmpty() }
    Screen("Futás", false, actions = {
        IconButton({ nav.navigate("trends") }) { Icon(Icons.Rounded.QueryStats, "Trendek") }
        Box { // a menü a gombjához igazodik
            IconButton({ menu = true }) { Icon(Icons.Rounded.MoreVert, "További műveletek") }
            DropdownMenu(menu, { menu = false }) {
                DropdownMenuItem({ Text("Összes futás térképe") }, { menu = false; nav.navigate("heatmap") })
                DropdownMenuItem({ Text("GPX vagy TCX importálása") }, { menu = false; open.launch(arrayOf("*/*")) })
                DropdownMenuItem({ Text("Az óra adatai") }, { menu = false; nav.navigate("health") })
                DropdownMenuItem({ Text("Mozgás felvitele kézzel") }, { menu = false; nav.navigate("manual_run") })
            }
        }
    }) {
        item { BigButton(if (prefs.belt.isNotEmpty()) "Vissza a futópadhoz" else if (live.state == RecState.IDLE) if (app.recorder.interrupted) "Megszakadt rögzítés folytatása" else "Mozgás indítása" else "Vissza a rögzítéshez", icon = Icons.AutoMirrored.Rounded.DirectionsRun) { nav.navigate("record") } }
        val ws = monday()
        val week = runs.filter { localDate(it.start_time) >= ws }
        val month = runs.filter { localDate(it.start_time).take(7) == today().take(7) }
        if (all.isEmpty()) { item { Empty(Icons.AutoMirrored.Rounded.DirectionsRun, "Még nincs futásod", "Indíts egyet, vagy importáld a régieket GPX-fájlból, illetve az órádról.") }; return@Screen }
        val walks = all.filter { it.walk && localDate(it.start_time) >= ws }
        val more = all.filter { !Conf.isRun(it.run_type) && !it.walk && localDate(it.start_time) >= ws }.groupBy { it.run_type }.map { (k, v) -> v.sumOf { it.distance_m }.let { d -> if (d >= 50) "${num(d / 1000)} km" to "${typeHu(k).lowercase()} a héten" else "${v.size}" to "${typeHu(k).lowercase()} a héten" } }
        item { Tile { StatGrid(listOfNotNull("${num(week.sumOf { it.distance_m } / 1000)} km" to "ezen a héten", "${num(month.sumOf { it.distance_m } / 1000)} km" to "ebben a hónapban", "${month.size}" to "futás a hónapban", if (walks.isEmpty()) null else "${num(walks.sumOf { it.distance_m } / 1000)} km" to "séta a héten") + more) } }
        item {
            Tile(title = "Heti kilométerek") {
                val w = (11 downTo 0).map { addDays(ws, -7 * it) }
                BarChart(w.map { m -> huDate(m) to runs.filter { monday(localDate(it.start_time)) == m }.sumOf { it.distance_m } / 1000 }, fmt = { num(it) }, detail = { i -> "${huDate(w[i])}-i hét: ${num(runs.filter { monday(localDate(it.start_time)) == w[i] }.sumOf { it.distance_m } / 1000)} km" })
            }
        }
        if (rec.isNotEmpty()) item {
            Tile(title = "Rekordok") {
                (distances("record").map { it.first to it.second } + ("longest" to "Leghosszabb") + ("top" to "Legnagyobb sebesség")).forEach { (k, l) ->
                    rec[k]?.let { r -> ListRow(l, huDate(r.date), trailing = { Text(if (k == "longest") "${num(r.value / 1000, 2)} km" else if (k == "top") "${num(r.value)} km/h" else clock(r.value), style = MaterialTheme.typography.titleMedium) }) { nav.navigate("run/${r.runId}") } }
                }
            }
        }
        if (s != null) item { SpeedTile(s) }
        wide { Section("Futások és más mozgások") }
        items(all, { it.id }) { r -> RunRow(r, s?.metrics?.get(r.id)?.topKmh, s?.metrics?.get(r.id)?.proof) { nav.navigate("run/${r.id}") } }
    }
}

/** A legnagyobb elért sebesség futásonként, mozgástípusonként külön, és a mindenkori csúcsok. */
@Composable
fun SpeedTile(s: Snapshot) {
    val nav = LocalNav.current; val d = LocalData.current
    var sel by androidx.compose.runtime.saveable.rememberSaveable { mutableStateOf("") }
    val by = remember(s) { (s.runs + s.walks + s.others).sortedBy { it.start_time }.mapNotNull { r -> s.metricsOf(r).topKmh?.let { r to it } }.groupBy { it.first.run_type } }
    Tile(title = "Maximális sebesség") {
        if (by.isEmpty()) { Muted("Az első GPS-szel rögzített futás után itt látod, melyiken mekkora volt a legnagyobb sebességed."); return@Tile }
        val kinds = by.keys.sortedByDescending { by.getValue(it).size }; val k = sel.takeIf { it in by } ?: kinds.first()
        by.filterKeys { Conf.isRun(it) }.values.flatten().maxByOrNull { it.second }?.let { Text("Eddigi leggyorsabb futva: ${num(it.second)} km/h", style = MaterialTheme.typography.titleLarge) }
        ChipFlow(kinds.map { it to typeHu(it) }, { it == k }) { sel = it }
        LineChart(listOf(Line("Maximális sebesség", by.getValue(k).map { (r, v) -> epoch(localDate(r.start_time)) to v }, d.orange, dots = true)), title = typeHu(k), yFmt = { num(it) }, xFmt = epochFmt, xDates = true, unit = " km/h")
        kinds.forEach { c -> val (r, v) = by.getValue(c).maxBy { it.second }; ListRow(typeHu(c), huDate(r.start_time), trailing = { Text("${num(v)} km/h", style = MaterialTheme.typography.titleMedium) }) { nav.navigate("run/${r.id}") } }
        Muted("A legalább 5 másodpercig tartott sebesség számít. Ami futva nem hihető (kerékpár, autó), az kimarad; futópadon és úszásnál nem mérhető.")
    }
}

@Composable
fun TrendsScreen() {
    val s = rememberSnapshot()
    val d = LocalData.current
    var n by androidx.compose.runtime.saveable.rememberSaveable { mutableIntStateOf(180) }
    Screen("Trendek") {
        wide { ChipRow(listOf(7 to "7 nap", 30 to "30 nap", 90 to "90 nap", 180 to "Fél év"), { n == it }) { n = it } }
        if (s == null) return@Screen
        val ms = s.runsAsc.map { it to s.metricsOf(it) }.filter { daysBetween(localDate(it.first.start_time), today()) <= n }
        fun line(f: (Run, RunMetrics) -> Double?) = ms.mapNotNull { (r, m) -> f(r, m)?.let { epoch(localDate(r.start_time)) to it } }
        item { SpeedTile(s) }
        val z2 = RunAnalysis.z2Trend(s.runs.map { DatedPace(localDate(it.start_time), s.metricsOf(it).z2Pace) }, today())
        item {
            Tile(title = "Aerob hatékonyság") {
                Muted("Átlagos tempó a Z2-ben (${s.bounds[1]}–${s.bounds[2]} bpm). Ha lefelé megy, ugyanazon a pulzuson gyorsabb vagy.")
                LineChart(listOf(Line("Z2-tempó", line { _, m -> m.z2Pace }, d.pace, dots = true)), yFmt = { pace(it) }, seconds = true, xFmt = epochFmt, xDates = true, unit = " /km")
                if (z2 != null) Text(if (z2 < -0.5) "Hetente ${num(-z2)} mp/km-rel gyorsulsz ugyanazon a pulzuson." else if (z2 > 0.5) "Hetente ${num(z2)} mp/km-rel lassulsz ugyanazon a pulzuson." else "Az utóbbi 8 hétben nagyjából változatlan.")
            }
        }
        item {
            Tile(title = "Becsült versenyidők") {
                val five = line { r, _ -> if (r.distance_m >= 2000) Profile.est5k(r.distance_m, r.duration_s, r.avg_hr, s.maxHr, s.profile?.resting_hr) else null }
                LineChart(listOf(Line("5 km", five, d.pace, dots = true)), yFmt = { clock(it) }, seconds = true, xFmt = epochFmt, xDates = true)
                val t = s.est5k()
                StatGrid(distances("predict").map { (_, l, m) -> m to l }.map { (m, l) -> clock(Profile.riegel(t, 5000.0, m)) to l }, 4)
                Muted("Becslés a futásaid tempójából és pulzusából.")
            }
        }
        item { Tile(title = "Kadencia") { LineChart(listOf(Line("Kadencia", line { _, m -> m.avgCadence }, d.cadence, dots = true)), xFmt = epochFmt, xDates = true, unit = " lépés/perc") } }
        item { Tile(title = "Lépéshossz") { LineChart(listOf(Line("Lépéshossz", line { _, m -> m.strideM }, d.cadence, dots = true)), yFmt = { num(it, 2) }, xFmt = epochFmt, xDates = true, unit = " m") } }
        item { Tile(title = "Nyugalmi pulzus") { LineChart(listOf(Line("Nyugalmi pulzus", s.daily.filter { daysBetween(it.date, today()) <= n }.mapNotNull { x -> x.resting_hr?.let { epoch(x.date) to it } }, d.hr)), xFmt = epochFmt, xDates = true, unit = " bpm") } }
    }
}

@Composable
fun HeatmapScreen() {
    val repo = repo(); val c = LocalData.current.orange
    val lines by produceState<List<Stretch>?>(null) {
        value = withContext(Dispatchers.Default) { repo.snapshot().runs.mapNotNull { r -> repo.dao.points(r.id)?.let { p -> runCatching { RunAnalysis.unpack(p.data) }.getOrNull() } }.flatMap { pts -> stretches(pts.filterIndexed { i, _ -> i % 4 == 0 || i == pts.lastIndex }) { c } } }
    }
    Scaffold { pad ->
        Column(Modifier.padding(pad).consumeWindowInsets(pad)) {
            val nav = LocalNav.current
            Row(Modifier.padding(4.dp, 8.dp), verticalAlignment = Alignment.CenterVertically) { IconButton({ nav.popBackStack() }) { Icon(Icons.Rounded.Close, "Vissza") }; Column { Text("Összes futás", style = MaterialTheme.typography.titleLarge); Muted("Minél erősebb a szín, annál többször futottál ott.") } }
            lines?.let { if (it.isEmpty()) Empty(Icons.Rounded.Map, "Még nincs útvonalad", "Az első GPS-szel rögzített futás után itt látod a térképen.") else RouteMap(Modifier.fillMaxSize().padding(top = 8.dp), it, alpha = 0.35f) }
        }
    }
}

@Composable
fun ManualRunScreen(first: String = "EASY") {
    val repo = repo(); val nav = LocalNav.current; val snack = LocalSnack.current; val scope = rememberCoroutineScope()
    var date by remember { mutableStateOf(today()) }; var at by remember { mutableStateOf("18:00") }; var km by remember { mutableStateOf("") }; var time by remember { mutableStateOf("") }; var hr by remember { mutableStateOf("") }; var type by remember { mutableStateOf(first) }; var kmh by remember { mutableStateOf("") }; var note by remember { mutableStateOf("") }
    Screen("Mozgás felvitele") {
        item {
            Tile {
                Fields({ m -> DateButton(date, "Nap", m) { date = it } }, { m -> OutlinedTextField(at, { at = it }, m, label = { Text("Kezdés") }, singleLine = true, shape = MaterialTheme.shapes.small) })
                ChipFlow(runTypes().map { it to typeHu(it) }, { type == it }) { type = it }
                if (Conf.sport(type) == "treadmill") { NumField(kmh, "Mekkora km/órára volt állítva?", Modifier.fillMaxWidth(), "km/h", true) { kmh = it }; Muted("Ebből és az időből kiszámolom a távot. Ha a pad kiírta a kilométert, elég azt beírni.") }
                Fields({ m -> NumField(km, "Táv", m, "km", true) { km = it } }, { m -> OutlinedTextField(time, { time = it }, m, label = { Text("Idő (32:30)") }, singleLine = true, shape = MaterialTheme.shapes.small) }, { m -> NumField(hr, "Átlagpulzus", m) { hr = it } })
                TextIn(note, "Megjegyzés") { note = it }
            }
        }
        item {
            BigButton("Mentés") {
                val t = parseTime(time); val sport = Conf.sport(type)
                val d = km.dbl()?.takeIf { it > 0 } ?: kmh.dbl()?.takeIf { sport == "treadmill" && it in 1.0..30.0 }?.let { v -> t?.let { Belt.distance(v, it.toDouble()) / 1000 } } ?: if (sport == "bike" || sport == "swim") 0.0 else null
                val s = runCatching { LocalDate.parse(date).atTime(LocalTime.parse(at.padStart(5, '0'))).atZone(ZoneId.systemDefault()).toInstant() }.getOrNull()
                if (d == null || t == null || t <= 0 || s == null) snack(if (sport == "treadmill") "Add meg a sebességet vagy a távot, az időt (perc:mp) és a kezdést (óra:perc)." else "Add meg a távot, az időt (perc:mp) és a kezdést (óra:perc).")
                else scope.launch { val id = repo.saveRun(Run(start_time = ISO_UTC.format(s), end_time = ISO_UTC.format(s.plusSeconds(t.toLong())), distance_m = d * 1000, duration_s = t.toDouble(), moving_time_s = t.toDouble(), avg_hr = hr.dbl(), kcal = repo.beltKcal(type, d * 1000), run_type = type, source = "MANUAL", note = note), emptyList()); nav.popBackStack(); nav.navigate("run/$id") }
            }
        }
    }
}
