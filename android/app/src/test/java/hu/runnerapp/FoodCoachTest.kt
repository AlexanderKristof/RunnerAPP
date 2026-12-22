package hu.runnerapp

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import com.github.takahirom.roborazzi.captureScreenRoboImage
import hu.runnerapp.core.*
import kotlinx.serialization.json.*
import hu.runnerapp.data.*
import hu.runnerapp.ui.*
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@OptIn(com.github.takahirom.roborazzi.ExperimentalRoborazziApi::class)
class FoodCoachTest {
    @get:Rule val rule = createComposeRule()
    private fun shot(name: String) { rule.waitForIdle(); captureScreenRoboImage("$shots/$name.png") }
    private fun wait(text: String) = rule.waitUntil(30000) { rule.onAllNodesWithText(text, substring = true).fetchSemanticsNodes().isNotEmpty() }
    private fun open(route: String) = rule.setContent { CompositionLocalProvider(LocalMapStub provides true) { Root(route, false) } }
    private fun lastRun() = runBlocking { testApp.repo.dao.runs().first().first() }

    private fun all() = runBlocking { Demo.onboard(testApp); Demo.runs(testApp); Demo.workouts(testApp); Demo.daily(testApp); testApp.repo.generateWeek() }

    @Test @Config(qualifiers = "w412dp-h2300dp-xhdpi") fun `ma`() { all(); open("today"); wait("Ez a hét"); wait("Napi tanács"); shot("today") }
    @Test @Config(qualifiers = "w412dp-h2600dp-xhdpi") fun `coach fulek`() {
        all(); open("coach"); wait("Terhelési arány"); wait("Jelentések"); shot("coach0")
        for ((i, t) in listOf("Állóképesség" to "Aerob hatékonyság", "Gyorsaság" to "Tempózónáid", "Erő" to "Heti volumen", "Fogyás" to "Súlytrend").withIndex()) { rule.onAllNodesWithText(t.first)[0].performClick(); wait(t.second); shot("coach${i + 1}") }
    }
    @Test @Config(qualifiers = "w412dp-h2300dp-xhdpi") fun `heti jelentes`() { all(); runBlocking { testApp.repo.periodReport("WEEK", today()) }; open("report/${uid("report", "WEEK:${today()}")}"); wait("Terhelés"); shot("week") }
    @Test @Config(qualifiers = "w412dp-h1900dp-xhdpi") fun `etrend`() { all(); open("food"); wait("Reggeli"); wait("Miből jött"); shot("food") }
    @Test @Config(qualifiers = "w412dp-h2000dp-xhdpi") fun `etrend statisztika`() { all(); open("food_stats"); wait("Súlytrend"); shot("food_stats") }
    @Test @Config(qualifiers = "w412dp-h1700dp-xhdpi") fun `napi adatok`() { all(); open("daily"); wait("Alvás"); shot("daily") }
    @Test @Config(qualifiers = "w412dp-h1900dp-xhdpi") fun `sablon naplozasa`() {
        all(); open("food"); wait("Reggeli")
        rule.onNodeWithContentDescription("Vacsora: étel hozzáadása").performClick(); wait("Étkezés-sablonok"); shot("picker")
        rule.onAllNodesWithText("V1")[0].performClick()
        rule.waitUntil(10000) { runBlocking { testApp.repo.dao.foodLogs(today()).first().count { it.slot == "dinner" } == 3 } }
    }
    @Test @Config(qualifiers = "w412dp-h1700dp-xhdpi") fun `menu es bevasarlolista`() {
        all(); open("menu"); wait("Heti menü készítése"); rule.waitUntil(10000) { runCatching { rule.onNodeWithText("Heti menü készítése").assertIsEnabled() }.isSuccess }
        rule.onNodeWithText("Heti menü készítése").performClick()
        rule.waitUntil(60000) { runBlocking { testApp.repo.dao.plannedMeals(today(), addDays(today(), 6)).first().map { it.date }.distinct().size == 7 } }
        wait("Új menü a hétre"); shot("menu")
        runBlocking {
            val g = testApp.repo.dao.goal().first()!!; val foods = testApp.repo.dao.foods().first().associateBy { it.id }
            testApp.repo.dao.plannedMeals(today(), addDays(today(), 6)).first().groupBy { it.date }.values.forEach { ms -> val t = Nutrition.total(ms.map { FoodAmount(foods.getValue(it.food_id).data(), it.grams) }); assertEquals(g.protein_g.toDouble(), t.protein, g.protein_g * 0.051); assertTrue(t.kcal in g.kcal_rest * 0.949..g.kcal_train * 1.051) }
        }
        rule.onNodeWithText("Bevásárlólista").performClick(); wait("Lista megosztása"); shot("shop")
    }
    @Test @Config(qualifiers = "w412dp-h1300dp-xhdpi") fun `recept`() {
        all()
        runBlocking { val f = testApp.repo.dao.foods().first(); val r = Recipe(name = "Csirkés rizs", servings = 2.0); testApp.repo.save(r, RecipeItem(recipe_id = r.id, food_id = f.first { it.name == "Csirkemell filé, nyers" }.id, grams = 400.0), RecipeItem(recipe_id = r.id, food_id = f.first { it.name == "Fehér rizs, nyers" }.id, grams = 160.0)) }
        val id = runBlocking { testApp.repo.dao.recipes().first().first().id }
        open("mix/recipe/$id"); wait("Egy adagban"); wait("Csirkemell"); shot("recipe")
    }

    @Test fun `open food facts termek`() {
        val f = Off.parse(Json.parseToJsonElement("""{"code":"599","product_name":"Skyr","brands":"Milbona, Lidl","nutriments":{"energy-kcal_100g":62,"proteins_100g":"11.0","carbohydrates_100g":3.9,"fat_100g":0.2},"serving_quantity":"150"}""").jsonObject)!!
        assertEquals("Skyr (Milbona)", f.name); assertEquals(11.0, f.protein_100g, 0.0); assertEquals(150.0, f.default_portion_g, 0.0); assertEquals("599", f.barcode)
        assertEquals(100.0, Off.parse(Json.parseToJsonElement("""{"product_name":"X","nutriments":{"energy_100g":418.4}}""").jsonObject)!!.kcal_100g, 0.1)
        assertNull(Off.parse(Json.parseToJsonElement("""{"product_name":"X","nutriments":{}}""").jsonObject))
    }

    @Test fun `az ai nem kap utvonalat`() = runBlocking {
        all()
        val r = testApp.repo.dao.runs().first().first()
        val p = testApp.repo.runView(r.id)!!.points[50]
        val rep = testApp.repo.dao.report(uid("report", "RUN:${r.id}")).first()!!
        for (c in listOf(Ai.report(rep), Ai.overview(testApp.repo.snapshot(), testApp.repo.periodReport("MONTH", today())))) {
            val b = Ai.body("m", c, listOf(Turn(true, "?"), Turn(false, "a"), Turn(true, "b"))).toString()
            assertFalse(b.contains("\"lat") || b.contains("\"lon") || b.contains(p.lat.toString()) || b.contains(p.lat.toString().take(6)))
            assertTrue(b.length in 500..60000)
        }
    }

    @Test fun `ai valasz es hibak`() {
        assertEquals("Szia", Ai.answer(200, """{"stop_reason":"end_turn","content":[{"type":"thinking","thinking":""},{"type":"text","text":"Szia"}]}"""))
        assertTrue(runCatching { Ai.answer(401, "") }.exceptionOrNull()!!.message!!.contains("API-kulcs"))
        assertTrue(runCatching { Ai.answer(200, """{"stop_reason":"refusal","content":[]}""") }.isFailure)
    }
}
