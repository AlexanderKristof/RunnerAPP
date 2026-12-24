package hu.runnerapp.data

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import hu.runnerapp.core.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext

const val VOICE = "voice"
const val MANUAL = "manual"
/** Az értelmező által becsült, el nem mentett étel: a napló használja, de a választóban nem látszik. */ const val GUESS = "becslés"

/** Egy sor a megerősítő képernyőn. food: null, ha a szöveget nem tudtuk ételként értelmezni. */
data class MealLine(
    val key: Int, val said: String, val name: String, val food: Food?, val grams: Double, val amount: String, val slot: String, val guessAmount: Boolean = false, val guessFood: Boolean = false,
    /** Új, becsült tápértékű étel. */ val made: Boolean = false, /** Az új étel kerüljön az ételeim közé. */ val keep: Boolean = false, val recipe: Recipe? = null, val usual: Boolean = false, /** A felhasználó mást választott: ezt megjegyezzük. */ val taught: Boolean = false,
)

/** A mondatból készült, még el nem mentett étkezés. Semmi nem kerül a naplóba a save() hívásáig. */
class MealDraft(private val repo: Repo, date: String, private val slot: String) {
    val lines = mutableStateListOf<MealLine>()
    var date by mutableStateOf(date); private set
    var text by mutableStateOf(""); private set
    private val start = date
    private var next = 0

    suspend fun read(said: String, minute: Int = java.time.LocalTime.now().let { it.hour * 60 + it.minute }) {
        val foods = repo.dao.foods().first(); val byId = foods.associateBy { it.id }; val logs = repo.dao.foodLogs(addDays(today(), -60)).first(); val used = logs.groupingBy { it.food_id }.eachCount(); val learned = repo.mealWords()
        val m = withContext(Dispatchers.Default) { MealTalk.parse(said, foods.filter { it.category != GUESS }.map { MealFood(it.id, it.name, it.default_portion_g, it.portion_label, it.category, used[it.id] ?: 0, it.source != "SEED") }, learned) }
        text = said.trim(); date = if (m.day != 0) addDays(today(), m.day) else start; lines.clear()
        val base = slot.ifEmpty { if (date == today()) slotAt(minute) else "extra" }
        for ((s, words) in m.usual) { val sl = s.ifEmpty { base }; val u = repo.usualMeal(sl, date)
            if (u.isEmpty()) lines += MealLine(next++, words, words, null, 0.0, "", sl) else u.forEach { l -> byId[l.food_id]?.let { f -> lines += MealLine(next++, words, f.name, f, l.grams, "", sl, usual = true) } } }
        for (p in m.parts) { val sl = p.slot ?: base; val f = p.food?.let(byId::get)
            lines += when { p.unclear -> MealLine(next++, p.said, p.name, null, 0.0, "", sl); f != null -> MealLine(next++, p.said, p.name, f, p.grams, p.amount, sl, p.guessAmount, p.guessFood); else -> MealLine(next++, p.said, p.name, estimate(p.name, foods), p.grams, p.amount, sl, true, true, made = true) } }
    }

    fun put(l: MealLine) { val i = lines.indexOfFirst { it.key == l.key }; if (i >= 0) lines[i] = l else lines += l.copy(key = next++) }
    fun drop(l: MealLine) { lines.removeAll { it.key == l.key } }
    fun pick(l: MealLine, f: Food?, r: Recipe?, grams: Double) = put(l.copy(food = f, recipe = r, grams = grams, amount = "", guessAmount = false, guessFood = false, made = false, taught = f != null && l.key >= 0))

    /** Ami még nem étel: mentéskor ezekre külön rákérdezünk. */ val unclear get() = lines.filter { it.food == null && it.recipe == null }
    val ready get() = lines.filter { (it.food != null || it.recipe != null) && it.grams > 0 }

    /** Mentés ugyanabba a naplóba, ahová a kézi bevitel kerül; visszaadja a mentett sorokat. */
    suspend fun save(): List<FoodLog> {
        val ls = ready; if (ls.isEmpty()) return emptyList()
        val known = repo.dao.foods().first().map { it.id }.toSet()
        val foods = ls.mapNotNull { l -> l.food?.takeIf { l.made || it.id !in known }?.let { if (l.made) it.copy(category = if (l.keep) "bolti termék" else GUESS) else it } }.distinctBy { it.id }
        val logs = ls.map { FoodLog(date = date, slot = it.slot, food_id = it.food?.id, recipe_id = it.recipe?.id, grams = it.grams, source = VOICE, said = text) }
        repo.save(*foods.toTypedArray(), *logs.toTypedArray())
        ls.filter { it.taught || it.made && it.keep }.takeIf { it.isNotEmpty() }?.let { t -> repo.setSetting(WORDS, repo.mealWords() + t.flatMap { l -> MealTalk.forms(l.name).map { w -> w to l.food!!.id } }) }
        lines.clear(); text = ""
        return logs
    }
}

private const val WORDS = "s:meal_words"
/** A javításaidból tanult ételnevek. */
suspend fun Repo.mealWords(): Map<String, String> = (setting(WORDS) as? Map<*, *>)?.entries?.associate { it.key.toString() to it.value.toString() }.orEmpty()

/** Az ismeretlen étel közelítése: a kész ételek középértéke 100 grammonként. Mindig becslésként jelenik meg. */
fun estimate(name: String, foods: List<Food>): Food {
    val ready = foods.filter { it.source == "SEED" && it.category in setOf("magyar étel", "gyorsétterem") }
    fun mid(f: (Food) -> Double) = ready.map(f).sorted().let { if (it.isEmpty()) 0.0 else it[it.size / 2] }
    return Food(name = MealTalk.plain(name).replaceFirstChar { it.uppercase() }, category = GUESS, source = "CUSTOM", kcal_100g = mid { it.kcal_100g }, protein_100g = mid { it.protein_100g }, carbs_100g = mid { it.carbs_100g }, fat_100g = mid { it.fat_100g }, default_portion_g = 100.0, allowed = 0)
}

/** Melyik étkezés ideje van most. */
fun slotAt(minute: Int): String = when { minute < 4 * 60 -> "extra"; minute < 10 * 60 -> "breakfast"; minute < 11 * 60 + 30 -> "snack1"; minute < 15 * 60 -> "lunch"; minute < 17 * 60 + 30 -> "snack2"; minute < 22 * 60 -> "dinner"; else -> "extra" }

/** A szokásos étkezés: az utóbbi 30 napban a leggyakoribb összeállítás; ha mind más, a legutóbbi. */
suspend fun Repo.usualMeal(slot: String, date: String): List<FoodLog> = dao.foodLogs(addDays(date, -30)).first().filter { it.slot == slot && it.date < date && it.food_id != null }.groupBy { it.date }.values
    .groupBy { d -> d.map { it.food_id }.toSet() }.values.maxWithOrNull(compareBy({ it.size }, { g -> g.maxOf { it[0].date } }))?.maxByOrNull { it[0].date }.orEmpty()
