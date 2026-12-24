package hu.runnerapp.ui

import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.core.spring
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.ui.graphics.Color
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.DirectionsRun
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation.navArgument
import androidx.navigation.NavGraph.Companion.findStartDestination
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController

private val TABS = listOf(Triple("today", "Ma", Icons.Rounded.WbSunny), Triple("train", "Edzés", Icons.Rounded.FitnessCenter), Triple("runs", "Futás", Icons.AutoMirrored.Rounded.DirectionsRun),
    Triple("coach", "Coach", Icons.Rounded.Insights), Triple("food", "Étrend", Icons.Rounded.Restaurant))

@Composable
fun Root(start: String = "today", goto: MutableState<String?> = remember { mutableStateOf(null) }) {
    val app = app()
    val p by app.settings.flow.collectAsStateWithLifecycle()
    AppTheme(p.theme, p.scheme) {
        Surface(color = MaterialTheme.colorScheme.surface) {
            if (!p.onboarded) Onboarding {} else Main(start, goto)
        }
    }
}

@Composable
private fun Main(start: String, goto: MutableState<String?>) {
    val app = app(); val nav = rememberNavController()
    fun go(r: String) = nav.navigate(r) { popUpTo(nav.graph.findStartDestination().id) { saveState = true }; launchSingleTop = true; restoreState = true }
    var note by remember { mutableStateOf<Note?>(null) }
    val entry by nav.currentBackStackEntryAsState()
    val route = entry?.destination?.route
    LaunchedEffect(goto.value, route) { if (route != null) goto.value?.let { g ->
        goto.value = null
        val to = if (g == "runtoday") { app.askRun.value = true; "today" } else g
        if (route != to) if (TABS.any { it.first == to }) go(to) else nav.navigate(to) { launchSingleTop = true }
    } }
    val repo = app.repo
    val config by repo.config.collectAsStateWithLifecycle()
    LaunchedEffect(repo) { repo.dao.overrides().collect { repo.applyConfig(it) } } // szinkronnal érkezett módosításnál is
    val size = windowSize()
    CompositionLocalProvider(LocalConfig provides config, LocalNav provides nav, LocalSnack provides { t -> note = Note(t) }) {
        Box { Scaffold(
            contentWindowInsets = WindowInsets(0.dp),
            bottomBar = {
                if (!size.rail && (route == null || TABS.any { it.first == route })) SlidingPill(tab(route), 64.dp, 32.dp, Modifier.background(MaterialTheme.colorScheme.surfaceContainer)) { mark ->
                    NavigationBar(containerColor = Color.Transparent) {
                        TABS.forEachIndexed { n, (r, l, i) ->
                            NavigationBarItem(route == r, { go(r) }, { Icon(i, null, mark(n)) }, label = { Text(l) }, colors = NavigationBarItemDefaults.colors(indicatorColor = Color.Transparent, selectedIconColor = LocalAccent.current.on))
                        }
                    }
                }
            },
        ) { pad ->
            Row(Modifier.padding(pad).consumeWindowInsets(pad)) {
            // rögzítés közben a teljes képernyő a futásé
            if (size.rail && route != "record") Rail(route, size.short, ::go)
            NavHost(nav, start, Modifier.weight(1f),
                // lapváltáskor abba az irányba csúszik az oldal, amerre a megnyomott gomb van
                enterTransition = { val d = side(initialState.destination.route, targetState.destination.route); fadeIn(tween(240)) + slideInHorizontally(spring(0.9f, 500f)) { it * d / 5 } },
                exitTransition = { val d = side(initialState.destination.route, targetState.destination.route); fadeOut(tween(140)) + slideOutHorizontally(tween(240)) { -it * d / 8 } },
                popEnterTransition = { fadeIn(tween(220)) }, popExitTransition = { fadeOut(tween(120)) + slideOutHorizontally(tween(220)) { it / 12 } },
                // az alapértelmezett visszalépés-animáció a képernyő közepére zsugorítaná az oldalt
                predictivePopEnterTransition = { fadeIn(tween(220)) }, predictivePopExitTransition = { fadeOut(tween(120)) + slideOutHorizontally(tween(220)) { it / 12 } }) {
                composable("today") { TodayScreen() }
                composable("train") { TrainScreen() }
                composable("runs") { RunsScreen() }
                composable("coach") { CoachScreen() }
                composable("food") { FoodScreen() }
                composable("profile") { ProfileScreen() }
                composable("goals") { GoalsScreen() }
                composable("settings") { SettingsScreen() }
                composable("custom") { CustomScreen() }
                composable("custom/v/{key}") { CustomValues(it.arg("key")) }
                composable("custom/l/{key}") { CustomList(it.arg("key")) }
                composable("record") { RecordScreen() }
                composable("run/{id}") { RunScreen(it.arg("id")) }
                composable("compare/{id}?other={other}") { CompareScreen(it.arg("id"), it.arg("other")) }
                composable("trends") { TrendsScreen() }
                composable("heatmap") { HeatmapScreen() }
                composable("manual_run?type={type}", listOf(navArgument("type") { defaultValue = "EASY" })) { ManualRunScreen(it.arguments?.getString("type") ?: "EASY") }
                composable("meal_voice?date={date}&slot={slot}&text={text}") { MealVoiceScreen(it.arg("date"), it.arg("slot"), it.arg("text")) }
                composable("foods") { FoodsScreen() }
                composable("food_edit/{id}") { FoodEditScreen(it.arg("id")) }
                composable("recipes") { RecipesScreen(false) }
                composable("meals") { RecipesScreen(true) }
                composable("mix/{kind}/{id}") { MixEditScreen(it.arg("kind") == "meal", it.arg("id")) }
                composable("menu") { MenuScreen() }
                composable("food_stats") { FoodStatsScreen() }
                composable("daily") { DailyScreen() }
                composable("sleep") { SleepScreen() }
                composable("shoes") { ShoesScreen() }
                composable("breaks") { BreaksScreen() }
                composable("health") { HealthScreen() }
                composable("plan") { PlanScreen() }
                composable("library") { ExerciseLibrary() }
                composable("exercise/{id}") { ExerciseScreen(it.arg("id")) }
                composable("exercise_edit/{id}") { ExerciseEdit(it.arg("id")) }
                composable("template/{id}") { TemplateScreen(it.arg("id")) }
                composable("workout/{id}") { WorkoutScreen(it.arg("id")) }
                composable("report/{id}") { ReportScreen(it.arg("id")) }
            }
            }
        }
        NoteHost(note, Modifier.align(Alignment.TopCenter)) { note = null } }
    }
}

private fun tab(route: String?) = TABS.indexOfFirst { it.first == route }

/** 1: jobbról jön az új oldal, -1: balról. */
private fun side(from: String?, to: String?) = if (tab(from) >= 0 && tab(to) in 0 until tab(from)) -1 else 1

/** Oldalsó navigáció. Alacsony ablakban felirat nélkül, és ha így sem fér ki, görgethető. */
@Composable
private fun Rail(route: String?, short: Boolean, go: (String) -> Unit) = Column(Modifier.fillMaxHeight().verticalScroll(rememberScrollState())) {
    SlidingPill(tab(route), 56.dp, if (short) 56.dp else 32.dp) { mark -> NavigationRail(containerColor = Color.Transparent) {
        TABS.forEachIndexed { n, (r, l, i) -> NavigationRailItem(route == r, { go(r) }, { Icon(i, if (short) l else null, mark(n)) }, label = if (short) null else ({ Text(l) }), colors = NavigationRailItemDefaults.colors(indicatorColor = Color.Transparent, selectedIconColor = LocalAccent.current.on)) }
    } }
}

private fun androidx.navigation.NavBackStackEntry.arg(k: String) = arguments?.getString(k).orEmpty()
