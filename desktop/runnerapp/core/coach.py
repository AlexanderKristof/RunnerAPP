"""Performance Coach: futás-, napi, étrend- és időszaki jelentés. A tényeket a runfacts/dayfacts számolja, a megállapításokat a
közös szabálymotor (rules.py + shared/coach/rules.json) adja, rangsorolva; minden tételnél ott a miért."""
from . import conf, dayfacts, rules, runfacts
from .runfacts import acwr  # noqa: F401
from .util import days_between, rnd

VERSION = 5  # ennél régebbi tárolt jelentést az app újraszámol


def seed_of(date):
    return days_between("2020-01-01", date)


def run_report(i):
    """i: type, date, metrics, bounds, max_hr, history [{id, date, type, metrics}] időrendben, a mostani nélkül; elhagyható: resting_hr, records {táv: mp}, unwell, loads [{date, load}] a mostanival, goal,
    plan {kind, distance_km, pace, hr}, plan_days [{date, type, run_plan, done}], walks [{role: before|after, gap_min, distance_m, duration_s, avg_hr, avg_cadence, kcal}], food {kcal_target, protein_target, train_bonus, kcal, protein},
    weight_kg, daily [{date, resting_hr, sleep_min, bloat_1_5, weight_kg}], zones (tempózónák), has_route, start_min, temp_c"""
    walk = conf.is_walk(i["type"])
    f = runfacts.facts(i)
    bare = conf.sport(i["type"]) == "treadmill" and i["metrics"]["distance_m"] < 10  # futópad, aminek még nem tudjuk a sebességét
    other = f["m"]["odd"] or bare or not (walk or conf.is_run(i["type"]))  # kerékpár, úszás vagy autós mérés: a futás tanácsai itt félrevezetnének
    walk = walk or other
    title, numbers, fs = rules.split(rules.run("sport" if other else "walk" if walk else "run", f, seed_of(i["date"])))
    n, ch = f["next"], None if walk else f["week"]["change"]
    return {"v": VERSION, "title": title, "numbers": numbers, "findings": fs, "actual": f["type"]["actual"], "change": ch,
            "next": None if walk else {"type": n["type"], "distance_km": n["km"], "pace": [n["pace_lo"], n["pace_hi"]] if n["km"] else None, "hr": [n["hr_lo"], n["hr_hi"]] if n["km"] else None}}


def daily_advice(i):
    """i: today, runs [{date, type, distance_m, avg_cadence, z2_pace}], workouts [{date, sets}], daily [...], loads, log [{date, rule_id}]; elhagyható: food, protein_target, goal, plan (mai tervnap).
    Ugyanazt pár napon belül nem ismétli, kivéve a biztonsági és az összegző sorokat."""
    said = {x["rule_id"] for x in i["log"] if 0 < days_between(x["date"], i["today"]) < conf.v("repeat_days")}
    keep = {r["id"] for r in rules.RULES if r["severity"] == "alert" or r.get("repeat")}
    return rules.run("daily", {"d": dayfacts.daily(i)}, seed_of(i["today"]), said - keep)


def food_report(i):
    """Egy nap étrendje. i: date, slots, totals és a célok (dayfacts.food_day)."""
    return rules.run("food", {"f": dayfacts.food_day(i)}, seed_of(i["date"]))


def food_week(i):
    """Az utóbbi hét étrendje (dayfacts.food_week)."""
    return rules.run("foodweek", {"f": dayfacts.food_week(i)}, seed_of(i["date"]))


def period_report(i):
    """Heti vagy havi jelentés. i: date (utolsó nap), days, runs [{date, type, distance_m, duration_s, zones_s?, z2_pace?}], workouts [{date, sets, volume_kg}], loads, daily, food [{date, kcal, protein}],
    goal {primary_goal, kcal_train, kcal_rest, protein_g}; elhagyható: walks, plan [{date, type, done}]"""
    p = dayfacts.period(i)
    title, _, fs = rules.split(rules.run("period", {"p": p}, seed_of(i["date"])))
    todo = [h["todo"] for h in fs if h["todo"]]
    return {"metrics": {"runs": int(p["runs"]), "km": rnd(p["km"], 2), "km_prev": rnd(p["km_prev"], 2), "zones_s": [rnd(z, 1) for z in p["zones"]], "workouts": int(p["workouts"]), "volume_kg": rnd(p["volume"], 1), "acwr": p["acwr"], "weight_avg": rnd(p["w1"], 2), "weight_change_week": rnd(p["dw"], 2),
                        "kcal_avg": rnd(p["kcal"]), "protein_avg": rnd(p["protein"], 1), "resting_hr": rnd(p["rhr"], 1), "sleep_min": rnd(p["sleep"]), "bloat": rnd(p["bloat"], 1)},
            "title": title, "findings": fs, "todo": todo[:3]}
