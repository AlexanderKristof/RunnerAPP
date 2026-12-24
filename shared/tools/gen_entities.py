"""Room-entitások és DAO generálása a shared/schema.json-ból: python shared/tools/gen_entities.py"""
import json, pathlib

ROOT = pathlib.Path(__file__).resolve().parents[2]
TABLES = json.loads((ROOT / "shared/schema.json").read_text("utf-8"))["tables"]
NULLABLE = {  # a többi oszlop NOT NULL, üres alapértékkel
    "exercises": "slug", "template_items": "superset_group", "plan_days": "template_id run_plan", "workout_sessions": "template_id end_time",
    "workout_sets": "reps weight_kg duration_s distance_m rir", "runs": "avg_hr max_hr avg_cadence steps elevation_gain_m kcal source_id",
    "run_splits": "avg_hr avg_cadence", "foods": "barcode portion_label", "food_logs": "food_id recipe_id source said",
    "daily": "weight_kg steps sleep_min sleep resting_hr bloat_1_5", "profile": "body_fat_pct resting_hr max_hr last_run", "goals": "target_event",
    "run_info": "temp_c feels_c wind_kmh rain_pct feel shoe_id", "coach_reports": "ref_id ai_text", "advice_log": "related_id",
}
INDEX = {"template_items": "template_id", "workout_sets": "session_id exercise_id", "run_points": "run_id", "run_splits": "run_id", "food_logs": "date", "plan_days": "date",
         "daily": "date", "recipe_items": "recipe_id", "meal_template_items": "meal_template_id", "coach_reports": "ref_id", "foods": "barcode", "planned_meals": "date", "run_info": "run_id"}
NAMES = {"equipment": "Equipment", "daily": "Daily", "profile": "ProfileRow", "advice_log": "AdviceLog", "goals": "Goal", "plan_days": "PlanRow", "settings": "SettingRow", "breaks": "BreakRow", "shoes": "Shoe", "run_info": "RunInfo"}
KT = {"text": ("String", '""'), "int": ("Int", "0"), "real": ("Double", "0.0")}


def cls(t):
    if t in NAMES:
        return NAMES[t]
    s = "".join(w.capitalize() for w in t.split("_"))
    return s[:-1] if s.endswith("s") else s


o = ["// GENERÁLT FÁJL – shared/tools/gen_entities.py készíti a shared/schema.json-ból, ne szerkeszd kézzel.",
     '@file:Suppress("PropertyName", "ConstructorParameterNaming")', "", "package hu.runnerapp.data", "",
     "import androidx.room.Dao", "import androidx.room.Entity", "import androidx.room.Index", "import androidx.room.PrimaryKey", "import androidx.room.Upsert",
     "import java.util.UUID", "", "/** Minden szinkronizált sor közös mezői. */",
     "interface Row { val id: String; var updated_at: String; var deleted: Int; var dirty: Int }", ""]
for t, cols in TABLES.items():
    nul = NULLABLE.get(t, "").split()
    assert set(nul) <= set(cols), t
    idx = "".join(f', indices = [{", ".join(chr(73) + "" + f"ndex(\"{c}\")" for c in INDEX[t].split())}]' if t in INDEX else "")
    o.append(f'@Entity(tableName = "{t}"{idx})\ndata class {cls(t)}(')
    o.append("    @PrimaryKey override val id: String = UUID.randomUUID().toString(),")
    for c, ty in cols.items():
        k, d = KT[ty]
        o.append(f"    val {c}: {k}? = null," if c in nul else f"    val {c}: {k} = {d},")
    o.append('    override var updated_at: String = "", override var deleted: Int = 0, override var dirty: Int = 0,\n) : Row\n')
o.append("@Dao\ninterface UpsertDao {")
for t in TABLES:
    o.append(f"    @Upsert suspend fun put(r: {cls(t)})")
o.append("}\n")
o.append("suspend fun UpsertDao.putAny(r: Row) = when (r) {")
for t in TABLES:
    o.append(f"    is {cls(t)} -> put(r)")
o.append('    else -> error("ismeretlen sor: ${r::class}")\n}\n')
o.append("val SYNC_TABLES = listOf(" + ", ".join(f'"{t}"' for t in TABLES) + ")")
out = ROOT / "android/app/src/main/java/hu/runnerapp/data/Entities.kt"
out.parent.mkdir(parents=True, exist_ok=True)
out.write_text("\n".join(o) + "\n", "utf-8")
print(", ".join(f"{t}:{cls(t)}" for t in TABLES))
