"""Név szerinti hívás JSON-bemenettel – a közös tesztesetek (shared/testdata) ezen át futnak mindkét oldalon."""
from . import coach, gpx, nutrition, plan, profile, run, strength


def _run_report(i):
    return coach.run_report({**i, "metrics": run.analyze(run.unpack(i["points"]), i["bounds"], i.get("weight_kg", 75.0))})


CALLS = {
    "targets": lambda i: profile.targets(i),
    "hr_bounds": lambda i: profile.hr_bounds(i["max_hr"], i.get("resting_hr")),
    "pace_zones": lambda i: profile.pace_zones(profile.est_5k(i["distance_m"], i["duration_s"], i.get("avg_hr"), i["max_hr"], i.get("resting_hr"))),
    "analyze": lambda i: run.analyze(run.unpack(i["points"]), i["bounds"], i["weight_kg"], i.get("steps")),
    "predict": lambda i: run.predict(i["efforts"]),
    "same_route": lambda i: run.same_route(run.unpack(i["a"]), run.unpack(i["b"])),
    "z2_trend": lambda i: run.z2_trend(i["runs"], i["today"]),
    "load": lambda i: run.load(i["metrics"], i["type"]),
    "run_report": _run_report,
    "acwr": lambda i: coach.acwr(i["loads"], i["today"]),
    "daily_advice": lambda i: coach.daily_advice(i),
    "period_report": lambda i: coach.period_report(i),
    "workout_report": lambda i: strength.workout_report(i),
    "progression": lambda i: strength.progression(i["item"], i["last"], i["measure"], i.get("max_weight")),
    "generate_plan": lambda i: plan.generate(i),
    "reschedule": lambda i: plan.reschedule(i["days"], i["today"], i["done"], i["available"]),
    "food_total": lambda i: nutrition.total(i["items"]),
    "recipe": lambda i: nutrition.recipe_per_100g(i["items"]),
    "generate_day": lambda i: nutrition.generate_day(i["foods"], i["kcal"], i["protein"], i["seed"], i.get("fixed")),
    "shopping": lambda i: nutrition.shopping(i["items"]),
    "gpx_parse": lambda i: dict(zip(("start", "points"), gpx.parse(i["text"]))),
}


def call(fn, inp):
    return CALLS[fn](inp)
