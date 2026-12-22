package hu.runnerapp.ui

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateContentSize
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.Error
import androidx.compose.material.icons.rounded.Info
import androidx.compose.material.icons.rounded.Warning
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.navigation.NavController
import hu.runnerapp.App
import hu.runnerapp.core.Finding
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

@Composable
fun Screen(title: String, back: Boolean = true, actions: @Composable RowScope.() -> Unit = {}, fab: @Composable () -> Unit = {}, bottom: @Composable () -> Unit = {}, content: LazyListScope.() -> Unit) {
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
    ) { p -> LazyColumn(Modifier.fillMaxSize().padding(p).imePadding(), contentPadding = PaddingValues(16.dp, 4.dp, 16.dp, 96.dp), verticalArrangement = Arrangement.spacedBy(12.dp), content = content) }
}

/** Alap kártya. */
@Composable
fun Tile(modifier: Modifier = Modifier, title: String? = null, onClick: (() -> Unit)? = null, color: Color = MaterialTheme.colorScheme.surfaceContainer, trailing: (@Composable () -> Unit)? = null, content: @Composable ColumnScope.() -> Unit) {
    val body: @Composable ColumnScope.() -> Unit = {
        Column(Modifier.padding(16.dp).animateContentSize(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            if (title != null) Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) { Text(title, Modifier.weight(1f), style = MaterialTheme.typography.titleMedium); trailing?.invoke() }
            content()
        }
    }
    val c = CardDefaults.cardColors(containerColor = color)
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
fun StatGrid(items: List<Pair<String, String>>, columns: Int = 3) = Column(verticalArrangement = Arrangement.spacedBy(14.dp)) {
    items.chunked(columns).forEach { row -> Row(Modifier.fillMaxWidth()) { row.forEach { (v, l) -> Stat(v, l, Modifier.weight(1f)) }; repeat(columns - row.size) { Spacer(Modifier.weight(1f)) } } }
}

@Composable
fun <T> ChipRow(options: List<Pair<T, String>>, selected: (T) -> Boolean, modifier: Modifier = Modifier, onClick: (T) -> Unit) =
    Row(modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) { options.forEach { (v, l) -> FilterChip(selected(v), { onClick(v) }, { Text(l) }) } }

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun <T> ChipFlow(options: List<Pair<T, String>>, selected: (T) -> Boolean, onClick: (T) -> Unit) =
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) { options.forEach { (v, l) -> FilterChip(selected(v), { onClick(v) }, { Text(l) }) } }

@Composable
fun BigButton(text: String, modifier: Modifier = Modifier, icon: ImageVector? = null, enabled: Boolean = true, tonal: Boolean = false, onClick: () -> Unit) {
    val m = modifier.fillMaxWidth().height(56.dp)
    val c: @Composable RowScope.() -> Unit = { if (icon != null) { Icon(icon, null); Spacer(Modifier.width(8.dp)) }; Text(text, style = MaterialTheme.typography.titleMedium) }
    if (tonal) FilledTonalButton(onClick, m, enabled, content = c) else Button(onClick, m, enabled, content = c)
}

/** Szöveg → szám; vesszőt és pontot is elfogad. */
fun String.dbl(): Double? = trim().replace(',', '.').toDoubleOrNull()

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

/** Coach-megállapítás; megérintve látszik, miből következik. */
@Composable
fun FindingRow(f: Finding, startOpen: Boolean = false) {
    var open by rememberSaveable(f.text) { mutableStateOf(startOpen) }
    val d = LocalData.current
    val (icon, c) = when (f.severity) { "good" -> Icons.Rounded.CheckCircle to d.good; "warn" -> Icons.Rounded.Warning to d.warn; "alert" -> Icons.Rounded.Error to d.alert; else -> Icons.Rounded.Info to d.blue }
    Row(Modifier.fillMaxWidth().clip(MaterialTheme.shapes.small).clickable { open = !open }.padding(vertical = 4.dp)) {
        Icon(icon, when (f.severity) { "good" -> "Jó"; "warn" -> "Figyelem"; "alert" -> "Fontos"; else -> "Infó" }, Modifier.padding(top = 1.dp).size(22.dp), tint = c)
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(f.text, style = MaterialTheme.typography.bodyLarge)
            AnimatedVisibility(open) { Column(Modifier.padding(top = 6.dp).clip(MaterialTheme.shapes.small).background(MaterialTheme.colorScheme.surfaceContainerHighest).padding(10.dp).fillMaxWidth()) { Muted(f.why) } }
            if (!open) Text("Miért?", style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary)
        }
    }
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
fun Sheet(onDismiss: () -> Unit, content: @Composable ColumnScope.() -> Unit) =
    ModalBottomSheet(onDismiss, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) { Column(Modifier.fillMaxWidth().padding(horizontal = 20.dp).padding(bottom = 24.dp), verticalArrangement = Arrangement.spacedBy(12.dp), content = content) }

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
