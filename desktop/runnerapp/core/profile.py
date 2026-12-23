"""Profilból számolt célok: kalória, makrók, pulzus- és tempózónák."""
from . import conf
from .util import rint


def est_max_hr(age):
    return 220 - age


def hr_bounds(max_hr, resting_hr=None):
    """Hat határ: Z1 = b0–b1, Z2 = b1–b2, …, Z5 = b4–b5."""
    z = conf.items("hr_zones")
    if resting_hr:  # Karvonen
        return [rint(resting_hr + x["hrr"] / 100 * (max_hr - resting_hr)) for x in z]
    return [rint(x["max"] / 100 * max_hr) for x in z]


def zone_of(hr, b):
    return 1 if hr < b[1] else 2 if hr < b[2] else 3 if hr < b[3] else 4 if hr < b[4] else 5


def hr_band(kind, b):
    """Egy futástípus pulzussávja: könnyűnél a célzóna teteje, keménynél a célzóna, kicsit lejjebb kezdve."""
    c = conf.run_type(kind)
    lo, hi = int(min(5, max(1, c["zone_lo"]))), int(min(5, max(1, c["zone_hi"])))
    return [b[lo] - 5, b[hi] - (5 if hi < 5 else 0)] if c["hard"] else [b[hi - 1], b[hi]]


def bmr(sex, weight_kg, height_cm, age):
    return 10 * weight_kg + 6.25 * height_cm - 5 * age + (5 if sex == "M" else -161)


def activity_factor(sessions):
    return 1.3 if sessions <= 1 else 1.4 if sessions <= 3 else 1.5 if sessions <= 5 else 1.6


def targets(p):
    """p: sex, age, weight_kg, height_cm, weekly_sessions, primary_goal"""
    base = bmr(p["sex"], p["weight_kg"], p["height_cm"], p["age"])
    tdee = base * activity_factor(p["weekly_sessions"])
    goal = p["primary_goal"]
    g = conf.find("goals", goal) or conf.find("goals", "fitness")
    adj = g["kcal_pct"] / 100
    bmi = p["weight_kg"] / (p["height_cm"] / 100) ** 2
    if adj < 0 and (bmi < 20 or p["age"] < 18):
        adj = 0.0  # alacsony testsúlynál vagy fiatalkorúnál nincs kalóriadeficit
    avg = tdee * (1 + adj)
    train_days = min(max(p["weekly_sessions"], 0), 7)
    floor = max(base, 1500 if p["sex"] == "M" else 1200)
    bonus = conf.v("train_bonus_kcal")
    r50 = lambda x: rint(max(x, floor) / 50) * 50
    kcal_train, kcal_rest = r50(avg + bonus * (7 - train_days) / 7), r50(avg - bonus * train_days / 7)
    protein = rint(p["weight_kg"] * g["protein"] / 5) * 5
    fat = rint(p["weight_kg"] * conf.v("fat_g_kg") / 5) * 5
    mid = (kcal_train + kcal_rest) / 2
    carbs = max(0, rint((mid - 4 * protein - 9 * fat) / 4 / 5) * 5)
    return {"bmr": rint(base), "tdee": rint(tdee), "kcal_train": kcal_train, "kcal_rest": kcal_rest,
            "protein_g": protein, "fat_g": fat, "carbs_g": carbs}


def riegel(t, d1, d2):
    return t * (d2 / d1) ** 1.06


def est_5k(distance_m, duration_s, avg_hr, max_hr, resting_hr=None):
    """5 km-es idő becslése egy futásból; könnyű futásnál a pulzustartalékkal felskálázva."""
    if avg_hr and avg_hr < 0.9 * max_hr:
        rest = resting_hr or conf.v("default_rest_hr")
        # a tempó lassabban nő, mint a pulzus: így egy valóban könnyű futás tempója a könnyű sávba esik
        scale = min(1.3, max(1.0, (0.93 * max_hr - rest) / max(1.0, avg_hr - rest)) ** 0.6)
        return 5000 / (distance_m / duration_s * scale)
    return riegel(duration_s, distance_m, 5000)


def pace_zones(t5k):
    """Tempótartományok mp/km-ben (gyors, lassú) az 5 km-es tempóból."""
    p = t5k / 5
    return {x["code"]: [rint(p * x["fast"]), rint(p * x["slow"])] for x in conf.items("pace_zones")}
