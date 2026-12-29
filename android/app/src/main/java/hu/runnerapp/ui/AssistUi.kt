package hu.runnerapp.ui

import android.app.Activity
import android.app.StatusBarManager
import android.content.ComponentName
import android.content.Intent
import android.graphics.drawable.Icon as SysIcon
import android.os.Build
import android.provider.Settings
import android.speech.RecognizerIntent
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.Send
import androidx.compose.material.icons.rounded.Alarm as AlarmIcon
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Mic
import androidx.compose.material.icons.rounded.Notifications
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import hu.runnerapp.AssistActivity
import hu.runnerapp.AssistTile
import hu.runnerapp.R
import hu.runnerapp.data.*
import hu.runnerapp.core.*
import kotlin.math.roundToInt
import kotlinx.coroutines.launch

private fun listen() = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
    .putExtra(RecognizerIntent.EXTRA_LANGUAGE, "hu-HU").putExtra(RecognizerIntent.EXTRA_LANGUAGE_PREFERENCE, "hu-HU").putExtra(RecognizerIntent.EXTRA_PROMPT, "Hallgatlak…")

/** Mikrofon a Ma oldal fejlécében. */
@Composable
fun AssistButton() { val ctx = LocalContext.current; val st by Wake.state.collectAsStateWithLifecycle(); IconButton({ ctx.startActivity(Intent(ctx, AssistActivity::class.java)) }) { Icon(Icons.Rounded.Mic, "Szólj az asszisztensnek" + if (st == Wake.State.LISTEN) ", figyel" else "", tint = if (st == Wake.State.LISTEN) LocalData.current.aqua else LocalContentColor.current) } }

/** Egyszeri emlékeztető: kipipálható, törölhető. */
@Composable
fun OnceRow(a: Alarm) {
    val app = app(); var drop by remember { mutableStateOf(false) }
    val day = when (a.date) { today() -> "ma"; addDays(today(), 1) -> "holnap"; else -> huDate(a.date, true) }
    ListRow(a.text, "$day · ${clockText(a.at)}${if (a.ring) " · csengő" else ""}${if (a.done) " · kész" else ""}", leading = { Checkbox(a.done, { v -> Alarms.save(app.settings, a.copy(done = v)); app.remind() }) },
        trailing = { IconButton({ drop = true }) { Icon(Icons.Rounded.Close, "Törlés: ${a.text}") } })
    if (drop) Confirm("Törlöd?", a.text, "Törlés", { drop = false }) { Alarms.remove(app.settings, a.id); app.remind() }
}

/** calls: hányszor hívták elő; minden híváskor hallgatni kezd. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AssistScreen(calls: Int, close: () -> Unit, go: (String) -> Unit) {
    val app = app(); val ctx = LocalContext.current; val scope = rememberCoroutineScope(); val speech = rememberSpeech()
    val p by app.settings.flow.collectAsStateWithLifecycle(); val brain = remember { Assist(app) }
    var typed by remember { mutableStateOf("") }; var hint by remember { mutableStateOf("") }; var pick by remember { mutableStateOf(false) }; var loud by remember { mutableStateOf<String?>(null) }
    val nextListen = remember { mutableStateOf<() -> Unit>({}) }

    /** A választ kimondja, ha szabad; fülhallgatóval a válasz után magától tovább hallgat, amíg döntésre vár. */
    fun answer() {
        val to = brain.route; val more = brain.waits && Talk.head(ctx)
        if (Talk.may(ctx, app.settings.value)) speech.say(brain.reply, p.talkVol / 100f, onEnd = { scope.launch { if (to != null) go(to) else if (more) nextListen.value() } }) else to?.let(go)
        brain.open?.let { i -> brain.open = null; runCatching { ctx.startActivity(i) } }
    }
    fun hear(t: String) { hint = ""; scope.launch { brain.hear(t); answer() } }
    val mic = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { r ->
        r.data?.takeIf { r.resultCode == Activity.RESULT_OK }?.getStringArrayListExtra(RecognizerIntent.EXTRA_RESULTS)?.firstOrNull()?.let { hear(it) }
    }
    fun start() { speech.stop(); try { mic.launch(listen()) } catch (_: Exception) { hint = "Ezen a telefonon most nincs beszédfelismerő. Írd be, mit szeretnél." } }
    nextListen.value = ::start
    LaunchedEffect(calls) { if (calls > 0) start() }
    val calendar = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { scope.launch { brain.yes(); answer() } }
    val notify = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { }
    fun yes() {
        speech.stop()
        if (brain.sure && brain.ask?.calendar == true && !Calendars.allowed(ctx)) calendar.launch(Calendars.PERMS) else scope.launch { brain.yes(); answer() }
        if (Build.VERSION.SDK_INT >= 33 && !Alarms.canNotify(ctx)) notify.launch(android.Manifest.permission.POST_NOTIFICATIONS)
    }

    val focus = androidx.compose.ui.platform.LocalFocusManager.current; val quiet = remember { MutableInteractionSource() }
    Box(Modifier.fillMaxSize().clickable(quiet, null) { close() }.safeDrawingPadding().padding(12.dp), Alignment.BottomCenter) {
        Surface(Modifier.widthIn(max = 560.dp).fillMaxWidth().clickable(quiet, null) { }, shape = MaterialTheme.shapes.large, color = MaterialTheme.colorScheme.surfaceContainer) {
            Column(Modifier.verticalScroll(rememberScrollState()).padding(20.dp), Arrangement.spacedBy(12.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) { Text("Miben segíthetek?", Modifier.weight(1f), style = MaterialTheme.typography.titleLarge); IconButton(close) { Icon(Icons.Rounded.Close, "Bezárás") } }
                if (brain.heard.isNotEmpty()) Muted("„${brain.heard}”")
                if (hint.isNotEmpty()) Text(hint, color = MaterialTheme.colorScheme.tertiary)
                val a = brain.ask
                val w = brain.work; val m = brain.meal
                if (w != null || m != null) {
                    Tile(title = w?.title ?: "Étkezés", color = MaterialTheme.colorScheme.surfaceContainerHigh) {
                        w?.let { x -> x.lines.forEach { Text(it) }; if (x.unknown.isNotEmpty()) Text("Nem ismertem fel: ${x.unknown.joinToString(", ")}", color = MaterialTheme.colorScheme.tertiary) }
                        m?.let { x -> x.ready.forEach { l -> Text("${l.name}: ${num(l.grams, 0)} g" + if (l.guessAmount || l.guessFood || l.made) " (becslés)" else "") }; if (x.unclear.isNotEmpty()) Text("Nem értettem: ${x.unclear.joinToString(", ") { it.said }}", color = MaterialTheme.colorScheme.tertiary) }
                    }
                    Text("Beírjam?", style = MaterialTheme.typography.titleMedium)
                    BigButton("Igen, mehet") { yes() }
                    Row(Modifier.align(Alignment.CenterHorizontally)) {
                        if (m != null) TextButton({ speech.stop(); go("meal_voice?text=" + java.net.URLEncoder.encode(m.text, "UTF-8").replace("+", "%20")) }) { Text("Javítom") }
                        TextButton({ speech.stop(); brain.no() }) { Text("Nem kell") }
                    }
                } else if (a == null) {
                    if (brain.thinking) LinearProgressIndicator(Modifier.fillMaxWidth())
                    if (brain.reply.isNotEmpty()) Text(brain.reply, style = MaterialTheme.typography.bodyLarge)
                    else Muted("Például: „Holnap délután ötkor emlékeztess, hogy vigyem el az autót”, „Ébressz fél hétkor”, „Mi a mai edzés?”, „Mit javasolsz?”, „Mennyi fehérje van hátra?”, „Két tojást ettem reggelire”, „Megvolt az edzés”, „Fekvőtámasz háromszor tizenkettő”")
                    val list = remember(p.alarms) { brain.waiting() }
                    if (list.isNotEmpty()) { Text("Vár rád", style = MaterialTheme.typography.titleSmall); list.take(4).forEach { OnceRow(it) } }
                } else {
                    AskCard(brain, a) { pick = true }
                    Text(if (brain.sure) "Biztos?" else if (a.at == null && a.kind == "remind") "Hány órakor szóljak?" else if (brain.past(a)) "Ez az időpont már elmúlt." else "Jól értettem?", style = MaterialTheme.typography.titleMedium)
                    BigButton(if (brain.sure) "Igen, biztos" else "Igen, mehet", enabled = brain.ready()) { yes() }
                    TextButton({ speech.stop(); brain.no() }, Modifier.align(Alignment.CenterHorizontally)) { Text(if (brain.sure) "Mégse, javítom" else "Nem kell") }
                }
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    fun send() { val t = typed; typed = ""; focus.clearFocus(); if (t.isNotBlank()) hear(t) }
                    OutlinedTextField(typed, { typed = it }, Modifier.weight(1f), label = { Text(if (a == null) (if (w != null) "Javítás vagy további gyakorlat" else "Írd be, vagy mondd") else "Javítás, például: legyen csengős") }, singleLine = true, keyboardOptions = KeyboardOptions(imeAction = ImeAction.Send), keyboardActions = KeyboardActions { send() })
                    if (typed.isNotBlank()) FilledIconButton({ send() }, Modifier.size(56.dp)) { Icon(Icons.AutoMirrored.Rounded.Send, "Küldés") } else FilledIconButton({ start() }, Modifier.size(56.dp)) { Icon(Icons.Rounded.Mic, "Mondom") }
                }
                // hangszórón csak engedéllyel beszél, és erre is kétszer kérdez rá
                if (p.talkLoud.isEmpty() && a == null && brain.reply.isNotEmpty() && !Talk.head(ctx)) {
                    HorizontalDivider()
                    Text(if (loud == null) "Nincs fülhallgató. Beszélhetek hangszórón is?" else if (loud == "yes") "Biztos? Ezentúl hangosan is válaszolok." else "Biztos? Hangszórón ezentúl csak írok.")
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        if (loud == null) { OutlinedButton({ loud = "yes" }) { Text("Beszélhetsz") }; OutlinedButton({ loud = "no" }) { Text("Csak írj") } }
                        else { OutlinedButton({ app.settings.update { it.copy(talkLoud = loud!!) }; loud = null }) { Text("Biztos") }; TextButton({ loud = null }) { Text("Vissza") } }
                    }
                }
            }
        }
    }
    if (pick) {
        val t = brain.ask?.at ?: 480; val st = rememberTimePickerState(t / 60, t % 60, true)
        AlertDialog({ pick = false }, { TextButton({ brain.setTime(st.hour * 60 + st.minute); pick = false }) { Text("Kész") } }, dismissButton = { TextButton({ pick = false }) { Text("Mégse") } }, text = { TimeInput(st) })
    }
}

/** Amit az app értett: minden sora javítható a jóváhagyás előtt. */
@Composable
private fun AskCard(brain: Assist, a: Ask, time: () -> Unit) = Tile(color = MaterialTheme.colorScheme.surfaceContainerHigh) {
    if (a.kind == "rest") { Text("Pihenőnap a tervben", style = MaterialTheme.typography.titleMedium); Text(huDate(a.rest!!, true)); return@Tile }
    TextIn(a.text.orEmpty(), "Miről szóljak?") { v -> brain.edit { it.copy(text = v.ifEmpty { null }) } }
    val w = brain.whenText(a)
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text(w?.replaceFirstChar { it.uppercase() } ?: a.date?.let { huDate(it, true) } ?: "Időpont", Modifier.weight(1f), style = MaterialTheme.typography.titleMedium)
        TextButton(time) { Text(if (a.at == null) "Időpont" else "Átírom") }
    }
    a.other?.let { o -> OutlinedButton({ brain.setTime(o) }) { Text("Inkább ${Assistant.part(o)} ${brain.clock(o)}") } }
    ChipFlow(listOf(false to "Értesítés", true to "Csengő ébresztő"), { (a.ring == true) == it }) { v -> brain.edit { it.copy(ring = v) } }
    SwitchRow("Google Naptárba is", null, a.calendar == true) { v -> brain.edit { it.copy(calendar = v) } }
    val d = brain.restDay
    if (d != null && brain.planned) SwitchRow("Pihenőnap a tervben", huDate(d, true), a.rest != null) { v -> brain.edit { it.copy(rest = if (v) d else null) } }
}

/** Az asszisztens indítása és hangja. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AssistTileCard() {
    val app = app(); val ctx = LocalContext.current; val p by app.settings.flow.collectAsStateWithLifecycle(); val speech = rememberSpeech()
    FoldTile("assist", "Asszisztens", (if (p.talkHead) "Fülhallgatón beszél" else "Fülhallgatón néma") + if (p.talkLoud == "yes") " · hangszórón is" else " · hangszórón csak ír") {
        Text("Kérj emlékeztetőt, ébresztőt vagy naptárbejegyzést. Mindig visszamondja, amit értett, és csak kétszeri jóváhagyás után menti el.")
        BigButton("Szólok neki", icon = Icons.Rounded.Mic) { ctx.startActivity(Intent(ctx, AssistActivity::class.java)) }
        Text("Indítás az app megnyitása nélkül", style = MaterialTheme.typography.titleSmall)
        if (Build.VERSION.SDK_INT >= 33) OutlinedButton({ ctx.getSystemService(StatusBarManager::class.java).requestAddTileService(ComponentName(ctx, AssistTile::class.java), "Szólj neki", SysIcon.createWithResource(ctx, R.drawable.ic_mic), ctx.mainExecutor) { } }) { Text("Gomb a gyorsbeállítások közé") }
        OutlinedButton({ runCatching { ctx.startActivity(Intent(Settings.ACTION_MANAGE_DEFAULT_APPS_SETTINGS)) } }) { Text("Beállítás digitális asszisztensnek") }
        Muted("Ha a digitális asszisztens a RunnerAPP, a telefon asszisztens-gombja vagy mozdulata ezt nyitja meg. Ilyenkor a Gemini vagy a Bixby nem arról indul.")
        WakePart()
        MorningPart()
        Text("Hang", style = MaterialTheme.typography.titleSmall)
        SwitchRow("Beszéljen fülhallgatón", "Az emlékeztetőket is felolvassa, ha csatlakozik a fülhallgató", p.talkHead) { v -> app.settings.update { it.copy(talkHead = v) } }
        SwitchRow("Beszéljen hangszórón is", "Némított vagy rezgő telefonon ilyenkor is csendben marad", p.talkLoud == "yes") { v -> app.settings.update { it.copy(talkLoud = if (v) "yes" else "no") } }
        Text("A beszéd hangereje: ${p.talkVol}%")
        Slider(p.talkVol.toFloat(), { v -> app.settings.update { it.copy(talkVol = v.toInt()) } }, valueRange = 10f..100f, steps = 8)
        Text("A beszéd sebessége: ${p.talkSpeed}%")
        Slider(p.talkSpeed.toFloat(), { v -> app.settings.update { it.copy(talkSpeed = v.roundToInt()) } }, valueRange = 70f..110f, steps = 7)
        OutlinedButton({ speech.say("Szia, Imre vagyok. Ilyen hangosan és ilyen tempóban fogok szólni.", p.talkVol / 100f) }) { Text("Meghallgatom") }
        VoiceState()
        Text("Beszédfelismerés", style = MaterialTheme.typography.titleSmall)
        LocalEar()
        Muted("A média hangerejéhez igazodik. A beszédedet a telefon beszédfelismerője alakítja szöveggé, ez a Google-é is lehet; a RunnerAPP hangot nem tárol.")
    }
}

/** „Figyelsz”: indítás szóval, az app megnyitása nélkül. */
@Composable
private fun WakePart() {
    val app = app(); val ctx = LocalContext.current; val scope = rememberCoroutineScope(); val p by app.settings.flow.collectAsStateWithLifecycle(); val st by Wake.state.collectAsStateWithLifecycle(); var msg by remember { mutableStateOf<String?>(null) }; var busy by remember { mutableStateOf(false) }
    fun put(on: Boolean) { app.settings.update { it.copy(wake = on) }; if (on) Wake.start(app) else Wake.stop(ctx) }
    val ask = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { if (Ear.allowed(ctx)) put(true) else msg = "A mikrofon engedélye nélkül nem tudok figyelni." }
    Text("Indítás szóval", style = MaterialTheme.typography.titleSmall)
    SwitchRow("Mondd, hogy „figyelsz”", "Bezárt appnál is meghallja, és válaszol", p.wake) { v -> msg = null; if (!v) put(false) else if (Ear.allowed(ctx)) put(true) else ask.launch(listOfNotNull(android.Manifest.permission.RECORD_AUDIO, if (Build.VERSION.SDK_INT >= 33) android.Manifest.permission.POST_NOTIFICATIONS else null).toTypedArray()) }
    if (p.wake) {
        PackState(Wake.pack, st.hu, "A szó felismeréséhez egy kis modell kell. Utána a figyelés internet nélkül, a telefonon fut.") { app.mainExecutor.execute { if (app.visible > 0) Wake.start(app) } }
        SwitchRow("Zárolt telefonon is", "Ilyenkor bárki megszólíthatja, aki hallótávolságban van. Futás rögzítése közben enélkül is figyel", p.wakeLocked) { v -> app.settings.update { it.copy(wakeLocked = v) } }
        SwitchRow("Hangosan válaszoljon", "Hangszórón és némított telefonon is, az ébresztő hangerején. Nélküle rezeg, és értesítésben ír", p.wakeLoud) { v -> app.settings.update { it.copy(wakeLoud = v) } }
        val ok by Wake.pack.ready.collectAsStateWithLifecycle()
        if (ok) OutlinedButton({ busy = true; msg = "Most mondd: figyelsz"; scope.launch { msg = Wake.teach(app) ?: "Megjegyeztem. Ha néha nem hallja meg, mondd el még kétszer."; busy = false } }, enabled = !busy) { Text("Megtanítom a hangomra") }
        Muted("Amíg figyel, a telefon zöld mikrofonjelet mutat, és gyorsabban merül. A hangot nem tárolja és nem küldi el. A szó utáni mondatot már a telefon beszédfelismerője írja le, az a Google-é is lehet.")
    }
    msg?.let { Text(it, color = MaterialTheme.colorScheme.tertiary) }
}

/** Imre hangja: letöltve van-e. */
@Composable
private fun VoiceState() {
    val ctx = LocalContext.current; val app = app(); val ready by Voice.ready.collectAsStateWithLifecycle(); val at by Voice.pack.progress.collectAsStateWithLifecycle(); var bad by remember { mutableStateOf<String?>(null) }
    if (ready) Muted("Imre hangja letöltve, internet nélkül is beszél.")
    else if (at != null) { Text("Imre hangjának letöltése: $at%"); LinearProgressIndicator({ at!! / 100f }, Modifier.fillMaxWidth()) }
    else {
        Muted("Most a telefon saját hangja szól. Imre hangja Wi-Fin magától letöltődik (${Voice.pack.mb} MB), utána internet nélkül is beszél.")
        OutlinedButton({ bad = null; app.scope.launch { bad = Voice.download(ctx.applicationContext) } }) { Text("Letöltöm most") }
        bad?.let { Text(it, color = MaterialTheme.colorScheme.error) }
    }
}

/** Csak otthon szólaljon meg a köszöntés: az otthon a mostani hely. */
@Composable
private fun HomePart() {
    val app = app(); val ctx = LocalContext.current; val scope = rememberCoroutineScope(); val p by app.settings.flow.collectAsStateWithLifecycle()
    var msg by remember { mutableStateOf<String?>(null) }; var busy by remember { mutableStateOf(false) }; var always by remember { mutableStateOf(Place.always(ctx)) }; var pressed by remember { mutableStateOf(false) }
    androidx.lifecycle.compose.LifecycleResumeEffect(Unit) { always = Place.always(ctx); onPauseOrDispose { } }
    val back = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {
        always = Place.always(ctx) // többszöri elutasítás után a rendszer már nem kérdez: a gomb az app beállításait nyitja meg
        if (!always && pressed) ctx.startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, android.net.Uri.parse("package:${ctx.packageName}")))
        pressed = false
    }
    fun save() { busy = true; msg = null; scope.launch {
        if (Place.setHome(ctx, app.settings)) { msg = "Megjegyeztem: itt vagy otthon."; if (!Place.always(ctx) && Build.VERSION.SDK_INT >= 29) back.launch(android.Manifest.permission.ACCESS_BACKGROUND_LOCATION) }
        else msg = "Most nem tudom elég pontosan, hol vagy. Próbáld újra egy perc múlva, bekapcsolt helymeghatározással."
        busy = false
    } }
    val ask = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { if (Place.precise(ctx)) save() else msg = "Pontos helyadat nélkül nem tudom, mikor vagy otthon." }
    fun start() = if (Place.precise(ctx)) save() else ask.launch(arrayOf(android.Manifest.permission.ACCESS_FINE_LOCATION, android.Manifest.permission.ACCESS_COARSE_LOCATION))
    SwitchRow("Csak otthon szólaljon meg", if (p.home.isEmpty()) "Otthon kapcsold be: a mostani helyedet jegyzi meg" else "Máshol csak értesítés jön", p.home.isNotEmpty()) { v -> if (busy) Unit else if (v) start() else { msg = null; app.settings.update { it.copy(home = "") } } }
    if (busy) Muted("Megnézem, hol vagy…")
    msg?.let { Text(it, color = MaterialTheme.colorScheme.tertiary) }
    if (p.home.isNotEmpty()) {
        if (!always) {
            Text("Még egy engedély kell: a helyhez válaszd a „Mindig engedélyezem” lehetőséget. Enélkül reggel nem tudom, otthon vagy-e, és csak értesítést küldök.", color = MaterialTheme.colorScheme.tertiary)
            Button({ pressed = true; back.launch(android.Manifest.permission.ACCESS_BACKGROUND_LOCATION) }) { Text("Engedélyezem") }
        }
        TextButton({ start() }, enabled = !busy) { Text("Itt az új otthonom") }
        Muted("Az otthonod helye csak ezen a telefonon van meg. Reggel egyszer nézi meg, hol vagy.")
    }
}

/** A reggeli köszöntés beállításai. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun MorningPart() {
    val app = app(); val ctx = LocalContext.current; val p by app.settings.flow.collectAsStateWithLifecycle(); var pick by remember { mutableStateOf<String?>(null) }
    fun put(f: (Prefs) -> Prefs) { app.settings.update(f); app.remind() }
    Text("Reggeli köszöntés", style = MaterialTheme.typography.titleSmall)
    SwitchRow("Jó reggelt, és a mai program", "Ébredés után, az app megnyitása nélkül: alvás, időjárás, edzés, emlékeztetők", p.morning) { v -> put { it.copy(morning = v) } }
    if (p.morning) {
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) { OutlinedButton({ pick = "from" }) { Text("Ettől: ${clockText(p.morningFrom)}") }; OutlinedButton({ pick = "to" }) { Text("Eddig: ${clockText(p.morningTo)}") } }
        SwitchRow("Hangszórón is", "Fülhallgató nélkül is megszólal; különben csak értesítés jön", p.morningLoud) { v -> put { it.copy(morningLoud = v) } }
        if (p.morningLoud) SwitchRow("Némított telefonon is", "Az ébresztő hangerején szól, mint egy ébresztőóra", p.morningMuted) { v -> put { it.copy(morningMuted = v) } }
        HomePart()
        OutlinedButton({ TalkService.start(ctx, null) }) { Text("Kipróbálom most") }
        Muted("Az ébredést az óra alvásadatából tudja. Ez néha késve érkezik, ezért az is ébredésnek számít, ha leállítod az ébresztőt, vagy használod a telefont. Ne zavarjanak módban és hívás közben megvárja a végét.")
    }
    pick?.let { w ->
        val t = if (w == "from") p.morningFrom else p.morningTo; val st = rememberTimePickerState(t / 60, t % 60, true); val v = st.hour * 60 + st.minute; val ok = if (w == "from") v < p.morningTo else v > p.morningFrom
        AlertDialog({ pick = null }, { TextButton({ put { if (w == "from") it.copy(morningFrom = v) else it.copy(morningTo = v) }; pick = null }, enabled = ok) { Text("Kész") } }, dismissButton = { TextButton({ pick = null }) { Text("Mégse") } },
            title = { Text(if (w == "from") "Mikortól figyelje?" else "Meddig figyelje?") }, text = { TimeInput(st) })
    }
}
