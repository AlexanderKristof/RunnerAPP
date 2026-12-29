package hu.runnerapp.data

import android.content.ContentValues
import android.content.Context
import androidx.room.AutoMigration
import androidx.room.Dao
import androidx.room.Database
import androidx.room.Entity
import androidx.room.Insert
import androidx.room.PrimaryKey
import androidx.room.Query
import androidx.room.Room
import androidx.room.RoomDatabase
import kotlinx.coroutines.flow.Flow
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.doubleOrNull

/** Folyamatban lévő futás pontjai: rögzítés közben azonnal lemezre kerülnek, összeomlás után folytatható. */
@Entity(tableName = "live_points")
data class LivePoint(@PrimaryKey(autoGenerate = true) val n: Long = 0, val t: Double, val lat: Double, val lon: Double, val alt: Double?, val seg: Int, val cad: Double? = null)

@Dao
interface AppDao {
    @Query("SELECT * FROM equipment WHERE deleted=0 ORDER BY owned DESC, name") fun equipment(): Flow<List<Equipment>>
    @Query("SELECT * FROM exercises WHERE deleted=0 ORDER BY name") fun exercises(): Flow<List<Exercise>>
    @Query("SELECT * FROM exercises WHERE id=:id") suspend fun exercise(id: String): Exercise?
    @Query("SELECT * FROM workout_templates WHERE deleted=0 ORDER BY name") fun templates(): Flow<List<WorkoutTemplate>>
    @Query("SELECT * FROM workout_templates WHERE id=:id AND deleted=0") fun template(id: String): Flow<WorkoutTemplate?>
    @Query("SELECT * FROM template_items WHERE template_id=:id AND deleted=0 ORDER BY position") fun templateItems(id: String): Flow<List<TemplateItem>>
    @Query("SELECT * FROM plan_days WHERE deleted=0 AND date BETWEEN :from AND :to ORDER BY date") fun planDays(from: String, to: String): Flow<List<PlanRow>>
    @Query("SELECT * FROM workout_sessions WHERE deleted=0 ORDER BY date DESC, start_time DESC") fun sessions(): Flow<List<WorkoutSession>>
    @Query("SELECT * FROM workout_sessions WHERE id=:id") fun session(id: String): Flow<WorkoutSession?>
    @Query("SELECT * FROM workout_sets WHERE deleted=0") fun allSets(): Flow<List<WorkoutSet>>
    @Query("SELECT * FROM workout_sets WHERE deleted=0 AND session_id=:id ORDER BY set_no") fun sets(id: String): Flow<List<WorkoutSet>>
    @Query("SELECT * FROM runs WHERE deleted=0 ORDER BY start_time DESC") fun runs(): Flow<List<Run>>
    @Query("SELECT * FROM runs WHERE id=:id AND deleted=0") fun run(id: String): Flow<Run?>
    @Query("SELECT * FROM runs WHERE source_id=:sid LIMIT 1") suspend fun runBySource(sid: String): Run?
    @Query("SELECT * FROM run_points WHERE run_id=:id AND deleted=0 LIMIT 1") suspend fun points(id: String): RunPoint?
    @Query("SELECT * FROM foods WHERE deleted=0 ORDER BY favorite DESC, name") fun foods(): Flow<List<Food>>
    @Query("SELECT * FROM foods WHERE barcode=:code AND deleted=0 LIMIT 1") suspend fun foodByBarcode(code: String): Food?
    @Query("SELECT * FROM recipes WHERE deleted=0 ORDER BY name") fun recipes(): Flow<List<Recipe>>
    @Query("SELECT * FROM recipe_items WHERE deleted=0") fun recipeItems(): Flow<List<RecipeItem>>
    @Query("SELECT * FROM meal_templates WHERE deleted=0 ORDER BY code") fun mealTemplates(): Flow<List<MealTemplate>>
    @Query("SELECT * FROM meal_template_items WHERE deleted=0") fun mealTemplateItems(): Flow<List<MealTemplateItem>>
    @Query("SELECT * FROM food_logs WHERE deleted=0 AND date>=:from ORDER BY updated_at") fun foodLogs(from: String): Flow<List<FoodLog>>
    @Query("SELECT * FROM planned_meals WHERE deleted=0 AND date BETWEEN :from AND :to ORDER BY date") fun plannedMeals(from: String, to: String): Flow<List<PlannedMeal>>
    @Query("SELECT * FROM daily WHERE deleted=0 ORDER BY date") fun daily(): Flow<List<Daily>>
    @Query("SELECT * FROM profile WHERE deleted=0 LIMIT 1") fun profile(): Flow<ProfileRow?>
    @Query("SELECT * FROM goals WHERE deleted=0 ORDER BY valid_from DESC, updated_at DESC LIMIT 1") fun goal(): Flow<Goal?>
    @Query("SELECT * FROM generated_plans WHERE deleted=0 ORDER BY week_start DESC") fun generatedPlans(): Flow<List<GeneratedPlan>>
    @Query("SELECT * FROM coach_reports WHERE deleted=0 ORDER BY date DESC") fun reports(): Flow<List<CoachReport>>
    @Query("SELECT * FROM coach_reports WHERE id=:id AND deleted=0") fun report(id: String): Flow<CoachReport?>
    @Query("SELECT * FROM advice_log WHERE deleted=0 AND date>=:from") suspend fun adviceLog(from: String): List<AdviceLog>
    @Query("SELECT * FROM settings WHERE deleted=0 ORDER BY `key`") fun overrides(): Flow<List<SettingRow>>
    @Query("SELECT * FROM breaks WHERE deleted=0 ORDER BY date_from") fun breaks(): Flow<List<BreakRow>>
    @Query("SELECT * FROM shoes WHERE deleted=0 ORDER BY name") fun shoes(): Flow<List<Shoe>>
    @Query("SELECT * FROM run_info WHERE deleted=0") fun runInfos(): Flow<List<RunInfo>>
    @Query("SELECT * FROM run_info WHERE id=:id AND deleted=0") fun runInfo(id: String): Flow<RunInfo?>
    /** Csak erről a telefonról törli az útvonalat: az időbélyeg nem változik, így a PC a saját beállítása szerint dönt. */
    @Query("UPDATE run_points SET data='' WHERE run_id=:id AND data<>'' AND (dirty=0 OR :force)") suspend fun dropPoints(id: String, force: Boolean): Int
    @Insert suspend fun addLive(p: LivePoint)
    @Query("SELECT * FROM live_points ORDER BY n") suspend fun live(): List<LivePoint>
    @Query("DELETE FROM live_points") suspend fun clearLive()
}

@Database(
    entities = [Equipment::class, Exercise::class, WorkoutTemplate::class, TemplateItem::class, PlanRow::class, WorkoutSession::class, WorkoutSet::class, Run::class, RunPoint::class,
        RunSplit::class, Food::class, Recipe::class, RecipeItem::class, MealTemplate::class, MealTemplateItem::class, FoodLog::class, PlannedMeal::class, Daily::class, ProfileRow::class,
        Goal::class, GeneratedPlan::class, CoachReport::class, AdviceLog::class, SettingRow::class, BreakRow::class, Shoe::class, RunInfo::class, LivePoint::class],
    version = 6, autoMigrations = [AutoMigration(1, 2), AutoMigration(2, 3), AutoMigration(3, 4), AutoMigration(4, 5), AutoMigration(5, 6)],
)
abstract class AppDb : RoomDatabase() {
    abstract fun dao(): AppDao
    abstract fun upsert(): UpsertDao

    private class Col(val name: String, val type: String, val notNull: Boolean)
    private val columns = java.util.concurrent.ConcurrentHashMap<String, List<Col>>()

    private fun cols(table: String): List<Col> {
        require(table in SYNC_TABLES) { "ismeretlen tábla: $table" }
        return columns.getOrPut(table) {
            openHelper.readableDatabase.query("PRAGMA table_info(`$table`)").use { c -> buildList { while (c.moveToNext()) add(Col(c.getString(1), c.getString(2), c.getInt(3) == 1)) } }
        }
    }

    /** A még fel nem töltött sorok JSON-ként, a szinkronhoz. */
    fun dirtyRows(table: String, limit: Int): List<JsonObject> {
        val cs = cols(table).filter { it.name != "dirty" }
        return openHelper.readableDatabase.query("SELECT ${cs.joinToString { "`${it.name}`" }} FROM `$table` WHERE dirty=1 LIMIT $limit").use { c ->
            buildList {
                while (c.moveToNext()) add(buildJsonObject {
                    cs.forEachIndexed { i, col ->
                        put(col.name, when { c.isNull(i) -> JsonNull; col.type == "TEXT" -> JsonPrimitive(c.getString(i)); col.type == "INTEGER" -> JsonPrimitive(c.getLong(i)); else -> JsonPrimitive(c.getDouble(i)) })
                    }
                })
            }
        }
    }

    /** Mindent újra fel kell tölteni (a PC-n visszaállítás történt). A már törölt részletek üresen nem mennek fel. */
    fun markAllDirty() = runInTransaction { for (t in SYNC_TABLES) openHelper.writableDatabase.execSQL("UPDATE `$t` SET dirty=1" + if (t == "run_points") " WHERE data<>''" else "") }

    /** Feltöltve – kivéve, ha a sor közben helyben megint módosult. */
    fun markClean(table: String, rows: List<JsonObject>) = runInTransaction {
        cols(table)
        for (r in rows) openHelper.writableDatabase.execSQL("UPDATE `$table` SET dirty=0 WHERE id=? AND updated_at=?", arrayOf(r.text("id"), r.text("updated_at")))
    }

    /** Sorok beírása (seed vagy szerver). seed: meglévőt nem ír felül; szerver: csak a helyinél nem régebbi írja felül. */
    fun writeRows(table: String, rows: List<JsonObject>, seed: Boolean = false) = runInTransaction {
        val cs = cols(table).filter { it.name != "dirty" }
        val w = openHelper.writableDatabase
        for (r in rows) {
            if (!seed) {
                val local = w.query("SELECT updated_at FROM `$table` WHERE id=?", arrayOf(r.text("id"))).use { if (it.moveToFirst()) it.getString(0) else null }
                if (local != null && local > r.text("updated_at")) continue
                // ha a PC már törölte a részletes adatot, attól a telefoné még megmarad
                if (table == "run_points" && local == r.text("updated_at") && (r["data"] as? JsonPrimitive)?.contentOrNull.isNullOrEmpty()) continue
            }
            val v = ContentValues()
            v.put("dirty", 0)
            for (c in cs) {
                val x = r[c.name] as? JsonPrimitive
                val name = "`${c.name}`"
                if (x == null || x is JsonNull) {
                    if (!c.notNull) v.putNull(name) else if (c.type == "TEXT") v.put(name, "") else v.put(name, 0)
                } else when (c.type) {
                    "TEXT" -> v.put(name, x.contentOrNull)
                    "INTEGER" -> v.put(name, x.doubleOrNull?.toLong())
                    else -> v.put(name, x.doubleOrNull)
                }
            }
            w.insert(table, if (seed) android.database.sqlite.SQLiteDatabase.CONFLICT_IGNORE else android.database.sqlite.SQLiteDatabase.CONFLICT_REPLACE, v)
        }
    }

    private fun JsonObject.text(k: String) = (getValue(k) as JsonPrimitive).content

    companion object {
        fun open(ctx: Context): AppDb = Room.databaseBuilder(ctx, AppDb::class.java, "runnerapp.db").build()
        fun inMemory(ctx: Context): AppDb = Room.inMemoryDatabaseBuilder(ctx, AppDb::class.java).allowMainThreadQueries().build()
    }
}
