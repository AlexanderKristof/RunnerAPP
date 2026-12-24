package hu.runnerapp.ui

import android.content.Intent
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.staggeredgrid.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.google.mlkit.vision.barcode.common.Barcode
import com.google.mlkit.vision.codescanner.GmsBarcodeScannerOptions
import com.google.mlkit.vision.codescanner.GmsBarcodeScanning
import hu.runnerapp.core.*
import hu.runnerapp.data.*
import kotlin.math.max
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Az étkezések (a beállításokban szerkeszthetők); used: naplózott, de már törölt étkezések is látszanak. */
fun slots(used: Collection<String> = emptyList()): List<Pair<String, String>> = Conf.items("meal_slots").map { it.s("code")!! to it.s("name")!! }.let { xs -> xs + (used.toSet() - xs.map { it.first }.toSet()).map { it to "Egyéb" } }
fun mainSlots() = Conf.items("meal_slots").filter { it.b("main") }.map { it.s("code")!! to it.s("name")!! }
/** Ékezet- és nagybetűfüggetlen kereséshez. */
fun fold(s: String) = java.text.Normalizer.normalize(s.lowercase(), java.text.Normalizer.Form.NFD).replace(Regex("\\p{M}"), "")
private fun g(x: Double) = num(x, if (x < 10) 1 else 0)

/** Napi célok: edzésnapon több, pihenőnapon kevesebb kalória. */
@Composable
fun targetFor(date: String): Pair<Int, Goal>? {
    val repo = repo()
    val goal by repo.dao.goal().collectAsStateWithLifecycle(null)
    val days by remember(date) { repo.dao.planDays(date, date) }.collectAsStateWithLifecycle(emptyList())
    return goal?.let { (if (days.firstOrNull()?.type in setOf("RUN", "WORKOUT")) it.kcal_train else it.kcal_rest) to it }
}

@Composable
fun rememberLookup(): ((FoodLog) -> FoodAmount?) {
    val repo = repo()
    val f by repo.dao.foods().collectAsStateWithLifecycle(emptyList()); val r by repo.dao.recipes().collectAsStateWithLifecycle(emptyList()); val i by repo.dao.recipeItems().collectAsStateWithLifecycle(emptyList())
    return remember(f, r, i) { resolver(f, r, i) }
}

@Composable
fun MacroBars(t: Macros, kcal: Int, goal: Goal) {
    val d = LocalData.current
    Progress("Kalória", t.kcal, kcal.toDouble(), "kcal", d.blue)
    Progress("Fehérje", t.protein, goal.protein_g.toDouble(), "g", d.orange)
    Progress("Szénhidrát", t.carbs, goal.carbs_g.toDouble(), "g", d.aqua)
    Progress("Zsír", t.fat, goal.fat_g.toDouble(), "g", d.yellow)
}

@Composable
fun FoodScreen() {
    val repo = repo(); val nav = LocalNav.current; val snack = LocalSnack.current; val scope = rememberCoroutineScope()
    var date by remember { mutableStateOf(today()) }; var menu by remember { mutableStateOf(false) }
    val logs by remember(date) { repo.dao.foodLogs(date) }.collectAsStateWithLifecycle(emptyList())
    val planned by remember(date) { repo.dao.plannedMeals(date, date) }.collectAsStateWithLifecycle(emptyList())
    val templates by repo.dao.mealTemplates().collectAsStateWithLifecycle(emptyList()); val titems by repo.dao.mealTemplateItems().collectAsStateWithLifecycle(emptyList())
    val look = rememberLookup(); val target = targetFor(date)
    var dice by remember { mutableStateOf<Pair<String, String>?>(null) }; var add by remember { mutableStateOf<String?>(null) }; var edit by remember { mutableStateOf<FoodLog?>(null) }; var saveSlot by remember { mutableStateOf<String?>(null) }
    val day = logs.filter { it.date == date }
    val tot = remember(day, look) { Nutrition.total(day.mapNotNull(look)) }
    Screen("Étrend", false, actions = {
        IconButton({ nav.navigate("menu") }) { Icon(Icons.Rounded.CalendarMonth, "Heti menü és bevásárlólista") }
        Box { // a menü a gombjához igazodik
            IconButton({ menu = true }) { Icon(Icons.Rounded.MoreVert, "További műveletek") }
            DropdownMenu(menu, { menu = false }) { listOf("foods" to "Ételek", "recipes" to "Receptek", "meals" to "Étkezés-sablonok", "food_stats" to "Statisztika").forEach { (r, l) -> DropdownMenuItem({ Text(l) }, { menu = false; nav.navigate(r) }) } }
        }
    }) {
        wide {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween) {
                IconButton({ date = addDays(date, -1) }) { Icon(Icons.Rounded.ChevronLeft, "Előző nap") }
                Text(relDate(date).replaceFirstChar { it.uppercase() }, style = MaterialTheme.typography.titleLarge)
                IconButton({ date = addDays(date, 1) }) { Icon(Icons.Rounded.ChevronRight, "Következő nap") }
            }
        }
        wide { BigButton("Elmondom, mit ettem", icon = Icons.Rounded.Mic) { nav.navigate("meal_voice?date=$date") } }
        target?.let { (kcal, goal) ->
            item {
                Tile {
                    MacroBars(tot, kcal, goal)
                    val open = mainSlots().count { (s, _) -> day.none { it.slot == s } }; val left = goal.protein_g - tot.protein
                    if (date == today() && open > 0 && left > 10) Muted("Még ${num(left, 0)} g fehérje kell: étkezésenként kb. ${num(left / open, 0)} g a hátralévő $open alkalomra.")
                }
            }
        }
        item {
            val fs by produceState<List<Finding>>(emptyList(), day, target, LocalConfig.current) { value = repo.foodReport(date) }
            if (fs.isNotEmpty()) Tile(title = "Coach") { Findings(fs) }
        }
        if (planned.isNotEmpty() && day.isEmpty()) item { BigButton("A tervezett menü naplózása", icon = Icons.Rounded.DoneAll, tonal = true) { scope.launch { repo.save(*planned.map { FoodLog(date = date, slot = it.slot, food_id = it.food_id, grams = it.grams, source = MANUAL) }.toTypedArray()) } } }
        items(slots(day.map { it.slot }), { it.first }) { (slot, name) ->
            val ls = day.filter { it.slot == slot }; val t = Nutrition.total(ls.mapNotNull(look))
            Tile(title = name, trailing = { Row(verticalAlignment = Alignment.CenterVertically) {
                if (ls.isNotEmpty()) { Muted("${num(t.kcal, 0)} kcal · ${num(t.protein, 0)} g"); IconButton({ saveSlot = slot }) { Icon(Icons.Rounded.BookmarkAdd, "Mentés sablonként") } }
                IconButton({ dice = slot to name }) { Icon(Icons.Rounded.Casino, "$name: ötlet kockával") }
                FilledTonalIconButton({ add = slot }) { Icon(Icons.Rounded.Add, "$name: étel hozzáadása") }
            } }) { ls.forEach { l -> look(l)?.let { a -> val m = Nutrition.total(listOf(a)); ListRow(a.food.name, "${g(a.grams)} g · ${num(m.protein, 0)} g fehérje${if (l.source == VOICE) " · hanggal" else ""}", trailing = { Text("${num(m.kcal, 0)} kcal") }) { edit = l } } } }
        }
        if (tot.kcal > 0) item {
            val d = LocalData.current
            Tile(title = "Miből jött a kalória") {
                val p = tot.protein * 4; val c = tot.carbs * 4; val f = tot.fat * 9; val s = max(1.0, p + c + f)
                Donut(listOf(Slice("Fehérje", p, d.orange, "${num(tot.protein, 0)} g · ${num(p / s * 100, 0)}%"), Slice("Szénhidrát", c, d.aqua, "${num(tot.carbs, 0)} g · ${num(c / s * 100, 0)}%"), Slice("Zsír", f, d.yellow, "${num(tot.fat, 0)} g · ${num(f / s * 100, 0)}%")), num(tot.kcal, 0), "kcal")
                Muted("Rost: ${num(tot.fiber, 0)} g, só: ${num(tot.salt)} g")
            }
        }
    }
    dice?.let { (k, n) -> MealIdeaSheet(k, n, date) { dice = null } }
    add?.let { slot ->
        FoodPicker({ add = null }, templates.map { t -> t to titems.filter { it.meal_template_id == t.id } }, { its -> scope.launch { repo.save(*its.map { FoodLog(date = date, slot = slot, food_id = it.food_id, grams = it.grams, source = MANUAL) }.toTypedArray()); add = null } }) { f, r, gr ->
            scope.launch { repo.save(FoodLog(date = date, slot = slot, food_id = f?.id, recipe_id = r?.id, grams = gr, source = MANUAL)); add = null }
        }
    }
    edit?.let { l -> look(l)?.let { a -> GramSheet(a.food, a.grams, { edit = null }, { scope.launch { repo.delete(l); edit = null } }, l.said?.let { "Így hangzott el: „$it”" }) { x -> scope.launch { repo.save(l.copy(grams = x)); edit = null } } } }
    saveSlot?.let { s -> MealName({ saveSlot = null }) { code, name -> scope.launch {
        val t = MealTemplate(code = code, name = name, slot = s)
        val its = day.filter { it.slot == s && it.food_id != null }.map { MealTemplateItem(meal_template_id = t.id, food_id = it.food_id!!, grams = it.grams) }
        if (its.isEmpty()) snack("Receptből nem lehet sablont menteni, csak ételekből.") else { repo.save(t, *its.toTypedArray()); snack("$code elmentve.") }
        saveSlot = null
    } } }
}

@Composable
private fun MealName(onDismiss: () -> Unit, onOk: (String, String) -> Unit) = Sheet(onDismiss) {
    var code by remember { mutableStateOf("") }; var name by remember { mutableStateOf("") }
    Text("Mentés étkezés-sablonként", style = MaterialTheme.typography.titleLarge)
    TextIn(code, "Rövid kód (pl. R3)") { code = it }; TextIn(name, "Név") { name = it }
    BigButton("Mentés", enabled = code.isNotBlank()) { onOk(code.trim(), name.trim().ifEmpty { code.trim() }) }
}

@Composable
fun GramSheet(f: FoodData, start: Double, onDismiss: () -> Unit, onDelete: (() -> Unit)? = null, note: String? = null, onOk: (Double) -> Unit) = Sheet(onDismiss) {
    var v by remember { mutableStateOf(num(start).replace(" ", "")) }
    val x = v.dbl() ?: 0.0; val m = Nutrition.total(listOf(FoodAmount(f, x)))
    Text(f.name, style = MaterialTheme.typography.titleLarge); f.portionLabel?.let { Muted("Szokásos adag: $it") }; note?.let { Muted(it) }
    NumField(v, "Mennyiség", Modifier.fillMaxWidth(), "g", true) { v = it }
    if (start > 0) ChipRow(listOf(0.5, 1.0, 1.5, 2.0, 3.0).map { it to "${num(start * it, 0)} g" }, { it * start == x }) { v = num(start * it).replace(" ", "") }
    StatGrid(listOf(num(m.kcal, 0) to "kcal", "${num(m.protein)} g" to "fehérje", "${num(m.carbs)} g" to "szénhidrát", "${num(m.fat)} g" to "zsír"), 4)
    BigButton("Mentés", enabled = x > 0) { onOk(x) }
    if (onDelete != null) TextButton(onDelete, Modifier.fillMaxWidth()) { Text("Törlés", color = MaterialTheme.colorScheme.error) }
}

/** Étel kiválasztása: keresés, sablon, recept, vonalkód, Open Food Facts. */
@Composable
fun FoodPicker(onDismiss: () -> Unit, templates: List<Pair<MealTemplate, List<MealTemplateItem>>> = emptyList(), onTemplate: (List<MealTemplateItem>) -> Unit = {}, recipes: Boolean = true, start: String = "", onPick: (Food?, Recipe?, Double) -> Unit) {
    val repo = repo(); val scope = rememberCoroutineScope(); val ctx = LocalContext.current
    val stored by repo.dao.foods().collectAsStateWithLifecycle(emptyList()); val foods = remember(stored) { stored.filter { it.category != GUESS } }; val rs by repo.dao.recipes().collectAsStateWithLifecycle(emptyList()); val ri by repo.dao.recipeItems().collectAsStateWithLifecycle(emptyList())
    var q by remember { mutableStateOf(start) }; var web by remember { mutableStateOf<List<Food>?>(null) }; var msg by remember { mutableStateOf<String?>(null) }; var busy by remember { mutableStateOf(false) }
    var sel by remember { mutableStateOf<Triple<Food?, Recipe?, FoodData>?>(null) }
    val byId = remember(foods) { foods.associateBy { it.id } }
    val hits = remember(q, foods) { val w = fold(q).split(" ").filter { it.isNotBlank() }; foods.filter { f -> val n = fold(f.name); w.all { it in n } }.sortedBy { if (w.isNotEmpty() && fold(it.name).startsWith(w[0])) 0 else 1 }.take(60) }
    fun off(what: suspend () -> List<Food>) = scope.launch { busy = true; msg = null; runCatching { what() }.onSuccess { web = it; if (it.isEmpty()) msg = "Nincs találat az Open Food Factsben. Felveheted saját ételként." }.onFailure { msg = if (it is java.net.UnknownHostException) "Nincs internetkapcsolat." else it.message ?: "Nem sikerült a keresés." }; busy = false }
    val cur = sel
    if (cur != null) {
        GramSheet(cur.third, cur.first?.default_portion_g ?: cur.second?.let { r -> ri.filter { it.recipe_id == r.id }.sumOf { it.grams } / max(1.0, r.servings) } ?: 100.0, { sel = null }) { x ->
            scope.launch { cur.first?.let { if (byId[it.id] == null) repo.save(it) }; onPick(cur.first, cur.second, x) }
        }
        return
    }
    Sheet(onDismiss, false) {
        OutlinedTextField(q, { q = it; web = null; msg = null }, Modifier.fillMaxWidth(), placeholder = { Text("Étel keresése") }, leadingIcon = { Icon(Icons.Rounded.Search, null) }, singleLine = true, shape = MaterialTheme.shapes.medium, trailingIcon = {
            IconButton({
                val o = GmsBarcodeScannerOptions.Builder().setBarcodeFormats(Barcode.FORMAT_EAN_13, Barcode.FORMAT_EAN_8, Barcode.FORMAT_UPC_A, Barcode.FORMAT_UPC_E).enableAutoZoom().build()
                GmsBarcodeScanning.getClient(ctx, o).startScan().addOnSuccessListener { b ->
                    val code = b.rawValue ?: return@addOnSuccessListener
                    scope.launch { val own = repo.dao.foodByBarcode(code); if (own != null) sel = Triple(own, null, own.data()) else off { listOfNotNull(Off.barcode(code)) } }
                }.addOnFailureListener { msg = "A vonalkód-olvasó nem indult el. Az első használathoz internet kell." }
            }) { Icon(Icons.Rounded.QrCodeScanner, "Vonalkód beolvasása") }
        })
        if (busy) LinearProgressIndicator(Modifier.fillMaxWidth())
        msg?.let { Muted(it) }
        LazyColumn(Modifier.fillMaxHeight(0.75f)) {
            if (q.isBlank() && web == null && templates.isNotEmpty()) {
                item { Text("Étkezés-sablonok", style = MaterialTheme.typography.titleSmall) }
                item { ChipFlow(templates.map { it to it.first.code }, { false }) { onTemplate(it.second) } }
            }
            web?.let { w -> items(w) { f -> ListRow(f.name, "${num(f.kcal_100g, 0)} kcal, ${num(f.protein_100g)} g fehérje / 100 g", trailing = { Muted("OFF") }) { sel = Triple(f, null, f.data()) } }; item { Muted("Forrás: Open Food Facts (ODbL)") }; return@LazyColumn }
            if (recipes) items(rs.filter { fold(q) in fold(it.name) }, { it.id }) { r -> val f = recipeFood(r, ri, byId); ListRow(r.name, "recept · ${num(f.kcal ?: 0.0, 0)} kcal / 100 g") { sel = Triple(null, r, f) } }
            items(hits, { it.id }) { f -> ListRow(f.name, "${num(f.kcal_100g, 0)} kcal, ${num(f.protein_100g)} g fehérje / 100 g", trailing = if (f.favorite != 0) ({ Icon(Icons.Rounded.Star, "Kedvenc", tint = LocalData.current.warn) }) else null) { sel = Triple(f, null, f.data()) } }
            if (q.length >= 3) item { TextButton({ off { Off.search(q) } }, enabled = !busy) { Icon(Icons.Rounded.Public, null); Text(" Keresés az Open Food Factsben") } }
        }
    }
}

@Composable
fun FoodsScreen() {
    val repo = repo(); val nav = LocalNav.current; val scope = rememberCoroutineScope()
    val stored by repo.dao.foods().collectAsStateWithLifecycle(emptyList()); val foods = remember(stored) { stored.filter { it.category != GUESS } }
    var q by remember { mutableStateOf("") }; var cat by remember { mutableStateOf<String?>(null) }
    val w = fold(q)
    Screen("Ételek", actions = { IconButton({ nav.navigate("food_edit/new") }) { Icon(Icons.Rounded.Add, "Saját étel") } }) {
        item { OutlinedTextField(q, { q = it }, Modifier.fillMaxWidth(), placeholder = { Text("Keresés") }, leadingIcon = { Icon(Icons.Rounded.Search, null) }, singleLine = true, shape = MaterialTheme.shapes.medium) }
        item { ChipRow(listOf<Pair<String?, String>>("★" to "Kedvencek", "CUSTOM" to "Sajátok") + foods.map { it.category }.distinct().sorted().map { it to it.replaceFirstChar { c -> c.uppercase() } }, { cat == it }) { cat = if (cat == it) null else it } }
        item { Muted("A menügenerátor a bepipált ételekből válogat, és a csillagozottakat részesíti előnyben.") }
        items(foods.filter { (w.isEmpty() || w in fold(it.name)) && (cat == null || (cat == "★" && it.favorite != 0) || (cat == "CUSTOM" && it.source != "SEED") || it.category == cat) }, { it.id }) { f ->
            ListRow(f.name, "${num(f.kcal_100g, 0)} kcal · F ${num(f.protein_100g)} · Sz ${num(f.carbs_100g)} · Zs ${num(f.fat_100g)}", { Checkbox(f.allowed != 0, { scope.launch { repo.save(f.copy(allowed = if (it) 1 else 0)) } }) },
                { IconButton({ scope.launch { repo.save(f.copy(favorite = 1 - f.favorite)) } }) { Icon(if (f.favorite != 0) Icons.Rounded.Star else Icons.Rounded.StarBorder, "Kedvenc") } }) { nav.navigate("food_edit/${f.id}") }
        }
    }
}

@Composable
fun FoodEditScreen(id: String) {
    val repo = repo(); val nav = LocalNav.current; val scope = rememberCoroutineScope(); val snack = LocalSnack.current
    val foods by repo.dao.foods().collectAsStateWithLifecycle(null)
    val all = foods ?: return
    val f = remember { all.firstOrNull { it.id == id } ?: Food(source = "CUSTOM", category = "bolti termék", default_portion_g = 100.0, allowed = 1) }
    var name by remember { mutableStateOf(f.name) }; var cat by remember { mutableStateOf(f.category) }; var label by remember { mutableStateOf(f.portion_label.orEmpty()) }; var ask by remember { mutableStateOf(false) }
    val v = remember { mutableStateListOf(*listOf(f.kcal_100g, f.protein_100g, f.carbs_100g, f.fat_100g, f.fiber_100g, f.salt_100g, f.default_portion_g).map { if (id == "new" && it == 0.0) "" else num(it, 2).replace(" ", "") }.toTypedArray()) }
    Screen(if (id == "new") "Saját étel" else "Étel", actions = { if (id != "new") IconButton({ ask = true }) { Icon(Icons.Rounded.Delete, "Törlés") } }) {
        item { Tile { TextIn(name, "Név") { name = it }; ChipFlow(all.map { it.category }.distinct().sorted().map { it to it }, { it == cat }) { cat = it } } }
        item { Tile(title = "100 grammban") { listOf("Kalória" to "kcal", "Fehérje" to "g", "Szénhidrát" to "g", "Zsír" to "g", "Rost" to "g", "Só" to "g").chunked(2).forEachIndexed { r, p -> Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) { p.forEachIndexed { c, (l, u) -> NumField(v[r * 2 + c], l, Modifier.weight(1f), u, true) { v[r * 2 + c] = it } } } } } }
        item { Tile(title = "Szokásos adag") { Fields({ m -> NumField(v[6], "Tömeg", m, "g", true) { v[6] = it } }, { m -> TextIn(label, "Megnevezés (1 szelet)", m) { label = it } }) } }
        item { BigButton("Mentés") {
            val n = v.map { it.dbl() ?: 0.0 }
            if (name.isBlank() || v[0].dbl() == null) snack("A név és a kalória kötelező.")
            else if (n[1] + n[2] + n[3] > 105) snack("A fehérje, szénhidrát és zsír együtt nem lehet több 100 grammnál.")
            else scope.launch { repo.save(f.copy(name = name.trim(), category = cat, kcal_100g = n[0], protein_100g = n[1], carbs_100g = n[2], fat_100g = n[3], fiber_100g = n[4], salt_100g = n[5], default_portion_g = n[6].takeIf { it > 0 } ?: 100.0, portion_label = label.trim().ifEmpty { null })); nav.popBackStack() }
        } }
    }
    if (ask) Confirm("Törlöd az ételt?", "A korábbi naplóbejegyzésekből is eltűnik.", "Törlés", { ask = false }) { scope.launch { repo.delete(f); nav.popBackStack() } }
}

/** Receptek és étkezés-sablonok közös listája. */
@Composable
fun RecipesScreen(meals: Boolean) {
    val repo = repo(); val nav = LocalNav.current
    val foods by repo.dao.foods().collectAsStateWithLifecycle(emptyList()); val byId = remember(foods) { foods.associateBy { it.id } }
    val rs by repo.dao.recipes().collectAsStateWithLifecycle(emptyList()); val ri by repo.dao.recipeItems().collectAsStateWithLifecycle(emptyList())
    val ms by repo.dao.mealTemplates().collectAsStateWithLifecycle(emptyList()); val mi by repo.dao.mealTemplateItems().collectAsStateWithLifecycle(emptyList())
    val k = if (meals) "meal" else "recipe"
    Screen(if (meals) "Étkezés-sablonok" else "Receptek", actions = { IconButton({ nav.navigate("mix/$k/new") }) { Icon(Icons.Rounded.Add, "Új") } }) {
        if (meals) items(ms, { it.id }) { m -> val t = Nutrition.total(mi.filter { it.meal_template_id == m.id }.mapNotNull { i -> byId[i.food_id]?.let { FoodAmount(it.data(), i.grams) } }); Tile(title = "${m.code} · ${m.name}", onClick = { nav.navigate("mix/$k/${m.id}") }) { Muted("${num(t.kcal, 0)} kcal · ${num(t.protein, 0)} g fehérje"); Muted(mi.filter { it.meal_template_id == m.id }.joinToString(", ") { "${g(it.grams)} g ${byId[it.food_id]?.name?.lowercase() ?: "?"}" }) } }
        else { if (rs.isEmpty()) item { Empty(Icons.Rounded.MenuBook, "Még nincs recepted", "Add meg a hozzávalókat grammal, és egy adag makróit kiszámoljuk.", "Új recept") { nav.navigate("mix/$k/new") } }
            items(rs, { it.id }) { r -> val its = ri.filter { it.recipe_id == r.id }; val t = Nutrition.total(its.mapNotNull { i -> byId[i.food_id]?.let { FoodAmount(it.data(), i.grams / max(1.0, r.servings)) } }); Tile(title = r.name, onClick = { nav.navigate("mix/$k/${r.id}") }) { Muted("1 adag (${num(its.sumOf { it.grams } / max(1.0, r.servings), 0)} g): ${num(t.kcal, 0)} kcal · ${num(t.protein, 0)} g fehérje") } } }
    }
}

@Composable
fun MixEditScreen(meals: Boolean, id: String) {
    val repo = repo(); val nav = LocalNav.current; val scope = rememberCoroutineScope(); val snack = LocalSnack.current
    val foods by repo.dao.foods().collectAsStateWithLifecycle(null); val rs by repo.dao.recipes().collectAsStateWithLifecycle(null); val ri by repo.dao.recipeItems().collectAsStateWithLifecycle(null)
    val ms by repo.dao.mealTemplates().collectAsStateWithLifecycle(null); val mi by repo.dao.mealTemplateItems().collectAsStateWithLifecycle(null)
    if (foods == null || rs == null || ri == null || ms == null || mi == null) return
    val byId = foods!!.associateBy { it.id }
    val r0 = remember { rs!!.firstOrNull { it.id == id } }; val m0 = remember { ms!!.firstOrNull { it.id == id } }
    val its = remember { mutableStateListOf<Triple<String, String, Double>>().apply { if (meals) mi!!.filter { it.meal_template_id == id }.forEach { add(Triple(it.id, it.food_id, it.grams)) } else ri!!.filter { it.recipe_id == id }.forEach { add(Triple(it.id, it.food_id, it.grams)) } } }
    var name by remember { mutableStateOf(m0?.name ?: r0?.name.orEmpty()) }; var code by remember { mutableStateOf(m0?.code.orEmpty()) }; var serv by remember { mutableStateOf(num(r0?.servings ?: 1.0)) }; var note by remember { mutableStateOf(r0?.note.orEmpty()) }
    var pick by remember { mutableStateOf(false) }; var ed by remember { mutableStateOf<Int?>(null) }; var ask by remember { mutableStateOf(false) }
    val per = if (meals) 1.0 else max(1.0, serv.dbl() ?: 1.0)
    val t = Nutrition.total(its.mapNotNull { (_, f, gr) -> byId[f]?.let { FoodAmount(it.data(), gr / per) } })
    Screen(if (meals) "Étkezés-sablon" else "Recept", actions = { if (id != "new") IconButton({ ask = true }) { Icon(Icons.Rounded.Delete, "Törlés") } }) {
        item { Tile { TextIn(name, "Név") { name = it }; if (meals) TextIn(code, "Rövid kód") { code = it } else NumField(serv, "Hány adag", Modifier.fillMaxWidth(), null, true) { serv = it } } }
        item { Tile(title = if (meals) "Összesen" else "Egy adagban") { StatGrid(listOf(num(t.kcal, 0) to "kcal", "${num(t.protein, 0)} g" to "fehérje", "${num(t.carbs, 0)} g" to "szénhidrát", "${num(t.fat, 0)} g" to "zsír"), 4) } }
        item { Tile(title = "Hozzávalók") { its.forEachIndexed { i, (_, f, gr) -> ListRow(byId[f]?.name ?: "Törölt étel", "${g(gr)} g") { ed = i } }; TextButton({ pick = true }) { Icon(Icons.Rounded.Add, null); Text(" Hozzávaló") } } }
        if (!meals) item { Tile { TextIn(note, "Elkészítés", lines = 4) { note = it } } }
        item { BigButton("Mentés") {
            if (name.isBlank() || its.isEmpty()) { snack("Adj meg nevet és legalább egy hozzávalót."); return@BigButton }
            scope.launch {
                val head: Row = if (meals) (m0 ?: MealTemplate(slot = slots().last().first)).copy(name = name.trim(), code = code.trim().ifEmpty { name.trim().take(3) }) else (r0 ?: Recipe()).copy(name = name.trim(), servings = per, note = note)
                val keep = its.map { it.first }.toSet()
                repo.save(head, *its.map { (i, f, gr) -> if (meals) MealTemplateItem(i, head.id, f, gr) else RecipeItem(i, head.id, f, gr) }.toTypedArray())
                repo.delete(*(if (meals) mi!!.filter { it.meal_template_id == id && it.id !in keep } else ri!!.filter { it.recipe_id == id && it.id !in keep }).toTypedArray())
                nav.popBackStack()
            }
        } }
    }
    if (pick) FoodPicker({ pick = false }, recipes = false) { f, _, gr -> its += Triple(java.util.UUID.randomUUID().toString(), f!!.id, gr); pick = false }
    ed?.let { i -> byId[its[i].second]?.let { f -> GramSheet(f.data(), its[i].third, { ed = null }, { ed = null; its.removeAt(i) }) { x -> its[i] = its[i].copy(third = x); ed = null } } ?: run { its.removeAt(i); ed = null } }
    if (ask) Confirm("Törlöd?", "A korábbi napló megmarad${if (meals) "" else ", de a recept makrói kiesnek belőle"}.", "Törlés", { ask = false }) { scope.launch { repo.delete(*listOfNotNull(m0, r0).toTypedArray()); nav.popBackStack() } }
}

/** Heti menü: generálás, étel cseréje, bevásárlólista. */
@Composable
fun MenuScreen() {
    val repo = repo(); val scope = rememberCoroutineScope(); val snack = LocalSnack.current; val ctx = LocalContext.current
    var start by remember { mutableStateOf(today()) }; var tab by remember { mutableIntStateOf(0) }; var busy by remember { mutableStateOf(false) }
    val end = addDays(start, 6)
    val meals by remember(start) { repo.dao.plannedMeals(start, end) }.collectAsStateWithLifecycle(emptyList()); val foods by repo.dao.foods().collectAsStateWithLifecycle(emptyList())
    val goal by repo.dao.goal().collectAsStateWithLifecycle(null); val days by remember(start) { repo.dao.planDays(start, end) }.collectAsStateWithLifecycle(emptyList())
    val byId = remember(foods) { foods.associateBy { it.id } }
    var swap by remember { mutableStateOf<PlannedMeal?>(null) }
    fun target(d: String) = goal?.let { if (days.firstOrNull { it.date == d }?.type in setOf("RUN", "WORKOUT")) it.kcal_train else it.kcal_rest } ?: 2200
    fun gen(ds: List<String>) = scope.launch {
        busy = true
        val ok = withContext(Dispatchers.Default) {
            val data = foods.map { it.data() }
            ds.count { d ->
                val m = Nutrition.generateDay(data, target(d).toDouble(), (goal?.protein_g ?: 150).toDouble(), System.nanoTime() / 1000 % 1_000_000) ?: return@count false
                repo.delete(*meals.filter { it.date == d }.toTypedArray())
                repo.save(*m.items.map { PlannedMeal(date = d, slot = it.slot, food_id = it.foodId, grams = it.grams) }.toTypedArray()); true
            }
        }
        busy = false
        if (ok < ds.size) snack("Az engedélyezett ételekből nem jött ki a cél. Pipálj be többet az Ételek képernyőn.")
    }
    Screen("Heti menü") {
        item { ChipRow(listOf(0 to "Menü", 1 to "Bevásárlólista"), { tab == it }) { tab = it } }
        if (tab == 0) {
            item { BigButton(if (busy) "Számolás…" else if (meals.isEmpty()) "Heti menü készítése" else "Új menü a hétre", icon = Icons.Rounded.AutoAwesome, enabled = !busy && foods.isNotEmpty(), tonal = meals.isNotEmpty()) { gen((0..6).map { addDays(start, it) }) } }
            if (meals.isEmpty()) item { Muted("Az engedélyezett ételeidből, a napi kalória- és fehérjecélodhoz ±5%-on belül.") }
            items((0..6).map { addDays(start, it) }) { d ->
                val ms = meals.filter { it.date == d }
                if (ms.isNotEmpty()) Tile(title = relDate(d).replaceFirstChar { it.uppercase() }, trailing = { IconButton({ gen(listOf(d)) }, enabled = !busy) { Icon(Icons.Rounded.Refresh, "Másik menü erre a napra") } }) {
                    val t = Nutrition.total(ms.mapNotNull { m -> byId[m.food_id]?.let { FoodAmount(it.data(), m.grams) } })
                    Muted("${num(t.kcal, 0)} / ${target(d)} kcal · ${num(t.protein, 0)} / ${goal?.protein_g} g fehérje")
                    slots(ms.map { it.slot }).forEach { (s, l) -> val xs = ms.filter { it.slot == s }; if (xs.isNotEmpty()) { Text(l, Modifier.padding(top = 6.dp), style = MaterialTheme.typography.titleSmall); xs.forEach { m -> ListRow(byId[m.food_id]?.name ?: "–", trailing = { Muted("${g(m.grams)} g") }) { swap = m } } } }
                }
            }
        } else {
            val list = Nutrition.shopping(meals.mapNotNull { m -> byId[m.food_id]?.let { FoodAmount(it.data(), m.grams) } })
            if (list.isEmpty()) { item { Empty(Icons.Rounded.ShoppingCart, "Üres a lista", "Előbb készíts heti menüt.") }; return@Screen }
            item { BigButton("Lista megosztása", icon = Icons.Rounded.Share, tonal = true) { ctx.startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, list.joinToString("\n") { "${it.name}: ${num(it.grams, 0)} g" }), "Bevásárlólista")) } }
            list.groupBy { it.category }.forEach { (c, xs) -> item(c) { Tile(title = c.replaceFirstChar { it.uppercase() }) { xs.forEach { x ->
                var done by androidx.compose.runtime.saveable.rememberSaveable(start, x.name) { mutableStateOf(false) }
                ListRow(x.name, leading = { Checkbox(done, { done = it }) }, trailing = { Text(if (x.grams >= 1000) "${num(x.grams / 1000, 2)} kg" else "${num(x.grams, 0)} g", textDecoration = if (done) TextDecoration.LineThrough else null) }) { done = !done }
            } } } }
        }
    }
    swap?.let { m -> SwapFood(m, byId[m.food_id], foods, { swap = null }) { f, gr -> scope.launch { repo.save(m.copy(food_id = f.id, grams = gr)); swap = null } } }
}

/** Csere azonos szerepű ételre, a kalóriához igazított mennyiséggel. */
@Composable
private fun SwapFood(m: PlannedMeal, old: Food?, foods: List<Food>, onDismiss: () -> Unit, onOk: (Food, Double) -> Unit) = Sheet(onDismiss, false) {
    val role = old?.let { Nutrition.role(it.data()) }
    val kcal = (old?.kcal_100g ?: 0.0) * m.grams / 100
    val xs = remember(foods, m) { foods.filter { it.id != m.food_id && it.allowed != 0 && Nutrition.role(it.data()) == role && it.kcal_100g > 0 }.sortedBy { f -> kotlin.math.abs(f.protein_100g / f.kcal_100g - (old?.let { it.protein_100g / max(1.0, it.kcal_100g) } ?: 0.0)) - f.favorite }.take(40) }
    Text("${old?.name ?: "Étel"} cseréje", style = MaterialTheme.typography.titleLarge); Muted("Ugyanannyi kalóriára számolva, a hasonló fehérjetartalmúak elöl.")
    LazyColumn(Modifier.fillMaxHeight(0.7f)) { items(xs, { it.id }) { f -> val gr = (max(1, rint(kcal / f.kcal_100g * 20)) * 5).toDouble().coerceAtMost(600.0); ListRow(f.name, "${num(f.protein_100g * gr / 100, 0)} g fehérje", trailing = { Text("${g(gr)} g") }) { onOk(f, gr) } } }
}

@Composable
fun FoodStatsScreen() {
    val repo = repo(); val d = LocalData.current; val nav = LocalNav.current
    val logs by remember { repo.dao.foodLogs(addDays(today(), -29)) }.collectAsStateWithLifecycle(emptyList()); val daily by repo.dao.daily().collectAsStateWithLifecycle(emptyList()); val goal by repo.dao.goal().collectAsStateWithLifecycle(null)
    val look = rememberLookup(); var n by androidx.compose.runtime.saveable.rememberSaveable { mutableIntStateOf(7) }
    Screen("Étrend-statisztika") {
        item { ChipRow(listOf(7 to "7 nap", 30 to "30 nap"), { n == it }) { n = it } }
        val ds = (n - 1 downTo 0).map { addDays(today(), -it) }
        val t = ds.associateWith { x -> Nutrition.total(logs.filter { it.date == x }.mapNotNull(look)) }
        val last = ds.map { t.getValue(it) }.filter { it.kcal > 0 }
        if (last.isNotEmpty()) item { Tile(title = "Az utóbbi $n nap átlaga") { StatGrid(listOf(num(last.map { it.kcal }.average(), 0) to "kcal", "${num(last.map { it.protein }.average(), 0)} g" to "fehérje", "${num(last.map { it.carbs }.average(), 0)} g" to "szénhidrát", "${num(last.map { it.fat }.average(), 0)} g" to "zsír"), 4); Muted("${last.size} naplózott nap alapján.") } }
        item {
            val fs by produceState<List<Finding>>(emptyList(), logs, daily, goal, LocalConfig.current) { value = repo.foodWeek(today()) }
            if (fs.isNotEmpty()) Tile(title = "Coach") { Findings(fs) }
        }
        item { Tile(title = "Napi kalória a célhoz képest") { BarChart(ds.map { huDate(it) to t.getValue(it).kcal }, fmt = { num(it, 0) }, ref = goal?.let { Ref("cél", (it.kcal_train + it.kcal_rest) / 2.0) }) } }
        item { Tile(title = "Napi fehérje") { BarChart(ds.map { huDate(it) to t.getValue(it).protein }, fmt = { num(it, 0) }, color = d.orange, ref = goal?.let { Ref("cél", it.protein_g.toDouble()) }) } }
        item { WeightTile(daily.mapNotNull { x -> x.weight_kg?.takeIf { it > 0 }?.let { x.date to it } }, goal) }
    }
}
