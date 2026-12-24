// GENERÁLT FÁJL – shared/tools/gen_entities.py készíti a shared/schema.json-ból, ne szerkeszd kézzel.
@file:Suppress("PropertyName", "ConstructorParameterNaming")

package hu.runnerapp.data

import androidx.room.Dao
import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey
import androidx.room.Upsert
import java.util.UUID

/** Minden szinkronizált sor közös mezői. */
interface Row { val id: String; var updated_at: String; var deleted: Int; var dirty: Int }

@Entity(tableName = "equipment")
data class Equipment(
    @PrimaryKey override val id: String = UUID.randomUUID().toString(),
    val code: String = "",
    val name: String = "",
    val owned: Int = 0,
    val note: String = "",
    override var updated_at: String = "", override var deleted: Int = 0, override var dirty: Int = 0,
) : Row

@Entity(tableName = "exercises")
data class Exercise(
    @PrimaryKey override val id: String = UUID.randomUUID().toString(),
    val slug: String? = null,
    val name: String = "",
    val name_en: String = "",
    val primary_muscles: String = "",
    val secondary_muscles: String = "",
    val equipment: String = "",
    val pattern: String = "",
    val difficulty: Int = 0,
    val measure_type: String = "",
    val unilateral: Int = 0,
    val instructions: String = "",
    val common_mistakes: String = "",
    val anim: String = "",
    val is_custom: Int = 0,
    override var updated_at: String = "", override var deleted: Int = 0, override var dirty: Int = 0,
) : Row

@Entity(tableName = "workout_templates")
data class WorkoutTemplate(
    @PrimaryKey override val id: String = UUID.randomUUID().toString(),
    val name: String = "",
    val note: String = "",
    override var updated_at: String = "", override var deleted: Int = 0, override var dirty: Int = 0,
) : Row

@Entity(tableName = "template_items", indices = [Index("template_id")])
data class TemplateItem(
    @PrimaryKey override val id: String = UUID.randomUUID().toString(),
    val template_id: String = "",
    val exercise_id: String = "",
    val position: Int = 0,
    val sets: Int = 0,
    val rep_min: Int = 0,
    val rep_max: Int = 0,
    val rir: Int = 0,
    val rest_s: Int = 0,
    val superset_group: String? = null,
    val note: String = "",
    override var updated_at: String = "", override var deleted: Int = 0, override var dirty: Int = 0,
) : Row

@Entity(tableName = "plan_days", indices = [Index("date")])
data class PlanRow(
    @PrimaryKey override val id: String = UUID.randomUUID().toString(),
    val date: String = "",
    val type: String = "",
    val template_id: String? = null,
    val run_plan: String? = null,
    val status: String = "",
    val edited: Int = 0,
    override var updated_at: String = "", override var deleted: Int = 0, override var dirty: Int = 0,
) : Row

@Entity(tableName = "workout_sessions")
data class WorkoutSession(
    @PrimaryKey override val id: String = UUID.randomUUID().toString(),
    val date: String = "",
    val template_id: String? = null,
    val start_time: String = "",
    val end_time: String? = null,
    val note: String = "",
    override var updated_at: String = "", override var deleted: Int = 0, override var dirty: Int = 0,
) : Row

@Entity(tableName = "workout_sets", indices = [Index("session_id"), Index("exercise_id")])
data class WorkoutSet(
    @PrimaryKey override val id: String = UUID.randomUUID().toString(),
    val session_id: String = "",
    val exercise_id: String = "",
    val set_no: Int = 0,
    val reps: Int? = null,
    val weight_kg: Double? = null,
    val duration_s: Int? = null,
    val distance_m: Double? = null,
    val rir: Int? = null,
    override var updated_at: String = "", override var deleted: Int = 0, override var dirty: Int = 0,
) : Row

@Entity(tableName = "runs")
data class Run(
    @PrimaryKey override val id: String = UUID.randomUUID().toString(),
    val start_time: String = "",
    val end_time: String = "",
    val distance_m: Double = 0.0,
    val duration_s: Double = 0.0,
    val moving_time_s: Double = 0.0,
    val avg_hr: Double? = null,
    val max_hr: Double? = null,
    val avg_cadence: Double? = null,
    val steps: Int? = null,
    val elevation_gain_m: Double? = null,
    val kcal: Double? = null,
    val run_type: String = "",
    val source: String = "",
    val source_id: String? = null,
    val hr_matched: Int = 0,
    val note: String = "",
    override var updated_at: String = "", override var deleted: Int = 0, override var dirty: Int = 0,
) : Row

@Entity(tableName = "run_points", indices = [Index("run_id")])
data class RunPoint(
    @PrimaryKey override val id: String = UUID.randomUUID().toString(),
    val run_id: String = "",
    val data: String = "",
    override var updated_at: String = "", override var deleted: Int = 0, override var dirty: Int = 0,
) : Row

@Entity(tableName = "run_splits", indices = [Index("run_id")])
data class RunSplit(
    @PrimaryKey override val id: String = UUID.randomUUID().toString(),
    val run_id: String = "",
    val km: Int = 0,
    val distance_m: Double = 0.0,
    val duration_s: Double = 0.0,
    val avg_hr: Double? = null,
    val avg_cadence: Double? = null,
    override var updated_at: String = "", override var deleted: Int = 0, override var dirty: Int = 0,
) : Row

@Entity(tableName = "foods", indices = [Index("barcode")])
data class Food(
    @PrimaryKey override val id: String = UUID.randomUUID().toString(),
    val name: String = "",
    val category: String = "",
    val kcal_100g: Double = 0.0,
    val protein_100g: Double = 0.0,
    val carbs_100g: Double = 0.0,
    val fat_100g: Double = 0.0,
    val fiber_100g: Double = 0.0,
    val salt_100g: Double = 0.0,
    val barcode: String? = null,
    val source: String = "",
    val default_portion_g: Double = 0.0,
    val portion_label: String? = null,
    val favorite: Int = 0,
    val allowed: Int = 0,
    override var updated_at: String = "", override var deleted: Int = 0, override var dirty: Int = 0,
) : Row

@Entity(tableName = "recipes")
data class Recipe(
    @PrimaryKey override val id: String = UUID.randomUUID().toString(),
    val name: String = "",
    val servings: Double = 0.0,
    val note: String = "",
    override var updated_at: String = "", override var deleted: Int = 0, override var dirty: Int = 0,
) : Row

@Entity(tableName = "recipe_items", indices = [Index("recipe_id")])
data class RecipeItem(
    @PrimaryKey override val id: String = UUID.randomUUID().toString(),
    val recipe_id: String = "",
    val food_id: String = "",
    val grams: Double = 0.0,
    override var updated_at: String = "", override var deleted: Int = 0, override var dirty: Int = 0,
) : Row

@Entity(tableName = "meal_templates")
data class MealTemplate(
    @PrimaryKey override val id: String = UUID.randomUUID().toString(),
    val code: String = "",
    val name: String = "",
    val slot: String = "",
    override var updated_at: String = "", override var deleted: Int = 0, override var dirty: Int = 0,
) : Row

@Entity(tableName = "meal_template_items", indices = [Index("meal_template_id")])
data class MealTemplateItem(
    @PrimaryKey override val id: String = UUID.randomUUID().toString(),
    val meal_template_id: String = "",
    val food_id: String = "",
    val grams: Double = 0.0,
    override var updated_at: String = "", override var deleted: Int = 0, override var dirty: Int = 0,
) : Row

@Entity(tableName = "food_logs", indices = [Index("date")])
data class FoodLog(
    @PrimaryKey override val id: String = UUID.randomUUID().toString(),
    val date: String = "",
    val slot: String = "",
    val food_id: String? = null,
    val recipe_id: String? = null,
    val grams: Double = 0.0,
    val source: String? = null,
    val said: String? = null,
    override var updated_at: String = "", override var deleted: Int = 0, override var dirty: Int = 0,
) : Row

@Entity(tableName = "planned_meals", indices = [Index("date")])
data class PlannedMeal(
    @PrimaryKey override val id: String = UUID.randomUUID().toString(),
    val date: String = "",
    val slot: String = "",
    val food_id: String = "",
    val grams: Double = 0.0,
    override var updated_at: String = "", override var deleted: Int = 0, override var dirty: Int = 0,
) : Row

@Entity(tableName = "daily", indices = [Index("date")])
data class Daily(
    @PrimaryKey override val id: String = UUID.randomUUID().toString(),
    val date: String = "",
    val weight_kg: Double? = null,
    val steps: Int? = null,
    val sleep_min: Int? = null,
    val sleep: String? = null,
    val resting_hr: Double? = null,
    val bloat_1_5: Int? = null,
    val unwell: Int = 0,
    val note: String = "",
    override var updated_at: String = "", override var deleted: Int = 0, override var dirty: Int = 0,
) : Row

@Entity(tableName = "profile")
data class ProfileRow(
    @PrimaryKey override val id: String = UUID.randomUUID().toString(),
    val sex: String = "",
    val birth_year: Int = 0,
    val height_cm: Double = 0.0,
    val body_fat_pct: Double? = null,
    val sport_history: String = "",
    val years_training: Double = 0.0,
    val weekly_sessions: Int = 0,
    val resting_hr: Double? = null,
    val max_hr: Int? = null,
    val max_hr_measured: Int = 0,
    val last_run: String? = null,
    val injuries: String = "",
    val available_days: String = "",
    val minutes_per_day: Int = 0,
    override var updated_at: String = "", override var deleted: Int = 0, override var dirty: Int = 0,
) : Row

@Entity(tableName = "goals")
data class Goal(
    @PrimaryKey override val id: String = UUID.randomUUID().toString(),
    val valid_from: String = "",
    val mode: String = "",
    val primary_goal: String = "",
    val secondary_goals: String = "",
    val target_event: String? = null,
    val kcal_train: Int = 0,
    val kcal_rest: Int = 0,
    val protein_g: Int = 0,
    val carbs_g: Int = 0,
    val fat_g: Int = 0,
    val hr_zones: String = "",
    val pace_zones: String = "",
    val manual_targets: Int = 0,
    override var updated_at: String = "", override var deleted: Int = 0, override var dirty: Int = 0,
) : Row

@Entity(tableName = "generated_plans")
data class GeneratedPlan(
    @PrimaryKey override val id: String = UUID.randomUUID().toString(),
    val week_start: String = "",
    val goal_snapshot: String = "",
    val days: String = "",
    val version: Int = 0,
    override var updated_at: String = "", override var deleted: Int = 0, override var dirty: Int = 0,
) : Row

@Entity(tableName = "coach_reports", indices = [Index("ref_id")])
data class CoachReport(
    @PrimaryKey override val id: String = UUID.randomUUID().toString(),
    val date: String = "",
    val scope: String = "",
    val ref_id: String? = null,
    val metrics: String = "",
    val findings: String = "",
    val ai_text: String? = null,
    override var updated_at: String = "", override var deleted: Int = 0, override var dirty: Int = 0,
) : Row

@Entity(tableName = "advice_log")
data class AdviceLog(
    @PrimaryKey override val id: String = UUID.randomUUID().toString(),
    val date: String = "",
    val rule_id: String = "",
    val text: String = "",
    val related_id: String? = null,
    override var updated_at: String = "", override var deleted: Int = 0, override var dirty: Int = 0,
) : Row

@Entity(tableName = "settings")
data class SettingRow(
    @PrimaryKey override val id: String = UUID.randomUUID().toString(),
    val key: String = "",
    val value: String = "",
    override var updated_at: String = "", override var deleted: Int = 0, override var dirty: Int = 0,
) : Row

@Entity(tableName = "breaks")
data class BreakRow(
    @PrimaryKey override val id: String = UUID.randomUUID().toString(),
    val date_from: String = "",
    val date_to: String = "",
    val mode: String = "",
    val reason: String = "",
    val note: String = "",
    override var updated_at: String = "", override var deleted: Int = 0, override var dirty: Int = 0,
) : Row

@Entity(tableName = "shoes")
data class Shoe(
    @PrimaryKey override val id: String = UUID.randomUUID().toString(),
    val name: String = "",
    val start_km: Double = 0.0,
    val retired: Int = 0,
    val note: String = "",
    override var updated_at: String = "", override var deleted: Int = 0, override var dirty: Int = 0,
) : Row

@Entity(tableName = "run_info", indices = [Index("run_id")])
data class RunInfo(
    @PrimaryKey override val id: String = UUID.randomUUID().toString(),
    val run_id: String = "",
    val temp_c: Double? = null,
    val feels_c: Double? = null,
    val wind_kmh: Double? = null,
    val rain_pct: Double? = null,
    val feel: Int? = null,
    val shoe_id: String? = null,
    override var updated_at: String = "", override var deleted: Int = 0, override var dirty: Int = 0,
) : Row

@Dao
interface UpsertDao {
    @Upsert suspend fun put(r: Equipment)
    @Upsert suspend fun put(r: Exercise)
    @Upsert suspend fun put(r: WorkoutTemplate)
    @Upsert suspend fun put(r: TemplateItem)
    @Upsert suspend fun put(r: PlanRow)
    @Upsert suspend fun put(r: WorkoutSession)
    @Upsert suspend fun put(r: WorkoutSet)
    @Upsert suspend fun put(r: Run)
    @Upsert suspend fun put(r: RunPoint)
    @Upsert suspend fun put(r: RunSplit)
    @Upsert suspend fun put(r: Food)
    @Upsert suspend fun put(r: Recipe)
    @Upsert suspend fun put(r: RecipeItem)
    @Upsert suspend fun put(r: MealTemplate)
    @Upsert suspend fun put(r: MealTemplateItem)
    @Upsert suspend fun put(r: FoodLog)
    @Upsert suspend fun put(r: PlannedMeal)
    @Upsert suspend fun put(r: Daily)
    @Upsert suspend fun put(r: ProfileRow)
    @Upsert suspend fun put(r: Goal)
    @Upsert suspend fun put(r: GeneratedPlan)
    @Upsert suspend fun put(r: CoachReport)
    @Upsert suspend fun put(r: AdviceLog)
    @Upsert suspend fun put(r: SettingRow)
    @Upsert suspend fun put(r: BreakRow)
    @Upsert suspend fun put(r: Shoe)
    @Upsert suspend fun put(r: RunInfo)
}

suspend fun UpsertDao.putAny(r: Row) = when (r) {
    is Equipment -> put(r)
    is Exercise -> put(r)
    is WorkoutTemplate -> put(r)
    is TemplateItem -> put(r)
    is PlanRow -> put(r)
    is WorkoutSession -> put(r)
    is WorkoutSet -> put(r)
    is Run -> put(r)
    is RunPoint -> put(r)
    is RunSplit -> put(r)
    is Food -> put(r)
    is Recipe -> put(r)
    is RecipeItem -> put(r)
    is MealTemplate -> put(r)
    is MealTemplateItem -> put(r)
    is FoodLog -> put(r)
    is PlannedMeal -> put(r)
    is Daily -> put(r)
    is ProfileRow -> put(r)
    is Goal -> put(r)
    is GeneratedPlan -> put(r)
    is CoachReport -> put(r)
    is AdviceLog -> put(r)
    is SettingRow -> put(r)
    is BreakRow -> put(r)
    is Shoe -> put(r)
    is RunInfo -> put(r)
    else -> error("ismeretlen sor: ${r::class}")
}

val SYNC_TABLES = listOf("equipment", "exercises", "workout_templates", "template_items", "plan_days", "workout_sessions", "workout_sets", "runs", "run_points", "run_splits", "foods", "recipes", "recipe_items", "meal_templates", "meal_template_items", "food_logs", "planned_meals", "daily", "profile", "goals", "generated_plans", "coach_reports", "advice_log", "settings", "breaks", "shoes", "run_info")
