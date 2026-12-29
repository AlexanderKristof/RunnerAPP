package hu.runnerapp.ui

import android.content.Intent
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.staggeredgrid.rememberLazyStaggeredGridState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.staggeredgrid.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import androidx.core.content.FileProvider
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import hu.runnerapp.core.*
import hu.runnerapp.data.*
import java.io.File
import kotlin.math.abs
import kotlin.math.floor
import kotlin.math.max
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Egy futás pontonkénti sorozatai a grafikonokhoz és a térképhez. */
class RunSeries(raw: List<Point>) {
    val pts = RunAnalysis.cleanAlt(raw).first
    val s = RunAnalysis.series(pts)
    /** mp/km; álló vagy nagyon lassú szakaszon null. */
    val pace = s.v.map { if (it > 0.9) 1000 / it else null }
    val grade: List<Double?> = run {
        val alt = pts.map { it.alt }
        if (alt.all { it == null }) pts.map { null } else {
            var lo = 0; var hi = 0
            pts.indices.map { i -> while (s.d[i] - s.d[lo] > 40) lo++; while (hi + 1 < pts.size && s.d[hi + 1] - s.d[i] <= 40) hi++; val a = alt[lo]; val b = alt[hi]; val dd = s.d[hi] - s.d[lo]; if (a != null && b != null && dd > 20) (b - a) / dd * 100 else null }
        }
    }
    /** A tempógrafikon alja: egy-egy séta ne nyomja össze a futás részleteit. */
    val slowCap = pace.filterNotNull().sorted().let { if (it.isEmpty()) 900.0 else minOf(900.0, it[it.size * 9 / 10] * 1.15) }
    val step = max(1, pts.size / 500)
    fun idx(x: Double, byKm: Boolean): Int { val xs = if (byKm) s.d else s.at; val v = if (byKm) x * 1000 else x * 60; var i = xs.toList().binarySearch(v); if (i < 0) i = (-i - 1).coerceAtMost(xs.lastIndex); return i }
    fun x(i: Int, byKm: Boolean) = if (byKm) s.d[i] / 1000 else s.at[i] / 60
    fun line(byKm: Boolean, f: (Int) -> Double?): List<Pair<Double, Double?>> = (pts.indices step step).map { x(it, byKm) to f(it) }
}

private fun quantiles(v: List<Double?>): List<Double> { val s = v.filterNotNull().sorted(); return if (s.size < 5) emptyList() else (1..4).map { s[s.size * it / 5] } }

/** Pontonkénti szín és a hozzá tartozó jelmagyarázat. */
private fun coloring(mode: String, r: RunSeries, bounds: List<Int>, d: DataColors, kmh: Boolean = false): Pair<(Int) -> Color, List<Pair<Color, String>>> {
    if (mode == "hr") return ({ i: Int -> r.pts[i].hr?.let { d.zones[Profile.zoneOf(it, bounds) - 1] } ?: Color.Gray }) to d.zones.mapIndexed { i, c -> c to "Z${i + 1}" }
    val ramp = listOf(Color(0xFF9DC8F7), Color(0xFF519CED), Color(0xFF2370CD), Color(0xFF1757AC), Color(0xFF0E3D7E))
    val v = when (mode) { "cad" -> r.pts.map { it.cad }; "grade" -> r.grade; else -> r.pace }
    if (mode == "grade") { val c = listOf(Color(0xFF1757AC), Color(0xFF6AABF1), Color(0xFF9A9A9A), Color(0xFFF47230), Color(0xFFB02A2B)); return ({ i: Int -> v[i]?.let { c[if (it < -4) 0 else if (it < -1.5) 1 else if (it <= 1.5) 2 else if (it <= 4) 3 else 4] } ?: Color.Gray }) to c.zip(listOf("lejtő >4%", "enyhe lejtő", "sík", "enyhe emelkedő", "emelkedő >4%")) }
    val q = quantiles(v)
    val inv = mode == "pace" // kisebb mp/km = gyorsabb = sötétebb
    val f = if (inv && kmh) { x: Double -> "${num(3600 / x)} km/h" } else if (inv) { x: Double -> pace(x) } else { x: Double -> num(x, 0) }
    val col = { i: Int -> v[i]?.let { x -> q.count { x > it }.let { ramp[if (inv) 4 - it else it] } } ?: Color.Gray }
    return col to if (q.isEmpty()) emptyList() else listOf(ramp[0] to if (inv) "lassabb: ${f(q[3])}+" else "alacsony: <${f(q[0])}", ramp[4] to if (inv) "gyorsabb: ${f(q[0])} alatt" else "magas: ${f(q[3])}+")
}

@Composable
fun RunScreen(id: String) {
    val app = app(); val repo = app.repo; val nav = LocalNav.current; val snack = LocalSnack.current; val scope = rememberCoroutineScope(); val ctx = LocalContext.current; val d = LocalData.current
    val run by repo.dao.run(id).collectAsStateWithLifecycle(null)
    var fresh by remember { mutableIntStateOf(0) }
    val view by produceState<RunView?>(null, run, fresh, LocalConfig.current) { value = repo.runView(id) }
    val snap = rememberSnapshot(); val gone by produceState(false, run) { value = repo.detailDeleted(id) }
    val r = run; val v = view
    val ser = remember(v?.points) { v?.points?.takeIf { it.size >= 2 }?.let { RunSeries(it) } }
    var cur by remember { mutableStateOf<Int?>(null) }
    var mode by remember { mutableStateOf("pace") }; var byKm by remember { mutableStateOf(true) }; var play by remember { mutableStateOf(false) }
    var menu by remember { mutableStateOf(false) }; var edit by remember { mutableStateOf(false) }; var ask by remember { mutableStateOf(false) }
    var seg by remember { mutableStateOf<At?>(null) }
    val list = rememberLazyStaggeredGridState(); val size = windowSize(); val two = size.twoPane && ser != null
    /** A megállapításhoz tartozó szakasz kijelölése a térképen, a grafikonokon és a részidőknél. */
    fun show(a: At) { play = false; seg = a; ser?.let { cur = it.idx(a.fromS / 60, false) }; if (!two) scope.launch { list.animateScrollToItem(0) } }
    LaunchedEffect(play) { while (play && ser != null) { val n = (cur ?: 0) + max(1, ser.pts.size / 400); if (n >= ser.pts.size) { play = false; cur = ser.pts.lastIndex } else cur = n; delay(50) } }
    val bounds = snap?.bounds ?: Profile.hrBounds(Conf.n("default_max_hr"), null)
    @Composable fun mapPart(fill: ColumnScope?) {
        if (ser == null || r == null || v == null) return
        val m = v.metrics
        val (col, legend) = remember(ser, mode, bounds, d) { coloring(mode, ser, bounds, d, r?.sport == "bike") }
        val lines = remember(ser, mode, bounds, d) { stretches(ser.pts, col) }
        val marks = remember(ser) { (1..(m.distanceM / 1000).toInt()).map { k -> Mark(ser.pts[ser.idx(k.toDouble(), true)], "$k", Color(0xFF333333)) } }
        fun km(k: Int?) = if (k == null) null else ser.pts.subList(ser.idx(k - 1.0, true), ser.idx(k.toDouble(), true) + 1)
        val mark = seg?.let { a -> ser.pts.subList(ser.idx(a.fromS / 60, false), ser.idx(a.toS / 60, false) + 1).takeIf { it.size > 1 } }
        val sel = MaterialTheme.colorScheme.tertiary
        val under = remember(ser, d, seg, sel) { if (mark != null) listOf(Stretch(mark, sel)) else listOfNotNull(km(m.fastestKm)?.let { Stretch(it, d.good) }, km(m.slowestKm.takeIf { it != m.fastestKm })?.let { Stretch(it, d.warn) }) }
        val body: @Composable () -> Unit = {
            RouteMap((if (fill != null) with(fill) { Modifier.weight(1f) } else Modifier.height(if (size.short) 240.dp else 340.dp)).fillMaxWidth().clip(MaterialTheme.shapes.medium).testTag("térkép"), lines, ser.pts, under, marks, cur?.let { ser.pts.getOrNull(it) }) { cur = it }
            ChipRow(listOfNotNull("pace" to if (r.sport == "bike") "Sebesség" else "Tempó", if (r.avg_hr != null) "hr" to "Pulzus" else null, if (r.avg_cadence != null) "cad" to "Kadencia" else null, if (ser.grade.any { it != null }) "grade" to "Emelkedés" else null), { mode == it }) { mode = it }
            @OptIn(ExperimentalLayoutApi::class) FlowRow(horizontalArrangement = Arrangement.spacedBy(12.dp)) { legend.forEach { (c, t) -> LegendItem(c, t) }; if (mark != null) LegendItem(sel, "kijelölt szakasz") else if (under.size == 2) { LegendItem(d.good, "leggyorsabb km"); LegendItem(d.warn, "leglassabb km") } }
        }
        if (fill != null) body() else Column(verticalArrangement = Arrangement.spacedBy(8.dp)) { body() }
    }
    @Composable fun playPart() {
        if (ser == null) return
        Tile {
            val i = cur ?: 0; val p = ser.pts[i]
            Row(verticalAlignment = Alignment.CenterVertically) {
                IconButton({ if (!play && (cur ?: 0) >= ser.pts.lastIndex) cur = 0; play = !play }) { Icon(if (play) Icons.Rounded.Pause else Icons.Rounded.PlayArrow, if (play) "Megállítás" else "Visszajátszás") }
                Slider(i.toFloat(), { cur = it.toInt() }, Modifier.weight(1f), valueRange = 0f..ser.pts.lastIndex.toFloat())
            }
            seg?.let { a -> Row(verticalAlignment = Alignment.CenterVertically) { val x = ser.idx(a.fromS / 60, false); val y = ser.idx(a.toS / 60, false); Text("Kijelölve: ${num(ser.s.d[x] / 1000, 2)}–${num(ser.s.d[y] / 1000, 2)} km", Modifier.weight(1f)); TextButton({ seg = null }) { Text("Kijelölés törlése") } } }
            StatGrid(listOf("${num(ser.s.d[i] / 1000, 2)} km" to clock(ser.s.at[i]), (ser.pace[i]?.let { if (r?.sport == "bike") num(3600 / it) else pace(it) } ?: "–") to (if (r?.sport == "bike") "km/h" else "tempó"), (p.hr?.let { num(it, 0) } ?: "–") to "pulzus", (p.cad?.let { num(it, 0) } ?: "–") to "kadencia"), 4)
        }
    }
    Screen(r?.let { typeHu(it.run_type) }.orEmpty(), state = list, side = if (two && r != null && v != null) ({ mapPart(this); if (!size.short) playPart() }) else null, actions = {
        Box { // a menü a gombjához igazodik
            IconButton({ menu = true }) { Icon(Icons.Rounded.MoreVert, "További műveletek") }
            DropdownMenu(menu, { menu = false }) {
                DropdownMenuItem({ Text("Típus és megjegyzés") }, { menu = false; edit = true })
                DropdownMenuItem({ Text("Összehasonlítás") }, { menu = false; nav.navigate("compare/$id") })
                if (ser != null) DropdownMenuItem({ Text("GPX exportálása") }, { menu = false; scope.launch {
                    val f = withContext(Dispatchers.IO) { File(ctx.cacheDir, "gpx").apply { mkdirs() }.resolve("futas-${localDate(r!!.start_time)}.gpx").apply { writeText(Gpx.export(r.start_time, ser.pts, "Futás ${localDate(r.start_time)}")) } }
                    val u = FileProvider.getUriForFile(ctx, "${ctx.packageName}.files", f)
                    ctx.startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).setType("application/gpx+xml").putExtra(Intent.EXTRA_STREAM, u).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION), "GPX megosztása"))
                } })
                DropdownMenuItem({ Text("Törlés") }, { menu = false; ask = true })
            }
        }
    }) {
        if (r == null || v == null) return@Screen
        val m = v.metrics
        wide { Muted(huStamp(r.start_time) + if (r.note.isNotEmpty()) " · ${r.note}" else "") }
        if (ser != null) {
            if (!two) { item { mapPart(null) }; item { playPart() } }
        }
        item { val ch = v.report.change
            ReportTile(v.report.title, v.report.numbers, v.report.findings, onShow = if (ser != null) ::show else null, week = if (ch == null || ch.date < today()) null else ({
                FilledTonalButton({ scope.launch { repo.applyChange(id)?.let { snack("A terv átírva: ${huDate(it, true)}."); fresh++ } } }) { Text("Terv átírása: ${huDate(ch.date)} ${typeHu(ch.toType).lowercase()}") }
            }))
        }
        item {
            Tile {
                StatGrid(listOfNotNull(if (m.distanceM >= 10) "${num(m.distanceM / 1000, 2)} km" to "táv" else null, clock(m.durationS) to "idő", if (r.sport != "run") (r.speed() to if (r.sport == "treadmill") "szalagsebesség" else "átlagsebesség").takeIf { m.distanceM >= 10 } else pace(m.avgPace) to "átlagtempó /km", clock(m.movingTimeS) to "mozgási idő", m.topKmh?.let { "${num(it)} km/h" to "max. sebesség" },
                    r.avg_hr?.let { num(it, 0) to "átlagpulzus" }, r.max_hr?.let { num(it, 0) to "maxpulzus" }, r.avg_cadence?.let { num(it, 0) to "lépés/perc" }, m.strideM?.let { "${num(it, 2)} m" to "lépéshossz" },
                    (r.elevation_gain_m ?: m.elevationGainM)?.let { "${num(it, 0)} m" to "emelkedés" }, (r.kcal ?: m.kcal)?.let { num(it, 0) to "kcal" }))
                if (r.source == "APP_GPS" && r.hr_matched == 0 && r.sport != "treadmill") HrPart(r, remember(ser) { ser?.let { RunAnalysis.hrCoverage(it.pts) } ?: 0.0 })
                if (gone) Muted("Az útvonal és a másodperces adatok a beállításod szerint már törlődtek a telefonról. Az összesítés és az elemzés megmaradt.")
                else if (r.source == "HEALTH_CONNECT" && ser == null && r.sport != "treadmill" && r.sport != "swim") RoutePart(r)
            }
        }
        if (r.sport == "treadmill") item { BeltTile(r) }
        m.proof?.let { pr -> if (pr.level.isEmpty()) wide { Muted(pr.text) } else item {
            Tile { Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Icon(Icons.Rounded.Verified, null, tint = MaterialTheme.colorScheme.primary)
                Column { Text(pr.title, style = MaterialTheme.typography.titleMedium); Text(pr.text) }
            } }
        } }
        if (m.odd) item {
            Tile(title = "Ez nem futásnak tűnik", color = MaterialTheme.colorScheme.tertiaryContainer) {
                Text("Olyan gyors szakasz van benne, ami futva nem jellemző, ezért nem számít a rekordok és az átlagok közé.")
                if (r.sport != "bike") FilledTonalButton({ scope.launch { repo.setType(id, "BIKE"); snack("Átírva kerékpárra.") } }) { Text("Kerékpár volt") }
            }
        }
        if (r.sport != "bike" && r.sport != "swim") item { RunExtraTile(r) }
        if (ser != null) item {
            Tile(title = "Grafikonok", trailing = { ChipRow(listOf(true to "Táv", false to "Idő"), { byKm == it }) { byKm = it } }) {
                val xf: (Double) -> String = { if (byKm) "${num(it, 2)} km" else "${num(it, 0)} p" }
                val set: (Double?) -> Unit = { x -> play = false; cur = x?.let { ser.idx(it, byKm) } }
                val c = cur?.let { ser.x(it, byKm) }
                val band = seg?.let { ser.x(ser.idx(it.fromS / 60, false), byKm) to ser.x(ser.idx(it.toS / 60, false), byKm) }
                val pl = remember(ser, byKm) { ser.line(byKm) { ser.pace[it]?.coerceAtMost(ser.slowCap) } }
                if (r.sport == "bike") LineChart(listOf(Line("Sebesség", remember(ser, byKm) { ser.line(byKm) { ser.s.v[it] * 3.6 } }, d.pace)), title = "Sebesség", yFmt = { num(it) }, xFmt = xf, cursor = c, onCursor = set, band = band, unit = " km/h")
                else LineChart(listOf(Line("Tempó", pl, d.pace)), title = "Tempó", yFmt = { pace(it) }, seconds = true, invertY = true, xFmt = xf, cursor = c, onCursor = set, band = band, unit = " /km")
                if (r.avg_hr != null) LineChart(listOf(Line("Pulzus", remember(ser, byKm) { ser.line(byKm) { ser.pts[it].hr } }, d.hr)), title = "Pulzus", xFmt = xf, cursor = c, onCursor = set, band = band, unit = " bpm", whole = true)
                if (r.avg_cadence != null) LineChart(listOf(Line("Kadencia", remember(ser, byKm) { ser.line(byKm) { ser.pts[it].cad } }, d.cadence)), title = "Kadencia", height = 120.dp, xFmt = xf, cursor = c, onCursor = set, band = band, unit = " lépés/perc", whole = true)
                if (ser.pts.any { it.alt != null }) LineChart(listOf(Line("Magasság", remember(ser, byKm) { ser.line(byKm) { ser.pts[it].alt } }, MaterialTheme.colorScheme.outline, area = true)), title = "Magasság", height = 110.dp, xFmt = xf, cursor = c, onCursor = set, band = band, unit = " m")
                Muted("Húzd az ujjad a grafikonon, vagy koppints a térképre: a pont mindenhol együtt mozog. Két ujjal nagyíthatsz.")
            }
        }
        m.zonesS?.takeIf { it.sum() > 0 }?.let { z -> item { Tile(title = "Idő a pulzuszónákban") { ZonesDonut(z, bounds, "összesen") } } }
        if (m.splits.isNotEmpty()) item {
            Tile(title = "Km-részidők") {
                val full = m.splits.filter { it.distanceM >= 999 }; val bike = r.sport == "bike"
                if (full.size > 1 && !bike) BarChart(full.map { "${it.km}" to it.pace }, title = "Tempó kilométerenként", fmt = { pace(it) }, floor = floor(full.minOf { it.pace } * 0.85), colors = full.map { if (it.km == m.fastestKm) d.good else if (it.km == m.slowestKm) d.warn else d.pace }, selected = full.indexOfFirst { it.km == seg?.km?.toInt() }.takeIf { it >= 0 }, onSelect = if (ser == null) null else ({ i -> val k = full[i].km; show(At(k.toDouble(), ser.s.at[ser.idx(k - 1.0, true)], ser.s.at[ser.idx(k.toDouble(), true)])) }), detail = { i -> "${full[i].km}. km: ${pace(full[i].pace)} /km" })
                Row { listOf("km", if (bike) "km/h" else "tempó", "pulzus", "kadencia").forEach { Text(it, Modifier.weight(1f), style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant) } }
                m.splits.forEach { s -> Row(if (s.km == seg?.km?.toInt()) Modifier.background(MaterialTheme.colorScheme.tertiaryContainer) else Modifier) { Text(if (s.distanceM >= 999) "${s.km}" else num(s.distanceM / 1000, 2), Modifier.weight(1f)); Text((if (bike) num(3600 / s.pace) else pace(s.pace)) + if (s.km == m.fastestKm) " ▲" else if (s.km == m.slowestKm) " ▼" else "", Modifier.weight(1f)); Text(s.avgHr?.let { num(it, 0) } ?: "–", Modifier.weight(1f)); Text(s.avgCadence?.let { num(it, 0) } ?: "–", Modifier.weight(1f)) } }
            }
        }
        if (ser != null && r.sport != "bike") item {
            Tile(title = "Tempóeloszlás") {
                val h = remember(ser) { val b = sortedMapOf<Int, Double>(); for (i in 1 until ser.pts.size) ser.pace[i]?.let { p -> val k = (p / 15).toInt() * 15; if (k < 900) b[k] = (b[k] ?: 0.0) + ser.s.at[i] - ser.s.at[i - 1] }; val tot = b.values.sum(); val keep = b.filterValues { it > tot * 0.004 }; if (keep.isEmpty()) emptyList() else (keep.keys.min()..keep.keys.max() step 15).map { pace(it.toDouble()) to (b[it] ?: 0.0) / 60 } }
                BarChart(h, title = "Percek 15 mp-es tempósávonként", fmt = { num(it) })
            }
        }
        val slow = m.segments.filter { it.kind != "run" && r.sport == "run" }
        if (slow.isNotEmpty()) item { Tile(title = "Séta és megállás") { Text("Séta: ${clock(m.walkS)}, állás: ${clock(m.standS)}"); slow.take(8).forEach { s -> ListRow(if (s.kind == "walk") "Séta" else "Állás", "${clock(s.startS)}-nál, ${clock(s.endS - s.startS)} hosszan", trailing = { Text("${num(s.distanceM, 0)} m") }) { show(At(fromS = s.startS, toS = s.endS)) } } } }
        if (r.sport != "treadmill" && r.sport != "swim") item { SameRoute(r, ser?.pts) }
    }
    if (edit && r != null) Sheet({ edit = false }) {
        var t by remember { mutableStateOf(r.run_type) }; var n by remember { mutableStateOf(r.note) }
        Text("Típus", style = MaterialTheme.typography.titleLarge); ChipFlow(runTypes().map { it to typeHu(it) }, { t == it }) { t = it }; TextIn(n, "Megjegyzés") { n = it }
        BigButton("Mentés") { scope.launch { repo.save(r.copy(run_type = t, note = n)); repo.processRun(r.id); edit = false } }
    }
    if (ask && r != null) Confirm("Törlöd ezt az edzést?", "Az útvonal és az elemzés is törlődik, a PC-ről is.", "Törlés", { ask = false }) { scope.launch { repo.deleteRun(r); snack("Törölve."); nav.popBackStack() } }
}

/** Futópad: beltérben nincs GPS, a távot a beállított sebességből számoljuk. */
@Composable
private fun BeltTile(r: Run) {
    val repo = repo(); val scope = rememberCoroutineScope(); val known = r.distance_m >= 10 && r.duration_s > 0
    var v by remember(r.distance_m) { mutableStateOf(if (known) num(r.distance_m / r.duration_s * 3.6) else "") }
    Tile(title = "Futópad", color = if (known) MaterialTheme.colorScheme.surfaceContainer else MaterialTheme.colorScheme.tertiaryContainer) {
        Text(if (known) "A szalag sebességéből számoltam a távot. Ha nem annyi volt, írd át." else "Mekkora km/órára volt állítva a futópad? Ebből és az időből kiszámolom, nagyjából mennyit futottál.")
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            NumField(v, "Sebesség", Modifier.weight(1f), "km/h", true) { v = it }
            Button({ v.dbl()?.let { x -> scope.launch { repo.setBelt(r.id, x) } } }, enabled = v.dbl()?.let { it in 1.0..30.0 } == true) { Text("Számolás") }
        }
        Muted("Beltérben nincs GPS, ezért legnagyobb sebességet itt nem mérek.")
    }
}

/** Korábbi futások azonos útvonalon. */
@Composable
private fun SameRoute(r: Run, pts: List<Point>?) {
    val repo = repo(); val nav = LocalNav.current
    val same by produceState<List<Run>?>(null, pts) { value = if (pts == null) emptyList() else withContext(Dispatchers.Default) { sameRoutes(repo, r, pts) } }
    Tile(title = "Ugyanezen az útvonalon") {
        when { same == null -> Muted("Keresés…"); same!!.isEmpty() -> Muted(if (r.walk) "Még nincs másik sétád ezen az útvonalon." else if (r.sport == "bike") "Még nincs másik köröd ezen az útvonalon." else "Még nincs másik futásod ezen az útvonalon."); else -> {
            val all = (same!! + r).sortedBy { it.start_time }
            if (r.sport == "bike") LineChart(listOf(Line("Átlagsebesség", all.map { epoch(localDate(it.start_time)) to it.distance_m / it.duration_s * 3.6 }, LocalData.current.pace, dots = true)), yFmt = { num(it) }, xFmt = epochFmt, xDates = true, unit = " km/h")
            else LineChart(listOf(Line("Átlagtempó", all.map { epoch(localDate(it.start_time)) to it.duration_s / it.distance_m * 1000 }, LocalData.current.pace, dots = true)), yFmt = { pace(it) }, seconds = true, invertY = true, xFmt = epochFmt, xDates = true, unit = " /km")
            same!!.take(5).forEach { o -> val diff = (r.duration_s / r.distance_m - o.duration_s / o.distance_m) * 1000; ListRow(huDate(o.start_time), o.speed() + (o.avg_hr?.let { " · ${num(it, 0)} bpm" } ?: ""), trailing = { Text(if (abs(diff) < 1) "azonos" else "${num(abs(diff), 0)} mp/km-rel ${if (diff < 0) "gyorsabb" else "lassabb"} most") }) { nav.navigate("compare/${r.id}?other=${o.id}") } }
        } }
        TextButton({ nav.navigate("compare/${r.id}") }) { Text("Összehasonlítás egy másikkal") }
    }
}

suspend fun sameRoutes(repo: Repo, r: Run, pts: List<Point>): List<Run> = repo.dao.runs().first().filter { it.id != r.id && it.sport == r.sport && abs(it.distance_m - r.distance_m) <= 0.1 * max(it.distance_m, r.distance_m) }.take(60)
    .filter { o -> repo.dao.points(o.id)?.let { p -> runCatching { RunAnalysis.sameRoute(pts, RunAnalysis.unpack(p.data)) }.getOrDefault(false) } ?: false }

@Composable
fun CompareScreen(id: String, first: String?) {
    val repo = repo(); val d = LocalData.current
    val all by repo.dao.runs().collectAsStateWithLifecycle(emptyList())
    var other by remember { mutableStateOf(first?.ifEmpty { null }) }; var pick by remember { mutableStateOf(false) }; var cur by remember { mutableStateOf<Double?>(null) }
    val a by produceState<RunView?>(null, id) { value = repo.runView(id) }
    val b by produceState<RunView?>(null, other) { value = other?.let { repo.runView(it) } }
    val runs = all.filter { it.sport == (a?.run?.sport ?: "run") } // futást futással, sétát sétával
    LaunchedEffect(runs, a) { val x = a; if (other == null && x != null) other = (sameRoutes(repo, x.run, x.points).firstOrNull() ?: runs.filter { it.id != id && it.run_type == x.run.run_type }.minByOrNull { abs(it.distance_m - x.run.distance_m) } ?: runs.firstOrNull { it.id != id })?.id }
    val x = a; val y = b
    Screen("Összehasonlítás") {
        if (x == null) return@Screen
        if (runs.size < 2) { item { Empty(Icons.Rounded.CompareArrows, "Nincs mivel összevetni", "Két futás vagy két séta után itt teheted egymás mellé őket.") }; return@Screen }
        item { Tile { LegendItem(d.blue, "${huDate(x.run.start_time)} · ${num(x.run.distance_m / 1000, 2)} km · ${typeHu(x.run.run_type)}"); if (y != null) LegendItem(d.orange, "${huDate(y.run.start_time)} · ${num(y.run.distance_m / 1000, 2)} km · ${typeHu(y.run.run_type)}"); TextButton({ pick = true }) { Text("Másik választása") } } }
        if (y == null) return@Screen
        val sx = if (x.points.size > 1) RunSeries(x.points) else null; val sy = if (y.points.size > 1) RunSeries(y.points) else null
        if (sx != null && sy != null) item {
            Tile(title = "Táv szerint") {
                fun ls(f: (RunSeries, Int) -> Double?) = listOf(Line(huDate(x.run.start_time), sx.line(true) { f(sx, it) }, d.blue), Line(huDate(y.run.start_time), sy.line(true) { f(sy, it) }, d.orange))
                LineChart(ls { s, i -> s.pace[i]?.coerceAtMost(max(sx.slowCap, sy.slowCap)) }, title = "Tempó", yFmt = { pace(it) }, seconds = true, invertY = true, xFmt = { "${num(it, 2)} km" }, cursor = cur, onCursor = { cur = it }, unit = " /km")
                if (x.run.avg_hr != null && y.run.avg_hr != null) LineChart(ls { s, i -> s.pts[i].hr }, title = "Pulzus", xFmt = { "${num(it, 2)} km" }, cursor = cur, onCursor = { cur = it }, unit = " bpm")
            }
        }
        item {
            Tile(title = "Számokban") {
                val p = x.metrics; val q = y.metrics
                @Composable fun row(l: String, u: Double?, w: Double?, f: (Double) -> String) { if (u != null && w != null) Row(Modifier.padding(vertical = 3.dp)) { Text(l, Modifier.weight(1.6f)); Text(f(u), Modifier.weight(1f)); Text(f(w), Modifier.weight(1f)); val z = u - w; Text(if (f(abs(z)) == f(0.0)) "=" else (if (z > 0) "+" else "−") + f(abs(z)), Modifier.weight(1f)) } }
                Row { listOf("" to 1.6f, "ez" to 1f, "másik" to 1f, "eltérés" to 1f).forEach { (t, w) -> Text(t, Modifier.weight(w), style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant) } }
                row("Tempó", p.avgPace, q.avgPace) { pace(it) }; row("Pulzus", p.avgHr, q.avgHr) { num(it, 0) }; row("Kadencia", p.avgCadence, q.avgCadence) { num(it, 0) }; row("Lépéshossz", p.strideM, q.strideM) { "${num(it, 2)} m" }
                row("Max. sebesség", p.topKmh, q.topKmh) { "${num(it)} km/h" }
                row("Z2-tempó", p.z2Pace, q.z2Pace) { pace(it) }; row("Pulzusdrift", p.decoupling, q.decoupling) { "${num(it)}%" }; row("Emelkedés", p.elevationGainM, q.elevationGainM) { "${num(it, 0)} m" }
                distances("record").forEach { (k, l) -> row("Legjobb $l", p.bestEfforts[k], q.bestEfforts[k]) { clock(it) } }
            }
        }
    }
    if (pick) Sheet({ pick = false }, false) { Text("Melyikkel vessük össze?", style = MaterialTheme.typography.titleLarge); androidx.compose.foundation.lazy.LazyColumn(Modifier.fillMaxHeight(0.7f)) { items(runs.filter { it.id != id }) { RunRow(it) { other = it.id; pick = false } } } }
}
