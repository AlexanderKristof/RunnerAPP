package hu.runnerapp.ui

import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.border
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.VectorConverter
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.onPlaced
import androidx.compose.animation.animateContentSize
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.staggeredgrid.LazyStaggeredGridState
import androidx.compose.foundation.lazy.staggeredgrid.rememberLazyStaggeredGridState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.ExpandLess
import androidx.compose.material.icons.rounded.ExpandMore
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation.NavController
import hu.runnerapp.App
import hu.runnerapp.core.num
import hu.runnerapp.data.Repo
import java.time.LocalDate

val LocalNav = staticCompositionLocalOf<NavController> { error("nincs navigáció") }
val LocalSnack = staticCompositionLocalOf<(String) -> Unit> { {} }

@Composable fun app(): App = LocalContext.current.applicationContext as App
@Composable fun repo(): Repo = app().repo

private val MONTHS = listOf("jan.", "febr.", "márc.", "ápr.", "máj.", "jún.", "júl.", "aug.", "szept.", "okt.", "nov.", "dec.")
val DAYS = listOf("hétfő", "kedd", "szerda", "csütörtök", "péntek", "szombat", "vasárnap")
val DAYS_SHORT = listOf("H", "K", "Sze", "Cs", "P", "Szo", "V")

fun huDate(iso: String, weekday: Boolean = false): String {
    val d = LocalDate.parse(iso.take(10))
    val y = if (d.year == LocalDate.now().year) "" else "${d.year}. "
    return "$y${MONTHS[d.monthValue - 1]} ${d.dayOfMonth}." + if (weekday) ", ${DAYS[d.dayOfWeek.value - 1]}" else ""
}

fun relDate(iso: String): String = when (iso.take(10)) {
    LocalDate.now().toString() -> "ma"
    LocalDate.now().minusDays(1).toString() -> "tegnap"
    LocalDate.now().plusDays(1).toString() -> "holnap"
    else -> huDate(iso, true)
}

/** side: ha van, széles ablakban a tartalom mellett, rögzítve látszik. */
@Composable
fun Screen(title: String, back: Boolean = true, actions: @Composable RowScope.() -> Unit = {}, fab: @Composable () -> Unit = {}, bottom: @Composable () -> Unit = {}, state: LazyStaggeredGridState = rememberLazyStaggeredGridState(), side: (@Composable ColumnScope.() -> Unit)? = null, content: Cells.() -> Unit) {
    val nav = LocalNav.current
    Scaffold(
        contentWindowInsets = WindowInsets.statusBars, containerColor = MaterialTheme.colorScheme.surface, floatingActionButton = fab, bottomBar = bottom,
        topBar = {
            Row(Modifier.fillMaxWidth().statusBarsPadding().heightIn(min = 64.dp).padding(start = if (back) 4.dp else 20.dp, end = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                if (back) IconButton({ nav.popBackStack() }) { Icon(Icons.AutoMirrored.Rounded.ArrowBack, "Vissza") }
                Text(title, Modifier.weight(1f), style = if (back) MaterialTheme.typography.titleLarge else MaterialTheme.typography.headlineMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                actions()
            }
        },
    ) { p ->
        Row(Modifier.fillMaxSize().padding(p).imePadding()) {
            // a rögzített bal hasáb (pl. térkép) mellett a többi kártya görgethető
            if (side != null) Column(Modifier.weight(1f).fillMaxHeight().padding(start = 16.dp, bottom = 12.dp).navigationBarsPadding(), verticalArrangement = Arrangement.spacedBy(8.dp), content = side)
            CardGrid(Modifier.weight(1f), state, content = content)
        }
    }
}

/** Alap kártya. brush: kiemelt, színátmenetes kártya világos szöveggel. */
@Composable
fun Tile(modifier: Modifier = Modifier, title: String? = null, onClick: (() -> Unit)? = null, color: Color = MaterialTheme.colorScheme.surfaceContainer, brush: Brush? = null, trailing: (@Composable () -> Unit)? = null, /** Hamis: a tartalom maga animálja a méretét. */ grow: Boolean = true, content: @Composable ColumnScope.() -> Unit) {
    val body: @Composable ColumnScope.() -> Unit = {
        Column((if (brush != null) Modifier.background(brush) else Modifier).padding(16.dp).then(if (grow) Modifier.animateContentSize(spring(0.85f, Spring.StiffnessMediumLow)) else Modifier), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            if (title != null) Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) { Text(title, Modifier.weight(1f), style = MaterialTheme.typography.titleMedium); trailing?.invoke() }
            content()
        }
    }
    val c = if (brush != null) CardDefaults.cardColors(LocalAccent.current.strong, LocalAccent.current.on) else CardDefaults.cardColors(containerColor = color)
    if (onClick != null) Card(onClick, modifier.fillMaxWidth(), shape = MaterialTheme.shapes.medium, colors = c, content = body) else Card(modifier.fillMaxWidth(), MaterialTheme.shapes.medium, c, content = body)
}

@Composable fun Muted(text: String, modifier: Modifier = Modifier) = Text(text, modifier, color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodyMedium)
@Composable fun Section(text: String) = Text(text, Modifier.padding(top = 8.dp), style = MaterialTheme.typography.titleLarge)

@Composable
fun Stat(value: String, label: String, modifier: Modifier = Modifier, big: Boolean = false) = Column(modifier) {
    Text(value, style = if (big) MaterialTheme.typography.displaySmall else MaterialTheme.typography.titleLarge, maxLines = 1)
    Text(label, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
}

@Composable
fun StatGrid(items: List<Pair<String, String>>, columns: Int = 3) = BoxWithConstraints(Modifier.fillMaxWidth()) {
    // keskeny kártyán vagy nagy betűvel kevesebb oszlop, hogy egy szám se vágódjon le
    val measure = rememberTextMeasurer(); val style = MaterialTheme.typography.titleLarge; val room = constraints.maxWidth; val gap = with(LocalDensity.current) { 8.dp.roundToPx() }
    val widest = remember(items, style, measure) { items.maxOfOrNull { measure.measure(it.first, style, maxLines = 1, softWrap = false).size.width } ?: 0 }
    val n = (room / (widest + gap).coerceAtLeast(1)).coerceIn(1, columns)
    Column(verticalArrangement = Arrangement.spacedBy(14.dp)) {
        items.chunked(n).forEach { row -> Row(Modifier.fillMaxWidth()) { row.forEach { (v, l) -> Stat(v, l, Modifier.weight(1f)) }; repeat(n - row.size) { Spacer(Modifier.weight(1f)) } } }
    }
}

/** Beviteli mezők egymás mellett; ha nem férnek el, több sorba törnek. */
@Composable
fun Fields(vararg fields: @Composable (Modifier) -> Unit) = BoxWithConstraints(Modifier.fillMaxWidth()) {
    val n = ((maxWidth.value + 12) / (130 * LocalDensity.current.fontScale + 12)).toInt().coerceIn(1, fields.size)
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) { fields.toList().chunked(n).forEach { row -> Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) { row.forEach { it(Modifier.weight(1f)) } } } }
}

@Composable
fun <T> ChipRow(options: List<Pair<T, String>>, selected: (T) -> Boolean, modifier: Modifier = Modifier, onClick: (T) -> Unit) =
    Row(modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) { options.forEach { (v, l) -> Pick(selected(v), l) { onClick(v) } } }

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun <T> ChipFlow(options: List<Pair<T, String>>, selected: (T) -> Boolean, second: Boolean = false, onClick: (T) -> Unit) =
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) { options.forEach { (v, l) -> Pick(selected(v), l, second) { onClick(v) } } }

/** Választható címke; a kijelölt telt színű és pipás. second: a második kiemelőszínnel (pl. további célok). */
@Composable
private fun Pick(on: Boolean, label: String, second: Boolean = false, onClick: () -> Unit) {
    val a = LocalAccent.current
    FilterChip(on, onClick, { Text(label) }, leadingIcon = if (on) ({ Icon(Icons.Rounded.Check, null, Modifier.size(18.dp)) }) else null,
        colors = FilterChipDefaults.filterChipColors(selectedContainerColor = if (second) a.strong2 else a.strong, selectedLabelColor = a.on, selectedLeadingIconColor = a.on))
}

/** Az app fő gombja kék–lila színátmenettel; ebben a csomagban ez lép a Material gomb helyére. */
@Composable
fun Button(onClick: () -> Unit, modifier: Modifier = Modifier, enabled: Boolean = true, contentPadding: PaddingValues = ButtonDefaults.ContentPadding, content: @Composable RowScope.() -> Unit) {
    val a = LocalAccent.current; val shape = ButtonDefaults.shape
    Surface(onClick, modifier.minimumInteractiveComponentSize().semantics { role = Role.Button }, enabled, shape, if (enabled) Color.Transparent else MaterialTheme.colorScheme.surfaceContainerHighest, if (enabled) a.on else MaterialTheme.colorScheme.onSurfaceVariant) {
        ProvideTextStyle(MaterialTheme.typography.labelLarge) {
            Row((if (enabled) Modifier.background(a.brush) else Modifier).defaultMinSize(ButtonDefaults.MinWidth, ButtonDefaults.MinHeight).padding(contentPadding), Arrangement.Center, Alignment.CenterVertically, content)
        }
    }
}

/** Kártya, amelynek a fejlécére koppintva a tartalma becsukható; az állapotot megjegyzi. note: becsukva látszó rövid összegzés; ha van, alapból csukva indul. */
@Composable
fun FoldTile(id: String, title: String, note: String? = null, content: @Composable ColumnScope.() -> Unit) {
    val set = app().settings; val p by set.flow.collectAsStateWithLifecycle()
    // az alapból csukott kártyáknál azt jegyezzük meg, ha nyitva van
    val mark = if (note != null) "+$id" else id; val marked = mark in p.folded.split(','); val shut = marked == (note == null)
    val turn by animateFloatAsState(if (shut) 0f else 180f, spring(0.7f, Spring.StiffnessMediumLow), label = "nyíl")
    Tile(grow = false) {
        Row(Modifier.fillMaxWidth().clip(MaterialTheme.shapes.small).clickable(onClickLabel = if (shut) "Kinyitás" else "Becsukás") { set.update { x -> x.copy(folded = x.folded.split(',').filter { it.isNotEmpty() }.let { if (marked) it - mark else it + mark }.joinToString(",")) } }.heightIn(min = 40.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) { Text(title, style = MaterialTheme.typography.titleMedium); if (note != null) AnimatedVisibility(shut, enter = fadeIn() + expandVertically(), exit = fadeOut() + shrinkVertically()) { Muted(note) } }; Icon(Icons.Rounded.ExpandMore, null, Modifier.graphicsLayer { rotationZ = turn })
        }
        // a tartalom a fejléc alól csúszik elő, mint egy fiók
        AnimatedVisibility(!shut, enter = expandVertically(spring(0.85f, Spring.StiffnessMediumLow), Alignment.Bottom) + fadeIn(tween(200)), exit = shrinkVertically(spring(1f, Spring.StiffnessMediumLow), Alignment.Bottom) + fadeOut(tween(160))) {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp), content = content)
        }
    }
}

/** Rövid visszajelzés; külön példány, hogy ugyanaz a szöveg kétszer is megjelenhessen. */
class Note(val text: String)

/** Üveges, lekerekített üzenet a képernyő tetején, az állapotsor alatt; magától vagy koppintásra eltűnik. */
@Composable
fun NoteHost(note: Note?, modifier: Modifier = Modifier, onDone: () -> Unit) {
    var last by remember { mutableStateOf(note) }; if (note != null) last = note
    LaunchedEffect(note) { if (note != null) { kotlinx.coroutines.delay(3000L + note.text.length * 40L); onDone() } }
    AnimatedVisibility(note != null, modifier, enter = slideInVertically(spring(0.75f, Spring.StiffnessMediumLow)) { -it } + fadeIn(), exit = slideOutVertically(tween(220)) { -it } + fadeOut(tween(200))) {
        val a = LocalAccent.current; val shape = RoundedCornerShape(24.dp)
        Row(Modifier.statusBarsPadding().padding(16.dp, 8.dp).widthIn(max = 520.dp).shadow(12.dp, shape).clip(shape).background(MaterialTheme.colorScheme.surface).background(Brush.horizontalGradient(listOf(a.strong.copy(0.88f), a.strong2.copy(0.88f))))
            .background(Brush.verticalGradient(listOf(Color.White.copy(0.16f), Color.Transparent))).border(1.dp, Color.White.copy(0.28f), shape).clickable(onClick = onDone).semantics { liveRegion = LiveRegionMode.Polite }.padding(20.dp, 14.dp)) {
            Text(last?.text.orEmpty(), color = a.on, style = MaterialTheme.typography.bodyLarge)
        }
    }
}

/** A kijelölés háttere, amely az előző elemről az újra csúszik át. A content az elemek jelölőjét kapja: mark(i) kerül az ikonra. */
@Composable
fun SlidingPill(selected: Int, width: Dp, height: Dp, modifier: Modifier = Modifier, content: @Composable (mark: (Int) -> Modifier) -> Unit) {
    val at = remember { mutableStateMapOf<Int, Offset>() }; var root by remember { mutableStateOf<LayoutCoordinates?>(null) }
    val pos = remember { Animatable(Offset.Zero, Offset.VectorConverter) }; var ready by remember { mutableStateOf(false) }
    val target = at[selected]; val color = LocalAccent.current.strong
    LaunchedEffect(target) { if (target == null) ready = false else if (!ready) { pos.snapTo(target); ready = true } else pos.animateTo(target, spring(0.72f, 420f)) }
    Box(modifier.onPlaced { root = it }.drawBehind {
        if (ready) Size(width.toPx(), height.toPx()).let { drawRoundRect(color, pos.value - Offset(it.width / 2, it.height / 2), it, CornerRadius(it.height / 2)) }
    }) { content { i -> Modifier.onGloballyPositioned { c -> root?.takeIf { it.isAttached && c.isAttached }?.let { at[i] = it.localPositionOf(c, Offset(c.size.width / 2f, c.size.height / 2f)) } } } }
}

@Composable
fun BigButton(text: String, modifier: Modifier = Modifier, icon: ImageVector? = null, enabled: Boolean = true, tonal: Boolean = false, light: Boolean = false, onClick: () -> Unit) {
    val m = modifier.fillMaxWidth().height(56.dp)
    val c: @Composable RowScope.() -> Unit = { if (icon != null) { Icon(icon, null); Spacer(Modifier.width(8.dp)) }; Text(text, style = MaterialTheme.typography.titleMedium) }
    if (light) androidx.compose.material3.Button(onClick, m, enabled, colors = ButtonDefaults.buttonColors(Color.White, LocalAccent.current.strong.takeIf { LocalAccent.current.on == Color.White } ?: Color(0xFF14151F)), content = c)
    else if (tonal) FilledTonalButton(onClick, m, enabled, content = c) else Button(onClick, m, enabled, content = c)
}

/** Szöveg → szám; vesszőt és pontot is elfogad. */
fun String.dbl(): Double? = filterNot { it.isWhitespace() }.replace(',', '.').toDoubleOrNull()

@Composable
fun NumField(value: String, label: String, modifier: Modifier = Modifier, suffix: String? = null, decimal: Boolean = false, onChange: (String) -> Unit) =
    OutlinedTextField(value, { s -> onChange(s.filter { it.isDigit() || (decimal && it in ",.") }) }, modifier, label = { Text(label, maxLines = 1, overflow = TextOverflow.Ellipsis) }, suffix = suffix?.let { { Text(it) } }, singleLine = true,
        keyboardOptions = KeyboardOptions(keyboardType = if (decimal) KeyboardType.Decimal else KeyboardType.Number), shape = MaterialTheme.shapes.small)

@Composable
fun TextIn(value: String, label: String, modifier: Modifier = Modifier.fillMaxWidth(), lines: Int = 1, onChange: (String) -> Unit) =
    OutlinedTextField(value, onChange, modifier, label = { Text(label) }, singleLine = lines == 1, minLines = lines, shape = MaterialTheme.shapes.small)

@Composable
fun SwitchRow(title: String, sub: String? = null, checked: Boolean, onChange: (Boolean) -> Unit) =
    Row(Modifier.fillMaxWidth().clip(MaterialTheme.shapes.small).clickable { onChange(!checked) }.padding(vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) { Text(title, style = MaterialTheme.typography.bodyLarge); if (sub != null) Muted(sub) }
        Spacer(Modifier.width(12.dp)); Switch(checked, onChange)
    }

@Composable
fun ListRow(title: String, sub: String? = null, leading: (@Composable () -> Unit)? = null, trailing: (@Composable () -> Unit)? = null, onClick: (() -> Unit)? = null) =
    Row(Modifier.fillMaxWidth().clip(MaterialTheme.shapes.small).then(if (onClick != null) Modifier.clickable(onClick = onClick) else Modifier).heightIn(min = 52.dp).padding(vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
        if (leading != null) { leading(); Spacer(Modifier.width(12.dp)) }
        Column(Modifier.weight(1f)) { Text(title, style = MaterialTheme.typography.bodyLarge); if (!sub.isNullOrEmpty()) Muted(sub) }
        trailing?.invoke()
    }

@Composable
fun Progress(label: String, value: Double, goal: Double, unit: String, color: Color) = Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
    Row { Text(label, Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium); Text("${num(value, 0)} / ${num(goal, 0)} $unit", style = MaterialTheme.typography.bodyMedium) }
    LinearProgressIndicator({ if (goal > 0) (value / goal).coerceIn(0.0, 1.0).toFloat() else 0f }, Modifier.fillMaxWidth().height(8.dp).clip(CircleShape), color, MaterialTheme.colorScheme.surfaceContainerHighest, gapSize = 0.dp, drawStopIndicator = {})
}

@Composable
fun Empty(icon: ImageVector, title: String, text: String, action: String? = null, onClick: () -> Unit = {}) =
    Column(Modifier.fillMaxWidth().padding(vertical = 40.dp, horizontal = 16.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Box(Modifier.size(84.dp).clip(CircleShape).background(MaterialTheme.colorScheme.secondaryContainer), Alignment.Center) { Icon(icon, null, Modifier.size(40.dp), MaterialTheme.colorScheme.onSecondaryContainer) }
        Text(title, style = MaterialTheme.typography.titleLarge)
        Text(text, color = MaterialTheme.colorScheme.onSurfaceVariant, textAlign = androidx.compose.ui.text.style.TextAlign.Center)
        if (action != null) Button(onClick) { Text(action) }
    }

@Composable
fun Confirm(title: String, text: String, ok: String, onDismiss: () -> Unit, onOk: () -> Unit) =
    AlertDialog(onDismiss, { TextButton({ onOk(); onDismiss() }) { Text(ok) } }, dismissButton = { TextButton(onDismiss) { Text("Mégse") } }, title = { Text(title) }, text = { Text(text) })

@Composable fun Dot(c: Color, size: Dp = 10.dp) = Box(Modifier.size(size).clip(CircleShape).background(c))

@Composable
fun LegendItem(c: Color, text: String) = Row(verticalAlignment = Alignment.CenterVertically) { Dot(c); Spacer(Modifier.width(6.dp)); Text(text, style = MaterialTheme.typography.bodySmall) }

@Composable
@OptIn(ExperimentalMaterial3Api::class)
fun Sheet(onDismiss: () -> Unit, scroll: Boolean = true, content: @Composable ColumnScope.() -> Unit) =
    ModalBottomSheet(onDismiss, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) { Column(Modifier.fillMaxWidth().then(if (scroll) Modifier.verticalScroll(rememberScrollState()) else Modifier).padding(horizontal = 20.dp).padding(bottom = 24.dp), verticalArrangement = Arrangement.spacedBy(12.dp), content = content) }

/** Dátumválasztó gomb. */
@Composable
@OptIn(ExperimentalMaterial3Api::class)
fun DateButton(date: String?, label: String, modifier: Modifier = Modifier, onPick: (String) -> Unit) {
    var open by remember { mutableStateOf(false) }
    OutlinedButton({ open = true }, modifier.heightIn(min = 52.dp), shape = MaterialTheme.shapes.small) { Text(if (date.isNullOrBlank()) label else "$label: ${huDate(date)}") }
    if (open) {
        val st = rememberDatePickerState(date?.takeIf { it.isNotBlank() }?.let { LocalDate.parse(it).toEpochDay() * 86400000 })
        DatePickerDialog({ open = false }, { TextButton({ st.selectedDateMillis?.let { onPick(LocalDate.ofEpochDay(it / 86400000).toString()) }; open = false }) { Text("Kész") } }) { DatePicker(st) }
    }
}

/** Legördülő menü, amely elválik a mögötte lévő kártyától. */
@Composable
fun DropdownMenu(open: Boolean, close: () -> Unit, content: @Composable ColumnScope.() -> Unit) = androidx.compose.material3.DropdownMenu(
    open, close, shape = MaterialTheme.shapes.medium, containerColor = MaterialTheme.colorScheme.surfaceContainerHighest,
    border = androidx.compose.foundation.BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant), content = content,
)
