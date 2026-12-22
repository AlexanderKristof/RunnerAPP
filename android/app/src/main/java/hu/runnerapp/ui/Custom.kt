package hu.runnerapp.ui

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.staggeredgrid.items
import androidx.compose.foundation.lazy.staggeredgrid.itemsIndexed
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.material.icons.automirrored.rounded.Undo
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import hu.runnerapp.core.*
import kotlinx.coroutines.launch

/*
 * Testreszabás: a Coach küszöbei és a program listái (típusok, étkezések, célok, zónák, …) a shared/coach/config.json leírása alapján.
 * Új küszöb vagy lista felvételéhez itt semmit nem kell módosítani.
 */

private fun show(x: Any?): String = when (x) { is Number -> num(x.toDouble(), 2).filterNot { it.isWhitespace() }.replace('−', '-'); null -> ""; else -> "$x" }

@Composable
private fun SignedField(value: String, label: String, modifier: Modifier = Modifier, suffix: String? = null, error: Boolean = false, onChange: (String) -> Unit) =
    OutlinedTextField(value, { s -> onChange(s.filter { it.isDigit() || it in ",.-" }) }, modifier, label = if (label.isEmpty()) null else ({ Text(label) }), suffix = suffix?.takeIf { it.isNotEmpty() }?.let { { Text(it) } }, isError = error, singleLine = true,
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number), shape = MaterialTheme.shapes.small)

@Composable
fun CustomScreen() {
    val nav = LocalNav.current; val repo = repo(); val scope = rememberCoroutineScope(); val snack = LocalSnack.current
    var ask by remember { mutableStateOf(false) }
    Screen("Testreszabás", actions = { IconButton({ ask = true }) { Icon(Icons.Rounded.RestartAlt, "Minden vissza az alapértékre") } }) {
        item { Tile(title = "Listák") { Conf.specLists.forEach { (k, s) -> ListRow(s.s("label")!!, "${Conf.items(k).size} elem", trailing = { Icon(Icons.Rounded.ChevronRight, null) }) { nav.navigate("custom/l/$k") } } } }
        item {
            Tile(title = "Határértékek") {
                Conf.spec.list("groups").forEach { g ->
                    val own = Conf.specValues.count { (k, s) -> s.s("group") == g.s("key") && Conf.v(k) != s.d("value") }
                    ListRow(g.s("label")!!, if (own > 0) "$own saját érték" else null, trailing = { Icon(Icons.Rounded.ChevronRight, null) }) { nav.navigate("custom/v/${g.s("key")}") }
                }
                Muted("A Coach ezekből dolgozik. A módosítás azonnal érvényes, és szinkronizáláskor a PC-re is átkerül.")
            }
        }
    }
    if (ask) Confirm("Minden vissza az alapértékre?", "Az összes saját határérték és lista elvész.", "Visszaállítás", { ask = false }) { scope.launch { repo.resetConfig(); snack("Visszaállítva.") } }
}

@Composable
fun CustomValues(group: String) {
    val repo = repo(); val scope = rememberCoroutineScope()
    val title = Conf.spec.list("groups").firstOrNull { it.s("key") == group }?.s("label").orEmpty()
    Screen(title) {
        items(Conf.specValues.filter { it.value.s("group") == group }.toList(), { it.first }) { (k, s) ->
            val now = Conf.v(k); val base = s.d("value")!!; val lo = s.d("min")!!; val hi = s.d("max")!!
            var t by remember(now) { mutableStateOf(show(now)) }
            val v = t.dbl()
            val bad = v == null || v !in lo..hi
            fun set(x: Double?) { scope.launch { repo.setConfig("v", k, x?.takeIf { it != base }) } }
            Tile {
                Text(s.s("label")!!, style = MaterialTheme.typography.bodyLarge)
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    SignedField(t, "", Modifier.weight(1f), s.s("unit"), bad) { t = it }
                    if (t != show(now)) FilledTonalIconButton({ if (!bad) set(v) }, enabled = !bad) { Icon(Icons.Rounded.Check, "Mentés: ${s.s("label")}") }
                    else if (now != base) IconButton({ set(null) }) { Icon(Icons.AutoMirrored.Rounded.Undo, "Vissza az alapértékre: ${s.s("label")}") }
                }
                Muted("Alapérték: ${show(base)}. Megengedett: ${show(lo)} és ${show(hi)} között.")
            }
        }
    }
}

private fun options(f: Obj): List<Pair<String, String>> =
    if (f.s("type") == "ref") Conf.items(f.s("list")!!).map { it.s("code")!! to it.s("name")!! } else (f["options"] as List<*>).map { "$it" }.zip((f["labels"] as List<*>).map { "$it" })

private fun cell(f: Obj, x: Obj): String = x[f.s("key")!!].let { v -> when (f.s("type")) { "flag" -> if (x.b(f.s("key")!!)) "igen" else "nem"; "choice", "ref" -> options(f).firstOrNull { it.first == v }?.second ?: show(v); else -> show(v) } }

@Composable
fun CustomList(name: String) {
    val repo = repo(); val scope = rememberCoroutineScope(); val snack = LocalSnack.current
    val spec = Conf.specLists[name] ?: return
    val xs = Conf.items(name); val fields = spec.list("fields"); val fixed = spec.b("fixed")
    var edit by remember { mutableStateOf<Obj?>(null) }; var ask by remember { mutableStateOf(false) }
    fun save(l: List<Obj>) { scope.launch { repo.setConfig("l", name, l.takeIf { it != spec.list("items") }) } }
    Screen(spec.s("label")!!, actions = {
        IconButton({ ask = true }) { Icon(Icons.AutoMirrored.Rounded.Undo, "Vissza az alapértékre") }
        if (!fixed) IconButton({ val n = generateSequence(1) { it + 1 }.first { i -> xs.none { it.s("code") == "own$i" } }; edit = spec.o("new").orEmpty() + ("code" to "own$n") }) { Icon(Icons.Rounded.Add, "Új elem") }
    }) {
        itemsIndexed(xs, { _, x -> x.s("code")!! }) { i, x ->
            Tile(title = cell(fields[0], x), onClick = { edit = x }, trailing = {
                fun move(d: Int) = save(xs.toMutableList().apply { add(i + d, removeAt(i)) })
                Row { if (i > 0) IconButton({ move(-1) }) { Icon(Icons.Rounded.KeyboardArrowUp, "Feljebb") }; if (i < xs.lastIndex) IconButton({ move(1) }) { Icon(Icons.Rounded.KeyboardArrowDown, "Lejjebb") } }
            }) { Muted(fields.drop(1).filter { cell(it, x).isNotEmpty() }.joinToString(" · ") { "${it.s("label")}: ${cell(it, x)}" }) }
        }
        if (xs.any { it.b("locked") } && !fixed) wide { Muted("A beépített elemek átírhatók, de az elemzéshez kellenek, ezért nem törölhetők.") }
    }
    edit?.let { x ->
        val old = xs.any { it.s("code") == x.s("code") }
        ItemSheet(x, fields, { edit = null }, if (old && !x.b("locked") && !fixed) ({ save(xs.filter { it.s("code") != x.s("code") }); edit = null; snack("Törölve.") }) else null) { y ->
            save(if (old) xs.map { if (it.s("code") == y.s("code")) y else it } else xs + y); edit = null
        }
    }
    if (ask) Confirm("Vissza az alapértékekre?", "Ez a lista áll vissza: ${spec.s("label")}.", "Visszaállítás", { ask = false }) { scope.launch { repo.setConfig("l", name, null) } }
}

@Composable
private fun ItemSheet(x: Obj, fields: List<Obj>, onDismiss: () -> Unit, onDelete: (() -> Unit)?, onOk: (Obj) -> Unit) = Sheet(onDismiss) {
    val v = remember(x) { mutableStateMapOf<String, Any?>().apply { fields.forEach { f -> val k = f.s("key")!!; put(k, if (f.s("type") in setOf("num", "text")) show(x[k]) else x[k]) } } }
    fields.forEach { f ->
        val k = f.s("key")!!; val label = f.s("label")!!
        when (f.s("type")) {
            "flag" -> SwitchRow(label, null, (v[k] as? Number)?.toDouble() == 1.0) { v[k] = if (it) 1.0 else 0.0 }
            "choice", "ref" -> { Text(label, style = MaterialTheme.typography.titleSmall); ChipFlow(options(f), { v[k] == it }) { v[k] = it } }
            "num" -> SignedField(v[k] as String, label, Modifier.fillMaxWidth(), error = (v[k] as String).dbl() == null) { v[k] = it }
            else -> TextIn(v[k] as String, label) { v[k] = it }
        }
    }
    val ok = fields.all { f -> val s = v[f.s("key")!!]; when (f.s("type")) { "num" -> (s as String).dbl() != null; "text" -> f.s("key") != "name" || (s as String).isNotBlank(); else -> true } }
    BigButton("Mentés", enabled = ok) {
        // amihez nem nyúltak, az pontosan marad (a kiírt szám kerekített)
        onOk(x + fields.associate { f -> val k = f.s("key")!!; k to when (f.s("type")) { "num" -> if (v[k] == show(x[k])) x[k] else (v[k] as String).dbl(); "text" -> (v[k] as String).trim(); else -> v[k] } })
    }
    if (onDelete != null) TextButton(onDelete, Modifier.fillMaxWidth()) { Text("Törlés", color = MaterialTheme.colorScheme.error) }
}
