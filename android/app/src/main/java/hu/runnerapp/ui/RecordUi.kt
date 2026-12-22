package hu.runnerapp.ui

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.PowerManager
import android.provider.Settings
import android.view.WindowManager
import androidx.activity.compose.LocalActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.onLongClick
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import androidx.core.net.toUri
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.google.android.gms.location.LocationCallback
import com.google.android.gms.location.LocationRequest
import com.google.android.gms.location.LocationResult
import com.google.android.gms.location.LocationServices
import com.google.android.gms.location.Priority
import hu.runnerapp.core.*
import hu.runnerapp.data.*
import hu.runnerapp.track.Live
import hu.runnerapp.track.RecState
import hu.runnerapp.track.RunService
import kotlinx.coroutines.launch


private fun Context.has(p: String) = ContextCompat.checkSelfPermission(this, p) == PackageManager.PERMISSION_GRANTED

/** GPS bemelegítése a rajt előtt: csak a pontosságot mutatja. */
@SuppressLint("MissingPermission")
@Composable
private fun gpsAccuracy(on: Boolean): Point? {
    val ctx = LocalContext.current
    var p by remember { mutableStateOf<Point?>(null) }
    if (!LocalMapStub.current) DisposableEffect(on) {
        val c = LocationServices.getFusedLocationProviderClient(ctx)
        val cb = object : LocationCallback() { override fun onLocationResult(r: LocationResult) { r.lastLocation?.let { p = Point(0.0, it.latitude, it.longitude, it.accuracy.toDouble()) } } }
        if (on && ctx.has(Manifest.permission.ACCESS_FINE_LOCATION)) c.requestLocationUpdates(LocationRequest.Builder(Priority.PRIORITY_HIGH_ACCURACY, 1000).build(), cb, ctx.mainLooper)
        onDispose { c.removeLocationUpdates(cb) }
    }
    return p
}

@Composable
fun RecordScreen() {
    val app = app(); val nav = LocalNav.current
    val live by app.recorder.flow.collectAsStateWithLifecycle()
    val act = LocalActivity.current
    DisposableEffect(Unit) { act?.window?.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON); onDispose { act?.window?.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON) } }
    if (live.state == RecState.IDLE) StartPane() else LivePane(live) { id -> nav.popBackStack(); if (id != null) nav.navigate("run/$id") }
}

@Composable
private fun StartPane() {
    val app = app(); val ctx = LocalContext.current; val scope = rememberCoroutineScope(); val snack = LocalSnack.current
    val p by app.settings.flow.collectAsStateWithLifecycle()
    val day by remember { app.repo.dao.planDays(today(), today()) }.collectAsStateWithLifecycle(emptyList())
    val plan = day.firstOrNull()?.takeIf { it.type == "RUN" && it.status != "done" }?.let { parse<RunPlan>(it.run_plan) }
    var loc by remember { mutableStateOf(ctx.has(Manifest.permission.ACCESS_FINE_LOCATION)) }
    var battery by remember { mutableStateOf(ctx.getSystemService(PowerManager::class.java).isIgnoringBatteryOptimizations(ctx.packageName)) }
    var ask by remember { mutableStateOf(false) }
    val gps = gpsAccuracy(loc)
    val exempt = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { battery = ctx.getSystemService(PowerManager::class.java).isIgnoringBatteryOptimizations(ctx.packageName) }
    fun go() { if (app.recorder.interrupted) RunService.resume(ctx) else RunService.start(ctx) }
    val perms = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { r ->
        loc = r[Manifest.permission.ACCESS_FINE_LOCATION] == true || ctx.has(Manifest.permission.ACCESS_FINE_LOCATION)
        if (loc) go() else snack("Pontos helyadat nélkül nem tudjuk rögzíteni a futást.")
    }
    fun tryStart() {
        val need = listOfNotNull(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION, if (Build.VERSION.SDK_INT >= 33) Manifest.permission.POST_NOTIFICATIONS else null).filter { !ctx.has(it) }
        if (need.isEmpty() || (loc && need == listOf(Manifest.permission.POST_NOTIFICATIONS) && ask)) go() else { ask = true; perms.launch(need.toTypedArray()) }
    }
    Screen("Új futás vagy séta", bottom = { Box(Modifier.navigationBarsPadding().padding(16.dp, 8.dp)) { BigButton(if (app.recorder.interrupted) "Folytatás" else "Start", icon = Icons.Rounded.PlayArrow) { tryStart() } } }) {
        item { RouteMap(Modifier.fillMaxWidth().height(260.dp).clip(MaterialTheme.shapes.medium), emptyList(), cursor = gps, follow = true) }
        item {
            val a = gps?.alt
            Row(verticalAlignment = Alignment.CenterVertically) {
                val d = LocalData.current
                Icon(if (a != null && a <= 15) Icons.Rounded.GpsFixed else Icons.Rounded.GpsNotFixed, null, tint = if (a != null && a <= 15) d.good else MaterialTheme.colorScheme.onSurfaceVariant); Spacer(Modifier.width(8.dp))
                Text(if (!loc) "Indításkor kérjük a helyadat-engedélyt." else if (a == null) "GPS keresése…" else "GPS pontossága: ${num(a, 0)} m" + if (a > 15) ", várj még egy kicsit" else "")
            }
        }
        if (app.recorder.interrupted) item { Tile(color = MaterialTheme.colorScheme.tertiaryContainer) { Text("Van egy megszakadt rögzítésed. Folytathatod onnan, ahol abbamaradt."); TextButton({ scope.launch { app.recorder.discard(); snack("Elvetve.") } }) { Text("Elvetés") } } }
        if (plan != null) item {
            Tile(title = "Mai terv: ${typeHu(plan.kind)}") {
                Text(plan.summary()); if (plan.note.isNotEmpty()) Muted(plan.note)
                if (p.paceFast != plan.pace[0] || p.paceSlow != plan.pace[1]) TextButton({ app.settings.update { it.copy(paceFast = plan.pace[0], paceSlow = plan.pace[1]) } }) { Text("Szóljon, ha kilépek a tervezett tempóból") }
            }
        }
        item {
            Tile(title = "Tempófigyelmeztetés") {
                SwitchRow("Hangos jelzés", if (p.paceFast > 0) "${pace(p.paceFast.toDouble())}–${pace(p.paceSlow.toDouble())} /km között" else "Kikapcsolva", p.paceFast > 0) { on -> app.settings.update { if (on) it.copy(paceFast = plan?.pace?.get(0) ?: 360, paceSlow = plan?.pace?.get(1) ?: 420) else it.copy(paceFast = 0, paceSlow = 0) } }
                if (p.paceFast > 0) RangeSlider(p.paceFast.toFloat()..p.paceSlow.toFloat(), { r -> app.settings.update { it.copy(paceFast = (r.start / 5).toInt() * 5, paceSlow = maxOf((r.endInclusive / 5).toInt() * 5, (r.start / 5).toInt() * 5 + 5)) } }, valueRange = 180f..600f)
                SwitchRow("Hangbemondás", "Minden kilométernél", p.voice) { v -> app.settings.update { it.copy(voice = v) } }
                SwitchRow("Automatikus szünet", null, p.autoPause) { v -> app.settings.update { it.copy(autoPause = v) } }
            }
        }
        if (!battery) item {
            Tile(title = "Háttérben futás", color = MaterialTheme.colorScheme.tertiaryContainer) {
                Text("A Samsung lezárt képernyőnél leállíthatja a rögzítést. Engedélyezd, hogy az app korlátozás nélkül fusson.")
                @SuppressLint("BatteryLife") Button({ exempt.launch(Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, "package:${ctx.packageName}".toUri())) }) { Text("Engedélyezés") }
            }
        }
    }
}

/** Erős kontrasztú kijelző: világosban fekete-fehér, sötétben fehér-fekete, hogy napfényben is olvasható legyen. */
@Composable
fun LivePane(live: Live, onDone: (String?) -> Unit) {
    val app = app(); val scope = rememberCoroutineScope()
    val dark = MaterialTheme.colorScheme.surface.luminance() < 0.5f
    val bg = if (dark) Color.Black else Color.White; val ink = if (dark) Color.White else Color.Black
    val t = live.track
    val paused = live.state == RecState.PAUSED
    var save by remember { mutableStateOf(false) }
    androidx.activity.compose.BackHandler { onDone(null) }
    val c = LocalData.current.blue
    val line = remember(live.points) { val step = maxOf(1, live.points.size / 1500); stretches(live.points.filterIndexed { i, p -> i % step == 0 || i == live.points.lastIndex || live.points[i + 1].seg != p.seg }) { c } }
    @Composable fun big(v: String, l: String, m: Modifier = Modifier, size: Int = 40) = Column(m, horizontalAlignment = Alignment.CenterHorizontally) { Text(v, color = ink, fontSize = size.sp, fontWeight = FontWeight.Bold, lineHeight = (size + 4).sp, maxLines = 1); Text(l, color = ink.copy(alpha = 0.75f), fontSize = 15.sp) }
    val size = windowSize(); val low = size.short; val gap = if (low) 6.dp else 14.dp
    val note = if (paused) "Szünet" else if (t.autoPaused) "Automatikus szünet, indulj el a folytatáshoz" else if ((live.accuracy ?: 99.0) > Tracker.MAX_ACCURACY) "Gyenge GPS-jel" else null
    val map: @Composable (Modifier) -> Unit = { m ->
        Column(m) {
            RouteMap(Modifier.fillMaxWidth().weight(1f).testTag("térkép"), line, cursor = live.points.lastOrNull(), follow = true)
            if (note != null) Text(note, Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.tertiaryContainer).padding(16.dp, 10.dp), color = MaterialTheme.colorScheme.onTertiaryContainer, style = MaterialTheme.typography.titleMedium)
        }
    }
    val numbers: @Composable ColumnScope.() -> Unit = {
        big(String.format(java.util.Locale.ROOT, "%.2f", t.distanceM / 1000).replace('.', ','), "km", Modifier.fillMaxWidth(), if (low) 52 else 76)
        Row { big(clock(t.activeS), "idő", Modifier.weight(1f), if (low) 32 else 40); big(t.currentPace?.let { pace(it) } ?: "–", "tempó most", Modifier.weight(1f), if (low) 32 else 40) }
        Row { big(t.avgPace?.let { pace(it) } ?: "–", "átlagtempó", Modifier.weight(1f), if (low) 24 else 30); big(t.kmPace?.let { pace(it) } ?: "–", "${t.km + 1}. km tempója", Modifier.weight(1f), if (low) 24 else 30) }
    }
    val buttons: @Composable () -> Unit = {
        Row(Modifier.fillMaxWidth().padding(top = 6.dp), horizontalArrangement = Arrangement.SpaceEvenly, verticalAlignment = Alignment.CenterVertically) {
            HoldButton { scope.launch { app.recorder.pause(); save = true } }
            FilledIconButton({ scope.launch { if (paused) app.recorder.resume() else app.recorder.pause() } }, Modifier.size(92.dp)) { Icon(if (paused) Icons.Rounded.PlayArrow else Icons.Rounded.Pause, if (paused) "Folytatás" else "Szünet", Modifier.size(48.dp)) }
        }
        Text("A leállításhoz tartsd nyomva a piros gombot.", Modifier.fillMaxWidth(), color = ink.copy(alpha = 0.75f), fontSize = 14.sp, textAlign = androidx.compose.ui.text.style.TextAlign.Center)
    }
    // széles vagy alacsony ablakban a térkép és a számok egymás mellett; a gombok mindig látszanak
    if (size.twoPane) Row(Modifier.fillMaxSize().background(bg)) {
        map(Modifier.weight(1f).fillMaxHeight())
        Column(Modifier.weight(1f).fillMaxHeight().safeDrawingPadding().padding(16.dp, 8.dp), verticalArrangement = Arrangement.spacedBy(gap)) {
            Column(Modifier.weight(1f).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(gap, Alignment.CenterVertically), content = numbers)
            buttons()
        }
    } else Column(Modifier.fillMaxSize().background(bg)) {
        map(Modifier.fillMaxWidth().weight(1f))
        Column(Modifier.padding(16.dp, 12.dp).navigationBarsPadding(), verticalArrangement = Arrangement.spacedBy(gap)) { numbers(); buttons() }
    }
    if (save) SaveSheet(live, { save = false }) { type, note, feel -> scope.launch { val id = app.recorder.finish(type, note); if (id != null && feel != null) app.repo.editRunInfo(id) { it.copy(feel = feel) }; onDone(id); if (id != null) app.scope.launch { WeatherApi.attach(app.repo, id) }; if (id != null) hu.runnerapp.health.HrWorker.schedule(app) } }
}

@Composable
private fun SaveSheet(live: Live, onDismiss: () -> Unit, onSave: (String, String, Int?) -> Unit) {
    val app = app(); val scope = rememberCoroutineScope()
    val day by remember { app.repo.dao.planDays(today(), today()) }.collectAsStateWithLifecycle(emptyList())
    var type by remember { mutableStateOf<String?>(null) }
    // a gyaloglás határánál lassabb átlagnál a séta a valószínűbb
    val t = type ?: Conf.items("run_types").firstOrNull { it.b("walk") }?.s("code")?.takeIf { (live.track.avgPace ?: 0.0) > 3600 / Conf.v("walk_kmh") } ?: day.firstOrNull()?.let { parse<RunPlan>(it.run_plan)?.kind }?.takeIf { it in runTypes() } ?: "EASY"
    var feel by remember { mutableStateOf<Int?>(null) }; var note by remember { mutableStateOf("") }; var drop by remember { mutableStateOf(false) }; var busy by remember { mutableStateOf(false) }
    Sheet(onDismiss) {
        Text("Mentés", style = MaterialTheme.typography.titleLarge)
        Text("${num(live.track.distanceM / 1000, 2)} km · ${clock(live.track.activeS)}", style = MaterialTheme.typography.headlineSmall)
        ChipFlow(runTypes().map { it to typeHu(it) }, { t == it }) { type = it }
        Text("Milyen volt a ruhád?", style = MaterialTheme.typography.titleSmall)
        ChipFlow(FEEL, { feel == it }) { feel = if (feel == it) null else it }
        TextIn(note, "Megjegyzés (nem kötelező)") { note = it }
        BigButton("Mentés", icon = Icons.Rounded.Check, enabled = !busy) { busy = true; onSave(t, note, feel) }
        Row { TextButton({ scope.launch { app.recorder.resume() }; onDismiss() }) { Text("Folytatom") }; Spacer(Modifier.weight(1f)); TextButton({ drop = true }) { Text("Elvetés", color = MaterialTheme.colorScheme.error) } }
    }
    if (drop) Confirm("Elveted a rögzítést?", "A rögzített útvonal végleg elvész.", "Elvetés", { drop = false }) { scope.launch { app.recorder.discard() } }
}

/** Csak 1 mp nyomva tartás után állít le. */
@Composable
private fun HoldButton(onHold: () -> Unit) {
    val scope = rememberCoroutineScope(); val p = remember { Animatable(0f) }
    val red = LocalData.current.alert
    Box(Modifier.size(92.dp).semantics { onLongClick("Leállítás") { onHold(); true } }.pointerInput(Unit) {
        detectTapGestures(onPress = {
            val job = scope.launch { p.animateTo(1f, tween(1000, easing = LinearEasing)); onHold() }
            tryAwaitRelease(); job.cancel(); scope.launch { p.snapTo(0f) }
        })
    }, Alignment.Center) {
        Box(Modifier.size(76.dp).clip(CircleShape).background(red), Alignment.Center) { Icon(Icons.Rounded.Stop, "Leállítás, tartsd nyomva", Modifier.size(40.dp), Color.White) }
        CircularProgressIndicator({ p.value }, Modifier.fillMaxSize(), red, 6.dp, Color.Transparent)
    }
}
