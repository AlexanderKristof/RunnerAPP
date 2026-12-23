"""A /shared/seed JSON-jainak előállítása a szöveges forrásokból.

Használat:  python shared/tools/build_seed.py

A gyakorlatok animációi saját rajzok (tools/poses.txt): két kulcspóz ízületi koordinátákkal.
A free-exercise-db képeit szándékosan nem használjuk, mert a jogállásuk tisztázatlan.
"""
import json, pathlib, sys, uuid

ROOT = pathlib.Path(__file__).resolve().parents[1]
TOOLS, SEED = ROOT / "tools", ROOT / "seed"
NS = uuid.UUID("6f6b6f73-7275-6e6e-6572-617070000001")
SEED_TIME = "2025-01-01T00:00:00.000000Z"


def uid(kind, key):
    return str(uuid.uuid5(NS, f"{kind}:{key}"))


def base(kind, key):
    return {"id": uid(kind, key), "updated_at": SEED_TIME, "deleted": 0}


def lines(name):
    for raw in (TOOLS / name).read_text("utf-8").splitlines():
        if raw.strip() and not raw.startswith("#"):
            yield raw.strip()


EQUIPMENT = [  # kód, név, megvan-e, megjegyzés
    ("bodyweight", "Saját testsúly", 1, ""), ("dumbbell", "Kézisúlyzó", 1, "12 kg"),
    ("pullup_bar", "Húzódzkodó", 1, ""), ("dip_bar", "Tolódzkodó", 1, ""),
    ("band", "Gumiszalag", 1, "sárga"), ("bench", "Állítható pad", 0, ""),
    ("barbell", "Rúd", 0, ""), ("kettlebell", "Kettlebell", 0, ""), ("cable", "Csiga", 0, ""),
    ("machine", "Gép", 0, ""), ("rope", "Ugrókötél", 0, ""), ("box", "Ugródoboz", 0, ""),
    ("ab_wheel", "Haskerék", 0, ""),
]


def build_exercises():
    fam = {}
    for l in lines("families.txt"):
        k, steps, errs = l.split(">")
        fam[k] = ([s.strip() for s in steps.split(" / ")], [s.strip() for s in errs.split(" / ")])
    out = []
    for l in lines("exercises.txt"):
        slug, name, en, prim, sec, eq, pat, diff, meas, uni, anim, f, setup = l.split("|")
        steps, errs = fam[f]
        js = lambda s, sep=",": json.dumps([x for x in s.split(sep) if x], ensure_ascii=False)
        out.append({**base("exercise", slug), "slug": slug, "name": name, "name_en": en,
                    "primary_muscles": js(prim), "secondary_muscles": js(sec), "equipment": js(eq, "+"),
                    "pattern": pat, "difficulty": int(diff), "measure_type": meas, "unilateral": int(uni),
                    "instructions": json.dumps([setup] + [s + "." for s in steps], ensure_ascii=False),
                    "common_mistakes": json.dumps(errs, ensure_ascii=False),
                    "anim": anim, "is_custom": 0})
    return out


def build_poses():
    """név;kellékek;póz1;póz2 – póz: fej váll könyök kéz csípő térd boka [könyök2 kéz2] [térd2 boka2], x,y 0–100, y lefelé."""
    out = {}
    for l in lines("poses.txt"):
        name, props, *frames = l.split(";")
        fr = [[[float(v) for v in p.split(",")] for p in f.split()] for f in frames]
        assert len(fr) == 2 and len(fr[0]) == len(fr[1]) and len(fr[0]) in (7, 11), name
        out[name] = {"props": [p for p in props.split("+") if p], "frames": fr}
    return out


def build_foods():
    out, cat, seen = [], "", set()
    for l in lines("foods.txt"):
        if l[0] == "[":
            cat = l.strip("[]"); continue
        n, *nums, label = l.split(";")
        assert n not in seen, n
        seen.add(n)
        k, p, c, f, fi, s, g = map(float, nums)
        out.append({**base("food", n), "name": n, "category": cat, "kcal_100g": k, "protein_100g": p,
                    "carbs_100g": c, "fat_100g": f, "fiber_100g": fi, "salt_100g": s, "barcode": None,
                    "source": "SEED", "default_portion_g": g, "portion_label": label, "favorite": 0, "allowed": 1})
    return out


# (slug, sorozat, min, max, RIR, pihenő mp, megjegyzés) – időre mérteknél min/max másodperc
T = {
    "A": ("Otthoni teljes test A", "Az egész tested egy edzésben, otthoni eszközökkel", [
        ("goblet-squat", 3, 15, 20, 2, 90, ""), ("pull-up", 3, 3, 10, 2, 120, "max − 2 ismétlés"),
        ("push-up", 3, 8, 25, 2, 90, "max − 2 ismétlés"), ("db-one-arm-row", 2, 12, 15, 2, 75, "karonként"),
        ("db-single-leg-rdl", 2, 10, 10, 2, 75, "lábanként"), ("db-one-arm-press", 2, 10, 12, 2, 75, "karonként"),
        ("band-pull-apart", 2, 15, 20, 2, 45, ""), ("plank", 2, 40, 60, 1, 45, "másodperc")]),
    "B": ("Otthoni teljes test B", "Az A edzés párja, más gyakorlatokkal", [
        ("bulgarian-split-squat", 3, 10, 12, 2, 90, "lábanként"), ("dip", 3, 3, 15, 2, 120, "max − 2 ismétlés"),
        ("chin-up", 3, 3, 10, 2, 120, "max − 2 ismétlés"), ("single-leg-glute-bridge", 3, 12, 12, 2, 60, "lábanként"),
        ("sliding-leg-curl", 2, 8, 10, 2, 75, ""), ("db-one-arm-lateral-raise", 2, 10, 12, 2, 60, "karonként"),
        ("band-face-pull", 2, 15, 20, 2, 45, ""), ("hanging-knee-raise", 2, 10, 15, 2, 60, "")]),
    "PUSH": ("Tolónap – mell, váll, tricepsz", "Tolós gyakorlatok (push)", [
        ("push-up", 3, 10, 25, 2, 90, ""), ("dip", 3, 5, 15, 2, 120, ""), ("db-shoulder-press", 3, 8, 12, 2, 90, ""),
        ("db-floor-press", 3, 10, 15, 2, 90, ""), ("db-lateral-raise", 3, 12, 15, 2, 60, ""), ("overhead-triceps", 2, 10, 15, 2, 60, "")]),
    "PULL": ("Húzónap – hát, bicepsz", "Húzós gyakorlatok (pull)", [
        ("pull-up", 4, 3, 10, 2, 120, ""), ("db-one-arm-row", 3, 10, 15, 2, 75, "karonként"), ("inverted-row", 3, 8, 15, 2, 90, ""),
        ("band-face-pull", 3, 15, 20, 2, 45, ""), ("db-curl", 3, 10, 12, 2, 60, ""), ("dead-hang", 2, 30, 45, 1, 60, "másodperc")]),
    "LEGS": ("Lábnap – comb, far, vádli", "Csak láb (legs)", [
        ("goblet-squat", 4, 12, 20, 2, 90, ""), ("db-rdl", 3, 10, 15, 2, 90, ""), ("db-bulgarian-split-squat", 3, 8, 12, 2, 90, "lábanként"),
        ("sliding-leg-curl", 3, 8, 12, 2, 75, ""), ("single-leg-calf-raise", 3, 12, 20, 2, 45, "lábanként"), ("side-plank", 2, 30, 45, 1, 45, "másodperc, oldalanként")]),
    "UPPER": ("Felsőtest – mell, hát, váll, kar", "Az alsótest edzés párja", [
        ("pull-up", 3, 3, 10, 2, 120, ""), ("push-up", 3, 10, 25, 2, 90, ""), ("db-one-arm-row", 3, 10, 15, 2, 75, "karonként"),
        ("db-shoulder-press", 3, 8, 12, 2, 90, ""), ("band-pull-apart", 2, 15, 20, 2, 45, ""), ("db-curl", 2, 10, 12, 2, 60, ""), ("overhead-triceps", 2, 10, 15, 2, 60, "")]),
    "LOWER": ("Alsótest – comb, far, has", "A felsőtest edzés párja", [
        ("db-bulgarian-split-squat", 3, 8, 12, 2, 90, "lábanként"), ("db-rdl", 3, 10, 15, 2, 90, ""), ("goblet-squat", 3, 15, 20, 2, 90, ""),
        ("single-leg-glute-bridge", 3, 12, 15, 2, 60, "lábanként"), ("standing-calf-raise", 3, 15, 25, 2, 45, ""), ("hanging-knee-raise", 3, 10, 15, 2, 60, "")]),
}

M = {
    "R1": ("Tojás pirítóssal", "breakfast", [("Tojás, egész", 165), ("Pirítós (toast) kenyér", 60), ("Paradicsom", 100), ("Paprika, TV", 80)]),
    "R2": ("Rántotta tortillában, görög joghurt", "breakfast", [("Tojás, egész", 110), ("Tortilla lap, búza", 62), ("Napraforgóolaj", 5), ("Görög joghurt 0%", 150)]),
    "T": ("Skyr banánnal", "snack1", [("Skyr natúr", 250), ("Banán", 120)]),
    "E1": ("Csirkemell rizzsel", "lunch", [("Csirkemell filé, nyers", 200), ("Fehér rizs, nyers", 80), ("Brokkoli", 150), ("Olívaolaj", 10)]),
    "E2": ("Csirkemell burgonyával", "lunch", [("Csirkemell filé, nyers", 200), ("Burgonya, nyers", 350), ("Mexikói zöldségkeverék", 150), ("Olívaolaj", 10)]),
    "U": ("Tonhalas tortilla", "snack2", [("Tonhal sós lében, lecsöpögtetve", 130), ("Tortilla lap, búza", 62), ("Jégsaláta", 50), ("Paradicsom", 80)]),
    "V1": ("Csirkemell burgonyával, salátával", "dinner", [("Csirkemell filé, nyers", 150), ("Burgonya, nyers", 300), ("Fejes saláta", 100)]),
    "V2": ("Túró banánnal és pirítóssal", "dinner", [("Túró, zsírszegény", 250), ("Banán", 120), ("Pirítós (toast) kenyér", 30)]),
    "V3": ("Tonhal rizzsel", "dinner", [("Tonhal sós lében, lecsöpögtetve", 130), ("Fehér rizs, nyers", 70), ("Wok zöldségkeverék", 200), ("Olívaolaj", 5)]),
}

# Futótervek: hetente a futások; km a heti alap-kilométer arányában (frac) vagy fix szakaszokkal
RUN_PLANS = [
    {"id": "base", "name": "Alap-állóképesség", "weeks": 8, "goal": "endurance", "note": "Főleg Z2, lassan növekvő hosszú futás, minden 4. hét könnyebb.",
     "week": [{"type": "EASY", "frac": 0.3}, {"type": "EASY", "frac": 0.3, "strides": 4}, {"type": "LONG", "frac": 0.4}], "growth": 0.07, "cutback_every": 4},
    {"id": "5k", "name": "5 km javítás", "weeks": 8, "goal": "speed", "note": "Heti egy intervall és egy tempófutás könnyű kilométerekkel.",
     "week": [{"type": "INTERVAL", "frac": 0.25, "sets": [["6x400", 90], ["5x1000", 120], ["8x400", 90], ["4x800", 120]]}, {"type": "TEMPO", "frac": 0.25}, {"type": "EASY", "frac": 0.2}, {"type": "LONG", "frac": 0.3}], "growth": 0.05, "cutback_every": 4},
    {"id": "10k", "name": "10 km felkészülés", "weeks": 10, "goal": "race", "note": "Hosszabb tempófutások, 1 km-es ismétlések és hosszú futás.",
     "week": [{"type": "INTERVAL", "frac": 0.2, "sets": [["5x1000", 120], ["6x800", 105], ["4x1200", 120]]}, {"type": "TEMPO", "frac": 0.25}, {"type": "EASY", "frac": 0.2}, {"type": "LONG", "frac": 0.35}], "growth": 0.07, "cutback_every": 4},
]


def main():
    ex, foods = build_exercises(), build_foods()
    exid = {e["slug"]: e["id"] for e in ex}; fid = {f["name"]: f["id"] for f in foods}
    poses = build_poses()
    missing = {e["anim"] for e in ex} - set(poses)
    assert not missing, missing
    wt, ti, mt, mi = [], [], [], []
    for code, (name, note, items) in T.items():
        t = {**base("template", code), "name": name, "note": note}; wt.append(t)
        for n, (slug, s, lo, hi, rir, rest, nt) in enumerate(items):
            ti.append({**base("template_item", f"{code}:{n}"), "template_id": t["id"], "exercise_id": exid[slug], "position": n,
                       "sets": s, "rep_min": lo, "rep_max": hi, "rir": rir, "rest_s": rest, "superset_group": None, "note": nt})
    for code, (name, slot, items) in M.items():
        t = {**base("meal_template", code), "code": code, "name": name, "slot": slot}; mt.append(t)
        for n, (f, g) in enumerate(items):
            mi.append({**base("meal_template_item", f"{code}:{n}"), "meal_template_id": t["id"], "food_id": fid[f], "grams": g})
    eq = [{**base("equipment", c), "code": c, "name": n, "owned": o, "note": nt} for c, n, o, nt in EQUIPMENT]
    SEED.mkdir(exist_ok=True)
    for name, data in {
        "exercises": {"exercises": ex}, "foods": {"foods": foods},
        "templates": {"equipment": eq, "workout_templates": wt, "template_items": ti, "meal_templates": mt, "meal_template_items": mi},
        "run_plans": RUN_PLANS, "poses": poses,
        "defaults": {"sex": "M", "age": 22, "height_cm": 183, "weight_kg": 90, "max_hr": 198, "z2": [125, 145], "kcal_rest": 2100, "kcal_train": 2300,
                     "protein_g": 175, "mode": "BOTH", "primary_goal": "fat_loss", "secondary_goals": ["endurance"],
                     "available_days": [1, 2, 3, 4, 6], "minutes_per_day": 60, "weekly_sessions": 3},
    }.items():
        (SEED / f"{name}.json").write_text(json.dumps(data, ensure_ascii=False, indent=1) + "\n", "utf-8")
    print(len(ex), "gyakorlat,", len(foods), "étel,", len(poses), "animáció")


if __name__ == "__main__":
    sys.exit(main())
