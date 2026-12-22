"""Profilból számolt célok: kalória, makrók, pulzus- és tempózónák."""
from .util import rint

ZONE_PCT_HRR = (0.5, 0.6, 0.7, 0.8, 0.9, 1.0)  # Karvonen, ha ismert a nyugalmi pulzus
ZONE_PCT_MAX = (0.53, 0.63, 0.73, 0.82, 0.91, 1.0)  # nyugalmi pulzus nélkül
KCAL_ADJ = {"fat_loss": -0.20, "muscle": 0.10, "strength": 0.05}
PROTEIN = {"fat_loss": 1.95, "muscle": 1.9, "strength": 1.8}


def est_max_hr(age):
    return 220 - age


def hr_bounds(max_hr, resting_hr=None):
    """Hat határ: Z1 = b0–b1, Z2 = b1–b2, …, Z5 = b4–b5."""
    if resting_hr:
        return [rint(resting_hr + p * (max_hr - resting_hr)) for p in ZONE_PCT_HRR]
    return [rint(p * max_hr) for p in ZONE_PCT_MAX]


def zone_of(hr, b):
    return 1 if hr < b[1] else 2 if hr < b[2] else 3 if hr < b[3] else 4 if hr < b[4] else 5


def bmr(sex, weight_kg, height_cm, age):
    return 10 * weight_kg + 6.25 * height_cm - 5 * age + (5 if sex == "M" else -161)


def activity_factor(sessions):
    return 1.3 if sessions <= 1 else 1.4 if sessions <= 3 else 1.5 if sessions <= 5 else 1.6


def targets(p):
    """p: sex, age, weight_kg, height_cm, weekly_sessions, primary_goal"""
    base = bmr(p["sex"], p["weight_kg"], p["height_cm"], p["age"])
    tdee = base * activity_factor(p["weekly_sessions"])
    goal = p["primary_goal"]
    adj = KCAL_ADJ.get(goal, 0.0)
    bmi = p["weight_kg"] / (p["height_cm"] / 100) ** 2
    if adj < 0 and (bmi < 20 or p["age"] < 18):
        adj = 0.0  # alacsony testsúlynál vagy fiatalkorúnál nincs kalóriadeficit
    avg = tdee * (1 + adj)
    train_days = min(max(p["weekly_sessions"], 0), 7)
    floor = max(base, 1500 if p["sex"] == "M" else 1200)
    r50 = lambda x: rint(max(x, floor) / 50) * 50
    kcal_train, kcal_rest = r50(avg + 200 * (7 - train_days) / 7), r50(avg - 200 * train_days / 7)
    protein = rint(p["weight_kg"] * PROTEIN.get(goal, 1.7) / 5) * 5
    fat = rint(p["weight_kg"] * 0.8 / 5) * 5
    mid = (kcal_train + kcal_rest) / 2
    carbs = max(0, rint((mid - 4 * protein - 9 * fat) / 4 / 5) * 5)
    return {"bmr": rint(base), "tdee": rint(tdee), "kcal_train": kcal_train, "kcal_rest": kcal_rest,
            "protein_g": protein, "fat_g": fat, "carbs_g": carbs}


def riegel(t, d1, d2):
    return t * (d2 / d1) ** 1.06


def est_5k(distance_m, duration_s, avg_hr, max_hr, resting_hr=None):
    """5 km-es idő becslése egy futásból; könnyű futásnál a pulzustartalékkal felskálázva."""
    if avg_hr and avg_hr < 0.9 * max_hr:
        rest = resting_hr or 60
        scale = min(1.35, max(1.0, (0.93 * max_hr - rest) / max(1.0, avg_hr - rest)))
        return 5000 / (distance_m / duration_s * scale)
    return riegel(duration_s, distance_m, 5000)


def pace_zones(t5k):
    """Tempótartományok mp/km-ben (gyors, lassú) az 5 km-es tempóból."""
    p = t5k / 5
    f = {"recovery": (1.40, 1.55), "easy": (1.25, 1.40), "long": (1.28, 1.42), "tempo": (1.06, 1.12),
         "interval": (0.96, 1.01), "rep": (0.90, 0.95)}
    return {k: [rint(p * a), rint(p * b)] for k, (a, b) in f.items()}
