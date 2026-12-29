"""Név szerinti hívás JSON-bemenettel – a közös tesztesetek (shared/testdata) ezen át futnak mindkét oldalon."""
from . import coach, conf, gpx, life, nutrition, plan, planfile, profile, rules, run, runfacts, strength, sleep, say, worktalk


def _with_metrics(i):
    return {**i, "metrics": run.analyze(run.unpack(i["points"]), i["bounds"], i.get("weight_kg") or 75.0, sport=conf.sport(i["type"]))} if i.get("points") else i


def _configured(i, fn):
    """Felülírt beállításokkal futtatva."""
    conf.apply(i.get("config"))
    try:
        return fn(i)
    finally:
        conf.apply()


def _expr(i):
    return [rules.ev(rules.parse(e), i["facts"]) for e in i["exprs"]] + [rules.render(t, i["facts"]) for t in i["templates"]]


CALLS = {
    "targets": lambda i: profile.targets(i),
    "hr_bounds": lambda i: profile.hr_bounds(i["max_hr"], i.get("resting_hr")),
    "pace_zones": lambda i: profile.pace_zones(profile.est_5k(i["distance_m"], i["duration_s"], i.get("avg_hr"), i["max_hr"], i.get("resting_hr"))),
    "analyze": lambda i: run.analyze(run.unpack(i["points"]), i["bounds"], i["weight_kg"], i.get("steps"), sport=i.get("sport") or "run"),
    "proof": lambda i: run.proof(i, run.unpack(i["points"]) if i.get("points") else []),
    "predict": lambda i: run.predict(i["efforts"]),
    "same_route": lambda i: run.same_route(run.unpack(i["a"]), run.unpack(i["b"])),
    "z2_trend": lambda i: run.z2_trend(i["runs"], i["today"]),
    "load": lambda i: run.load(i["metrics"], i["type"]),
    "run_report": lambda i: _configured(i, lambda i: coach.run_report(_with_metrics(i))),
    "run_facts": lambda i: {k: x for k, x in runfacts.facts(_with_metrics(i)).items() if k != "hist"},
    "rule_engine": _expr,
    "config": lambda i: _configured({"config": i}, lambda _: {"values": dict(conf.values()), "lists": {k: conf.items(k) for k in conf.SPEC["lists"]}}),
    "food_report": lambda i: coach.food_report(i),
    "food_week": lambda i: coach.food_week(i),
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
    "holidays": lambda i: life.holidays(i["from"], i["to"]),
    "weather_at": lambda i: life.weather_at(i),
    "say": lambda i: {"words": say.words(i["text"]), "speak": say.speak(i["text"])},
    "day_weather": lambda i: life.day_weather(i),
    "outfit": lambda i: life.outfit(i),
    "meal_idea": lambda i: life.meal_idea(i),
    "day_ideas": lambda i: life.day_ideas(i),
    "shoe": lambda i: life.shoe(i),
    "sleep_night": lambda i: sleep.night(i),
    "sleep_summary": lambda i: sleep.summary(i),
    "plan_file": lambda i: planfile.parse(i["sheets"]),
    "plan_summary": lambda i: planfile.summary(i),
    "match_exercise": lambda i: planfile.match_exercise(i),
    "work_talk": lambda i: worktalk.parse(i),
    "work_planned": lambda i: worktalk.planned(i),
    "time_need": lambda i: worktalk.time_need(i),
    "questions": lambda i: life.questions(i),
    "gpx_parse": lambda i: dict(zip(("start", "points"), gpx.parse(i["text"]))),
}


def call(fn, inp):
    return CALLS[fn](inp)
