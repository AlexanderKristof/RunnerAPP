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
    val prefs by app.settings.flow.collectAsStateWithLifecycle()
    if (prefs.belt.isNotEmpty()) BeltPane(prefs) { id -> nav.popBackStack(); if (id != null) nav.navigate("run/$id") }
    else if (live.state == RecState.IDLE) StartPane() else LivePane(live) { id -> nav.popBackStack(); if (id != null) nav.navigate("run/$id") }
}

@Composable
private fun StartPane() {
    val app = app(); val ctx = LocalContext.current; val scope = rememberCoroutineScope(); val snack = LocalSnack.current
    val p by app.settings.flow.collectAsStateWithLifecycle()
    val day by remember { app.repo.dao.planDays(today(), today()) }.collectAsStateWithLifecycle(emptyList())
    val plan = day.firstOrNull()?.takeIf { it.type == "RUN" && it.status != "done" }?.let { parse<RunPlan>(it.run_plan) }
    var loc by remember { mutableStateOf(ctx.has(Manifest.permission.ACCESS_FINE_LOCATION)) }
    var battery by remember { mutableStateOf(ctx.getSystemService(PowerManager::class.java).isIgnoringBatteryOptimizations(ctx.packageName)) }
    var ask by remember { mutableStateOf(false) }; val nav = LocalNav.current
    var kind by androidx.compose.runtime.saveable.rememberSaveable { mutableStateOf("") }; val sport = if (kind.isEmpty()) "run" else Conf.sport(kind); val out = sport != "treadmill" && sport != "swim"
    val gps = gpsAccuracy(loc && out)
    val exempt = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { battery = ctx.getSystemService(PowerManager::class.java).isIgnoringBatteryOptimizations(ctx.packageName) }
    fun go() { if (app.recorder.interrupted) RunService.resume(ctx) else RunService.start(ctx, kind) }
    val perms = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { r ->
        loc = r[Manifest.permission.ACCESS_FINE_LOCATION] == true || ctx.has(Manifest.permission.ACCESS_FINE_LOCATION)
        if (loc) go() else snack("Pontos helyadat nélkül nem tudjuk rögzíteni a futást.")
    }
    fun tryStart() {
        val need = listOfNotNull(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION, if (Build.VERSION.SDK_INT >= 33) Manifest.permission.POST_NOTIFICATIONS else null, if (Build.VERSION.SDK_INT >= 29) Manifest.permission.ACTIVITY_RECOGNITION else null).filter { !ctx.has(it) }
        if (need.isEmpty() || (loc && ask && need.none { "LOCATION" in it })) go() else { ask = true; perms.launch(need.toTypedArray()) }
    }
    Screen("Új mozgás", bottom = { Box(Modifier.navigationBarsPadding().padding(16.dp, 8.dp)) { BigButton(if (sport == "swim") "Úszás felvitele" else if (app.recorder.interrupted && out) "Folytatás" else "Start", icon = if (sport == "swim") Icons.Rounded.Edit else Icons.Rounded.PlayArrow, enabled = sport != "treadmill" || (p.beltKmh.dbl() ?: 0.0) in 1.0..30.0) {
        if (sport == "swim") { nav.popBackStack(); nav.navigate("manual_run?type=$kind") }
        else if (sport == "treadmill") app.settings.update { it.copy(belt = Belt.format(listOf(BeltStep(System.currentTimeMillis(), it.beltKmh.dbl()!!)))) }
        else tryStart()
    } } }) {
        item { ChipFlow(listOf("" to "Futás kint", "TREADMILL" to "Futópad", "WALK" to "Séta", "BIKE" to "Kerékpár", "SWIM" to "Úszás"), { kind == it }) { kind = it } }
        if (sport == "treadmill") { item {
            Tile(title = "Futópad") {
                Text("Mekkora km/órára állítod a futópadot?")
                NumField(p.beltKmh, "Sebesség", Modifier.fillMaxWidth(), "km/h", true) { v -> app.settings.update { it.copy(beltKmh = v) } }
                Muted("Beltérben nincs GPS, ezért a sebességből és az időből számolom ki, nagyjából mennyit futottál. Futás közben átállíthatod. A pulzust az óra adja hozzá, ha ott is elindítod.")
                TextButton({ nav.popBackStack(); nav.navigate("manual_run?type=TREADMILL") }) { Text("Már lefutottam, utólag viszem fel") }
            }
        }; return@Screen }
        if (sport == "swim") { item { Tile(title = "Úszás") { Text("A medencében a telefon nem tud mérni. Az órán elindított úszás magától átjön, vagy a gombbal felviheted az időt és a távot."); } }; return@Screen }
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
        if (plan != null && sport == "run") item {
            Tile(title = "Mai terv: ${typeHu(plan.kind)}") {
                Text(plan.summary()); if (plan.note.isNotEmpty()) Muted(plan.note)
                if (p.paceFast != plan.pace[0] || p.paceSlow != plan.pace[1]) TextButton({ app.settings.update { it.copy(paceFast = plan.pace[0], paceSlow = plan.pace[1]) } }) { Text("Szóljon, ha kilépek a tervezett tempóból") }
            }
        }
        item {
            Tile(title = if (sport == "run") "Tempófigyelmeztetés" else "Rögzítés") {
                if (sport == "run") SwitchRow("Hangos jelzés", if (p.paceFast > 0) "${pace(p.paceFast.toDouble())}–${pace(p.paceSlow.toDouble())} /km között" else "Kikapcsolva", p.paceFast > 0) { on -> app.settings.update { if (on) it.copy(paceFast = plan?.pace?.get(0) ?: 360, paceSlow = plan?.pace?.get(1) ?: 420) else it.copy(paceFast = 0, paceSlow = 0) } }
                if (sport == "run" && p.paceFast > 0) RangeSlider(p.paceFast.toFloat()..p.paceSlow.toFloat(), { r -> app.settings.update { it.copy(paceFast = (r.start / 5).toInt() * 5, paceSlow = maxOf((r.endInclusive / 5).toInt() * 5, (r.start / 5).toInt() * 5 + 5)) } }, valueRange = 180f..600f)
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
/** Hall-e most a „figyelsz” szóra; ha nem, egy koppintás bekapcsolja, vagy a beállításához visz. */
@Composable
private fun ListenChip(ink: Color) {
    val app = app(); val ctx = LocalContext.current; val nav = LocalNav.current; val p by app.settings.flow.collectAsStateWithLifecycle(); val st by Wake.state.collectAsStateWithLifecycle(); val on = p.wake && st != Wake.State.OFF
    val text = when { !p.wake -> "A „figyelsz” ki van kapcsolva"; st == Wake.State.LISTEN -> "Figyelek, mondd: „figyelsz”"; st == Wake.State.TALK -> "Hallgatlak…"; st == Wake.State.WAIT -> "A figyelés most szünetel"; else -> "Koppints, és figyelek" }
    val color = if (on && st != Wake.State.WAIT) LocalData.current.aqua else ink.copy(alpha = 0.75f)
    TextButton({ if (!on) { if (Ear.allowed(ctx) && Wake.pack.check(ctx)) { app.settings.update { it.copy(wake = true) }; Wake.start(app) } else nav.navigate("settings") } }, Modifier.fillMaxWidth(), contentPadding = PaddingValues(4.dp)) {
        Icon(if (on) Icons.Rounded.Mic else Icons.Rounded.MicOff, null, Modifier.size(20.dp), tint = color); Spacer(Modifier.width(8.dp)); Text(text, color = color, maxLines = 1)
    }
}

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
        ListenChip(ink)
        big(String.format(java.util.Locale.ROOT, "%.2f", t.distanceM / 1000).replace('.', ','), "km", Modifier.fillMaxWidth(), if (low) 52 else 76)
        val bike = Conf.sport(live.type.ifEmpty { "EASY" }) == "bike"; val f = { x: Double? -> x?.let { if (bike) num(3600 / it) else pace(it) } ?: "–" }
        Row { big(clock(t.activeS), "idő", Modifier.weight(1f), if (low) 32 else 40); big(f(t.currentPace), if (bike) "km/h most" else "tempó most", Modifier.weight(1f), if (low) 32 else 40) }
        Row { big(f(t.avgPace), if (bike) "átlag km/h" else "átlagtempó", Modifier.weight(1f), if (low) 24 else 30); big(f(t.kmPace), if (bike) "${t.km + 1}. km, km/h" else "${t.km + 1}. km tempója", Modifier.weight(1f), if (low) 24 else 30) }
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
    if (save) SaveSheet(live, { save = false }) { type, note, feel -> scope.launch { val id = app.recorder.finish(type, note); if (id != null && feel != null) app.repo.editRunInfo(id) { it.copy(feel = feel) }; onDone(id); if (id != null && Conf.sport(type) != "treadmill") app.scope.launch { WeatherApi.attach(app.repo, id) }; if (id != null) hu.runnerapp.health.HrWorker.schedule(app) } }
}

@Composable
private fun SaveSheet(live: Live, onDismiss: () -> Unit, onSave: (String, String, Int?) -> Unit) {
    val app = app(); val scope = rememberCoroutineScope()
    val day by remember { app.repo.dao.planDays(today(), today()) }.collectAsStateWithLifecycle(emptyList())
    var type by remember { mutableStateOf<String?>(null) }
    // a gyaloglás határánál lassabb átlagnál a séta a valószínűbb
    val t = type ?: live.type.ifEmpty { null } ?: Conf.items("run_types").firstOrNull { it.b("walk") }?.s("code")?.takeIf { (live.track.avgPace ?: 0.0) > 3600 / Conf.v("walk_kmh") } ?: day.firstOrNull()?.let { parse<RunPlan>(it.run_plan)?.kind }?.takeIf { it in runTypes() } ?: "EASY"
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

/** Futópad: óra és a szalag sebességéből számolt táv; a sebesség menet közben állítható. Az app bezárása után is folytatódik. */
@Composable
private fun BeltPane(p: Prefs, onDone: (String?) -> Unit) {
    val app = app(); val scope = rememberCoroutineScope(); val snack = LocalSnack.current
    var now by remember { mutableLongStateOf(System.currentTimeMillis()) }; var drop by remember { mutableStateOf(false) }; var busy by remember { mutableStateOf(false) }
    LaunchedEffect(p.belt) { while (true) { now = System.currentTimeMillis(); kotlinx.coroutines.delay(500) } }
    val steps = remember(p.belt) { Belt.parse(p.belt) }; val (t, d) = Belt.sum(steps, now); val paused = steps.lastOrNull()?.kmh == 0.0
    val kmh = steps.lastOrNull { it.kmh > 0 }?.kmh ?: 10.0
    fun set(v: Double) = app.settings.update { it.copy(belt = Belt.format(Belt.parse(it.belt) + BeltStep(System.currentTimeMillis(), v)), beltKmh = if (v > 0) num(v) else it.beltKmh) }
    androidx.activity.compose.BackHandler { onDone(null) }
    Screen("Futópad", bottom = {
        Column(Modifier.navigationBarsPadding().padding(16.dp, 8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            BigButton(if (paused) "Folytatás" else "Szünet", icon = if (paused) Icons.Rounded.PlayArrow else Icons.Rounded.Pause, tonal = true) { set(if (paused) kmh else 0.0) }
            BigButton("Befejezés és mentés", icon = Icons.Rounded.Check, enabled = !busy && t >= 10) {
                busy = true
                scope.launch {
                    val end = System.currentTimeMillis(); val (s, m) = Belt.sum(steps, end); val iso = { x: Long -> ISO_UTC.format(java.time.Instant.ofEpochMilli(x)) }
                    val id = app.repo.saveRun(Run(start_time = iso(steps.first().atMs), end_time = iso(end), distance_m = rnd(m, 1), duration_s = rnd(s, 1), moving_time_s = rnd(s, 1), kcal = app.repo.beltKcal("TREADMILL", m), run_type = "TREADMILL", source = "MANUAL"), emptyList())
                    app.settings.update { it.copy(belt = "") }
                    hu.runnerapp.health.HrWorker.schedule(app)
                    kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Main) { onDone(id) }
                }
            }
        }
    }) {
        item {
            Tile {
                Text(clock(t), Modifier.fillMaxWidth(), fontSize = 64.sp, lineHeight = 70.sp, fontWeight = FontWeight.Bold, textAlign = androidx.compose.ui.text.style.TextAlign.Center, maxLines = 1)
                StatGrid(listOf("${num(d / 1000, 2)} km" to "számolt táv", (if (t > 0) "${num(d / t * 3.6)} km/h" else "–") to "átlag"), 2)
            }
        }
        item {
            Tile(title = if (paused) "Szünet" else "A szalag sebessége") {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween) {
                    FilledTonalIconButton({ set(maxOf(1.0, kmh - 0.5)) }, Modifier.size(64.dp), enabled = !paused) { Icon(Icons.Rounded.Remove, "Lassabb fél km/h-val") }
                    Text("${num(kmh)} km/h", style = MaterialTheme.typography.headlineMedium)
                    FilledTonalIconButton({ set(minOf(30.0, kmh + 0.5)) }, Modifier.size(64.dp), enabled = !paused) { Icon(Icons.Rounded.Add, "Gyorsabb fél km/h-val") }
                }
                Muted("Amikor a gépen átállítod, itt is állítsd át, így pontosabb lesz a táv.")
            }
        }
        item { TextButton({ drop = true }) { Text("Elvetés", color = MaterialTheme.colorScheme.error) } }
    }
    if (drop) Confirm("Elveted a mérést?", "A futópados idő és táv elvész.", "Elvetés", { drop = false }) { app.settings.update { it.copy(belt = "") }; snack("Elvetve."); onDone(null) }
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
