package hu.runnerapp.ui

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowForward
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import hu.runnerapp.core.*
import hu.runnerapp.data.*
import java.time.LocalDate
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString

val GOALS = Planner.GOAL_HU.map { (k, v) -> k to v.replaceFirstChar { it.uppercase() } }
val MODES = listOf("RUN" to "Csak futás", "STRENGTH" to "Csak edzés", "BOTH" to "Futás + edzés")
private val INJURIES = listOf("térd", "combhajlító", "váll", "hát")
private val EQ_ORDER = listOf("bodyweight", "dumbbell", "pullup_bar", "dip_bar", "band", "bench", "barbell", "kettlebell", "cable", "machine", "rope", "box", "ab_wheel")

const val DISCLAIMER = "A tanácsok általános edzéselméleti útmutatások, nem orvosi tanácsok. Ha fájdalmad, mellkasi panaszod, szédülésed vagy tartós tüneted van, hagyd abba az edzést, és kérdezz orvost."

@Serializable data class Defaults(val sex: String, val age: Int, val heightCm: Double, val weightKg: Double, val maxHr: Int, val mode: String, val primaryGoal: String, val secondaryGoals: List<String>, val availableDays: List<Int>, val minutesPerDay: Int, val weeklySessions: Int)
@Serializable data class Injuries(val points: List<String> = emptyList(), val note: String = "")

fun parseTime(s: String): Int? = s.split(':').map { it.trim().toIntOrNull() ?: return null }.let { if (it.size in 2..3) it.fold(0) { a, b -> a * 60 + b } else null }

/** A varázsló és a Profil képernyő közös űrlap-állapota. */
class ProfileForm(private val p: ProfileRow?, private val g: Goal?, w: Double?, d: Defaults) {
    private val thisYear = LocalDate.now().year
    var sex by mutableStateOf(p?.sex ?: d.sex)
    var age by mutableStateOf((p?.let { thisYear - it.birth_year } ?: d.age).toString())
    var height by mutableStateOf(num(p?.height_cm ?: d.heightCm))
    var weight by mutableStateOf(num(w ?: d.weightKg))
    var fat by mutableStateOf(p?.body_fat_pct?.let { num(it) }.orEmpty())
    var rest by mutableStateOf(p?.resting_hr?.let { num(it, 0) }.orEmpty())
    var max by mutableStateOf((if (p != null) p.max_hr else null)?.toString().orEmpty())
    var history by mutableStateOf(p?.sport_history.orEmpty())
    var years by mutableStateOf(p?.years_training?.takeIf { it > 0 }?.let { num(it) }.orEmpty())
    var weekly by mutableStateOf((p?.weekly_sessions ?: d.weeklySessions).toString())
    private val last = parse<LastRun>(p?.last_run)
    var runKm by mutableStateOf(last?.let { num(it.distanceM / 1000, 2) }.orEmpty())
    var runTime by mutableStateOf(last?.let { clock(it.durationS) }.orEmpty())
    var runHr by mutableStateOf(last?.avgHr?.let { num(it, 0) }.orEmpty())
    private val inj = parse<Injuries>(p?.injuries) ?: Injuries()
    val injuries = mutableStateListOf(*inj.points.toTypedArray())
    var injuryNote by mutableStateOf(inj.note)
    val days = mutableStateListOf(*(p?.let { ints(it.available_days) } ?: d.availableDays).toTypedArray())
    var minutes by mutableStateOf((p?.minutes_per_day?.takeIf { it > 0 } ?: d.minutesPerDay).toString())
    var mode by mutableStateOf(g?.mode ?: d.mode)
    var primary by mutableStateOf(g?.primary_goal ?: d.primaryGoal)
    val secondary = mutableStateListOf(*(g?.let { strings(it.secondary_goals) } ?: d.secondaryGoals).toTypedArray())
    private val ev = parse<TargetEvent>(g?.target_event)
    var evKm by mutableStateOf(ev?.let { num(it.distanceM / 1000, 1) }.orEmpty())
    var evDate by mutableStateOf(ev?.date.orEmpty())
    var evTime by mutableStateOf(ev?.timeS?.let { clock(it.toDouble()) }.orEmpty())
    var manual by mutableStateOf((g?.manual_targets ?: 0) != 0)
    var kTrain by mutableStateOf(g?.kcal_train?.toString().orEmpty())
    var kRest by mutableStateOf(g?.kcal_rest?.toString().orEmpty())
    var prot by mutableStateOf(g?.protein_g?.toString().orEmpty())
    var carb by mutableStateOf(g?.carbs_g?.toString().orEmpty())
    var fatG by mutableStateOf(g?.fat_g?.toString().orEmpty())

    fun personalError(): String? = when {
        (age.toIntOrNull() ?: 0) !in 10..100 -> "Az életkor 10 és 100 év közötti lehet."
        (height.dbl() ?: 0.0) !in 120.0..230.0 -> "A magasság 120 és 230 cm közötti lehet."
        (weight.dbl() ?: 0.0) !in 30.0..300.0 -> "A testsúly 30 és 300 kg közötti lehet."
        rest.isNotBlank() && rest.toInt() !in 30..110 -> "A nyugalmi pulzus 30 és 110 közötti lehet."
        max.isNotBlank() && max.toInt() !in 120..230 -> "A maxpulzus 120 és 230 közötti lehet."
        else -> null
    }

    fun runError(): String? = if (runKm.isBlank() && runTime.isBlank()) null else if ((runKm.dbl() ?: 0.0) <= 0 || (parseTime(runTime) ?: 0) <= 0) "Add meg a távot km-ben és az időt perc:mp alakban, vagy hagyd üresen mindkettőt." else null
    fun daysError(): String? = if (days.isEmpty()) "Válassz legalább egy napot." else if ((minutes.toIntOrNull() ?: 0) !in 10..300) "A napi idő 10 és 300 perc közötti lehet." else null

    fun targets(): Targets = Profile.targets(TargetInput(sex, age.toInt(), weight.dbl()!!, height.dbl()!!, weekly.toIntOrNull() ?: 0, primary))
    fun maxHr() = max.toIntOrNull() ?: Profile.estMaxHr(age.toInt())
    fun bounds() = Profile.hrBounds(maxHr(), rest.dbl())

    fun profile() = (p ?: ProfileRow(id = uid("profile", "me"))).copy(
        sex = sex, birth_year = if (p != null && age == (thisYear - p.birth_year).toString()) p.birth_year else thisYear - age.toInt(), height_cm = height.dbl()!!, body_fat_pct = fat.dbl(), sport_history = history.trim(),
        years_training = years.dbl() ?: 0.0, weekly_sessions = weekly.toIntOrNull() ?: 0, resting_hr = rest.dbl(), max_hr = max.toIntOrNull(), max_hr_measured = if (max.toIntOrNull() == p?.max_hr) p?.max_hr_measured ?: 0 else 0,
        last_run = runKm.dbl()?.let { km -> parseTime(runTime)?.let { CoreJson.encodeToString(LastRun(km * 1000, it.toDouble(), runHr.dbl())) } },
        injuries = CoreJson.encodeToString(Injuries(injuries.toList(), injuryNote.trim())), available_days = CoreJson.encodeToString(days.sorted()), minutes_per_day = minutes.toInt())

    fun goal(): Goal {
        val t = targets()
        val event = evKm.dbl()?.takeIf { evDate.isNotBlank() }?.let { CoreJson.encodeToString(TargetEvent(it * 1000, evDate, parseTime(evTime))) }
        return (g ?: Goal()).copy(mode = mode, primary_goal = primary, secondary_goals = CoreJson.encodeToString(secondary.filter { it != primary }), target_event = event, manual_targets = if (manual) 1 else 0,
            kcal_train = (if (manual) kTrain.toIntOrNull() else null) ?: t.kcalTrain, kcal_rest = (if (manual) kRest.toIntOrNull() else null) ?: t.kcalRest,
            protein_g = (if (manual) prot.toIntOrNull() else null) ?: t.proteinG, carbs_g = (if (manual) carb.toIntOrNull() else null) ?: t.carbsG, fat_g = (if (manual) fatG.toIntOrNull() else null) ?: t.fatG)
    }
}

suspend fun loadForm(app: hu.runnerapp.App): ProfileForm {
    val dao = app.repo.dao
    val d = CoreJson.decodeFromString<Defaults>(app.assets.open("defaults.json").use { it.readBytes().decodeToString() })
    return ProfileForm(dao.profile().first(), dao.goal().first(), dao.daily().first().lastOrNull { (it.weight_kg ?: 0.0) > 0 }?.weight_kg, d)
}

suspend fun ProfileForm.saveTo(repo: Repo) {
    repo.save(profile())
    val today = repo.dao.daily().first().firstOrNull { it.date == today() }
    val latest = repo.dao.daily().first().lastOrNull { (it.weight_kg ?: 0.0) > 0 }?.weight_kg
    if (latest == null || weight != num(latest)) repo.editDaily(today()) { (today ?: it).copy(weight_kg = weight.dbl()) }
    repo.saveGoal(goal())
}

// --- űrlaprészek ---
@Composable
fun PersonalPart(f: ProfileForm) = Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
    ChipRow(listOf("M" to "Férfi", "F" to "Nő"), { f.sex == it }) { f.sex = it }
    Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) { NumField(f.age, "Életkor", Modifier.weight(1f), "év") { f.age = it }; NumField(f.height, "Magasság", Modifier.weight(1f), "cm", true) { f.height = it } }
    Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) { NumField(f.weight, "Testsúly", Modifier.weight(1f), "kg", true) { f.weight = it }; NumField(f.fat, "Testzsír", Modifier.weight(1f), "%", true) { f.fat = it } }
    Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) { NumField(f.rest, "Nyugalmi pulzus", Modifier.weight(1f)) { f.rest = it }; NumField(f.max, "Maxpulzus", Modifier.weight(1f)) { f.max = it } }
    Muted("A testzsír és a pulzusok nem kötelezők. Ha a maxpulzust üresen hagyod, 220 − életkor lesz a becslés, és a futásaidban mért nagyobb érték később felülírja. A nyugalmi pulzussal pontosabbak a zónák.")
}

@Composable
fun FitnessPart(f: ProfileForm) = Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
    TextIn(f.history, "Milyen sportokat űztél?") { f.history = it }
    Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) { NumField(f.years, "Mióta sportolsz", Modifier.weight(1f), "éve", true) { f.years = it }; NumField(f.weekly, "Edzés hetente", Modifier.weight(1f), "db") { f.weekly = it } }
    Text("Legutóbbi futásod", style = MaterialTheme.typography.titleMedium)
    Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        NumField(f.runKm, "Táv", Modifier.weight(1f), "km", true) { f.runKm = it }
        OutlinedTextField(f.runTime, { s -> f.runTime = s.filter { it.isDigit() || it == ':' } }, Modifier.weight(1f), label = { Text("Idő (32:30)") }, singleLine = true, shape = MaterialTheme.shapes.small)
        NumField(f.runHr, "Átlagpulzus", Modifier.weight(1f)) { f.runHr = it }
    }
    Muted("Ebből becsüljük a tempózónáidat. Ha nincs ilyen, hagyd üresen.")
    Text("Sérülés vagy korlátozás", style = MaterialTheme.typography.titleMedium)
    ChipFlow(INJURIES.map { it to it }, { it in f.injuries }) { if (!f.injuries.remove(it)) f.injuries += it }
    TextIn(f.injuryNote, "Megjegyzés (nem kötelező)") { f.injuryNote = it }
}

@Composable
fun DaysPart(f: ProfileForm) = Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
    ChipFlow(DAYS.mapIndexed { i, d -> i + 1 to d }, { it in f.days }) { if (!f.days.remove(it)) f.days += it }
    NumField(f.minutes, "Idő egy napon", Modifier.fillMaxWidth(), "perc") { f.minutes = it }
}

@Composable
fun EquipmentPart() {
    val repo = repo()
    val scope = rememberCoroutineScope()
    val eq by repo.dao.equipment().collectAsStateWithLifecycle(emptyList())
    Column {
        eq.sortedBy { EQ_ORDER.indexOf(it.code) }.forEach { e ->
            var note by remember(e.id) { mutableStateOf(e.note) }
            SwitchRow(e.name, null, e.owned != 0) { on -> scope.launch { repo.save(e.copy(owned = if (on) 1 else 0, note = note)) } }
            if (e.owned != 0 && e.code !in setOf("bodyweight", "pullup_bar", "dip_bar", "bench", "box", "rope", "ab_wheel")) {
                OutlinedTextField(note, { note = it; scope.launch { repo.save(e.copy(note = it)) } }, Modifier.fillMaxWidth().padding(bottom = 6.dp), singleLine = true, shape = MaterialTheme.shapes.small,
                    label = { Text(if (e.code == "dumbbell") "Súlyok, pl. 12 kg" else "Megjegyzés") })
            }
        }
    }
}

@Composable
fun GoalPart(f: ProfileForm) = Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
    Text("Mód", style = MaterialTheme.typography.titleMedium)
    ChipFlow(MODES, { f.mode == it }) { f.mode = it }
    Text("Elsődleges cél", style = MaterialTheme.typography.titleMedium)
    ChipFlow(GOALS, { f.primary == it }) { f.primary = it }
    Text("További célok", style = MaterialTheme.typography.titleMedium)
    ChipFlow(GOALS.filter { it.first != f.primary }, { it in f.secondary }) { if (!f.secondary.remove(it)) f.secondary += it }
    if (f.primary == "race" || "race" in f.secondary) {
        Text("Célverseny", style = MaterialTheme.typography.titleMedium)
        ChipRow(listOf("5" to "5 km", "10" to "10 km", "21,1" to "félmaraton"), { f.evKm == it }) { f.evKm = it }
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
            DateButton(f.evDate, "Dátum", Modifier.weight(1f)) { f.evDate = it }
            OutlinedTextField(f.evTime, { s -> f.evTime = s.filter { it.isDigit() || it == ':' } }, Modifier.weight(1f), label = { Text("Célidő") }, singleLine = true, shape = MaterialTheme.shapes.small)
        }
    }
}

@Composable
fun TargetsPart(f: ProfileForm) = Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
    val t = if (f.personalError() == null) f.targets() else null
    SwitchRow("Saját célértékek", "Kikapcsolva a képletből számoljuk", f.manual) {
        f.manual = it
        if (it && t != null) { f.kTrain = "${t.kcalTrain}"; f.kRest = "${t.kcalRest}"; f.prot = "${t.proteinG}"; f.carb = "${t.carbsG}"; f.fatG = "${t.fatG}" }
    }
    if (f.manual) {
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) { NumField(f.kTrain, "Edzésnap", Modifier.weight(1f), "kcal") { f.kTrain = it }; NumField(f.kRest, "Pihenőnap", Modifier.weight(1f), "kcal") { f.kRest = it } }
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) { NumField(f.prot, "Fehérje", Modifier.weight(1f), "g") { f.prot = it }; NumField(f.carb, "Szénhidrát", Modifier.weight(1f), "g") { f.carb = it }; NumField(f.fatG, "Zsír", Modifier.weight(1f), "g") { f.fatG = it } }
    } else if (t != null) {
        StatGrid(listOf("${t.kcalTrain}" to "kcal edzésnapon", "${t.kcalRest}" to "kcal pihenőnapon", "${t.proteinG} g" to "fehérje", "${t.carbsG} g" to "szénhidrát", "${t.fatG} g" to "zsír", "${t.tdee}" to "kcal napi felhasználás"))
        Muted("Mifflin–St Jeor-alapanyagcsere (${t.bmr} kcal) × aktivitás, a célodhoz igazítva.")
    }
}

@Composable
fun ZonesPart(f: ProfileForm) = Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
    val b = f.bounds()
    val c = LocalData.current.zones
    listOf("Regeneráló", "Könnyű, alapozó", "Közepes", "Küszöb", "Maximális").forEachIndexed { i, n ->
        Row(verticalAlignment = Alignment.CenterVertically) { Dot(c[i]); Spacer(Modifier.width(10.dp)); Text("Z${i + 1}  $n", Modifier.weight(1f)); Text("${b[i]}–${b[i + 1]}") }
    }
    Muted(if (f.rest.isBlank()) "A maxpulzus (${f.maxHr()}) alapján." else "Karvonen-módszerrel, a nyugalmi (${f.rest}) és a maxpulzus (${f.maxHr()}) alapján.")
}

// --- varázsló ---
@Composable
fun Onboarding(onDone: () -> Unit) {
    val app = app()
    val scope = rememberCoroutineScope()
    val form by produceState<ProfileForm?>(null) { app.repo.seed(); value = loadForm(app) }
    var step by remember { mutableIntStateOf(0) }
    var restore by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    var busy by remember { mutableStateOf(false) }
    val f = form ?: return Box(Modifier.fillMaxSize(), Alignment.Center) { CircularProgressIndicator() }
    val titles = listOf("Szia!", "Rólad", "Honnan indulsz?", "Mikor érsz rá?", "Mid van otthon?", "Mi a célod?", "Ebből indulunk")
    fun check(): String? = when (step) { 1 -> f.personalError(); 2 -> f.runError(); 3 -> f.daysError(); else -> null }
    androidx.activity.compose.BackHandler(step > 0) { step--; error = null }
    Scaffold(bottomBar = {
        Row(Modifier.fillMaxWidth().navigationBarsPadding().imePadding().padding(16.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            if (step > 0) TextButton({ step--; error = null }, Modifier.height(56.dp)) { Text("Vissza") }
            BigButton(if (step == 0) "Elfogadom, kezdjük" else if (step == titles.lastIndex) "Terv készítése" else "Tovább", Modifier.weight(1f), if (step == titles.lastIndex) Icons.Rounded.Check else Icons.AutoMirrored.Rounded.ArrowForward, !busy) {
                error = check()
                if (error == null) if (step < titles.lastIndex) step++ else { busy = true; scope.launch { f.saveTo(app.repo); app.settings.update { it.copy(onboarded = true) }; onDone() } }
            }
        }
    }) { pad ->
        Column(Modifier.fillMaxSize().padding(pad)) {
            LinearProgressIndicator({ (step + 1f) / titles.size }, Modifier.fillMaxWidth().padding(20.dp, 16.dp))
            AnimatedContent(step, transitionSpec = { val d = if (targetState > initialState) 1 else -1; slideInHorizontally { it * d } togetherWith slideOutHorizontally { -it * d } }, label = "lépés") { s ->
                Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(20.dp, 8.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
                    Text(titles[s], style = MaterialTheme.typography.headlineMedium)
                    when (s) {
                        0 -> {
                            Text("Megtervezzük az edzéseidet és a futásaidat, követjük az étrended, és minden futás után megmondjuk, mi ment jól és min érdemes változtatni.", style = MaterialTheme.typography.bodyLarge)
                            Tile(color = MaterialTheme.colorScheme.tertiaryContainer) { Text(DISCLAIMER) }
                            Muted("Minden adatod ezen a telefonon marad, és csak a saját PC-ddel szinkronizál, ha beállítod.")
                            TextButton({ restore = true }) { Text("Már használtam: visszaállítás a PC-ről") }
                        }
                        1 -> PersonalPart(f)
                        2 -> FitnessPart(f)
                        3 -> DaysPart(f)
                        4 -> { Muted("A gyakorlatokat és a cseréket ehhez igazítjuk."); EquipmentPart() }
                        5 -> GoalPart(f)
                        6 -> { Tile(title = "Napi célok") { TargetsPart(f) }; Tile(title = "Pulzuszónák") { ZonesPart(f) }; Muted("Mindezt a Profil képernyőn bármikor módosíthatod.") }
                    }
                    error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
                }
            }
        }
    }
    if (restore) Sheet({ restore = false }) {
        Text("Visszaállítás a PC-ről", style = MaterialTheme.typography.titleLarge)
        ServerPart { scope.launch { if (app.repo.dao.profile().first() != null) { app.settings.update { p -> p.copy(onboarded = true) }; onDone() } } }
    }
}

// --- Profil és Célok képernyő ---
@Composable
fun ProfileScreen() {
    val app = app(); val nav = LocalNav.current; val snack = LocalSnack.current; val scope = rememberCoroutineScope()
    val form by produceState<ProfileForm?>(null) { value = loadForm(app) }
    Screen("Profil", bottom = {
        form?.let { f -> Box(Modifier.navigationBarsPadding().padding(16.dp, 8.dp)) { BigButton("Mentés", icon = Icons.Rounded.Check) {
            val e = f.personalError() ?: f.runError() ?: f.daysError()
            if (e != null) snack(e) else scope.launch { f.saveTo(app.repo); snack("Mentve, a heti terv frissült."); nav.popBackStack() }
        } } }
    }) {
        val f = form ?: return@Screen
        item { Tile(title = "Személyes adatok") { PersonalPart(f) } }
        item { Tile(title = "Pulzuszónák") { if (f.personalError() == null) ZonesPart(f) } }
        item { Tile(title = "Edzésmúlt") { FitnessPart(f) } }
        item { Tile(title = "Elérhető napok") { DaysPart(f) } }
        item { Tile(title = "Eszközeim") { EquipmentPart() } }
    }
}

@Composable
fun GoalsScreen() {
    val app = app(); val nav = LocalNav.current; val snack = LocalSnack.current; val scope = rememberCoroutineScope()
    val form by produceState<ProfileForm?>(null) { value = loadForm(app) }
    Screen("Célok", bottom = {
        form?.let { f -> Box(Modifier.navigationBarsPadding().padding(16.dp, 8.dp)) { BigButton("Mentés és új heti terv", icon = Icons.Rounded.Check) { scope.launch { app.repo.saveGoal(f.goal()); snack("Mentve, a heti terv újra elkészült."); nav.popBackStack() } } } }
    }) {
        val f = form ?: return@Screen
        item { Tile { GoalPart(f) } }
        item { Tile(title = "Napi célok") { TargetsPart(f) } }
    }
}
