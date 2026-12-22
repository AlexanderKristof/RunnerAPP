import json

from runnerapp.paths import shared_dir

SEED = shared_dir() / "seed"
load = lambda n: json.loads((SEED / f"{n}.json").read_text("utf-8"))
MUSCLES = {"chest", "lats", "upper_back", "front_delts", "side_delts", "rear_delts", "biceps", "triceps", "forearms", "abs",
           "obliques", "lower_back", "glutes", "quads", "hamstrings", "adductors", "calves"}


def test_exercises():
    ex, poses, eq = load("exercises")["exercises"], load("poses"), {e["code"] for e in load("templates")["equipment"]}
    assert len(ex) >= 150 and len({e["id"] for e in ex}) == len(ex)
    for e in ex:
        assert set(json.loads(e["primary_muscles"])) | set(json.loads(e["secondary_muscles"])) <= MUSCLES, e["slug"]
        assert json.loads(e["primary_muscles"]) and set(json.loads(e["equipment"])) <= eq
        assert 3 <= len(json.loads(e["instructions"])) <= 5 and json.loads(e["common_mistakes"])
        assert e["anim"] in poses and e["difficulty"] in (1, 2, 3)
        assert e["measure_type"] in ("reps", "weight", "time", "distance")


def test_body_map_covers_all_muscles():
    b = load("body")
    assert set(b["front"]) | set(b["back"]) == MUSCLES


def test_foods_energy_is_consistent():
    foods = load("foods")["foods"]
    assert len(foods) >= 300
    for f in foods:
        if any(w in f["name"] for w in ("bor", "sör", "Pálinka")) and f["category"] == "ital":
            continue
        e = 4 * f["protein_100g"] + 4 * f["carbs_100g"] + 9 * f["fat_100g"] + 2 * f["fiber_100g"]
        alt = e - 4 * f["fiber_100g"]  # ha a szénhidrát tartalmazza a rostot
        assert min(abs(e - f["kcal_100g"]), abs(alt - f["kcal_100g"])) <= max(25, 0.15 * f["kcal_100g"]), (f["name"], e)


def test_templates_reference_existing_rows():
    t = load("templates")
    ex, fd = {e["id"] for e in load("exercises")["exercises"]}, {f["id"] for f in load("foods")["foods"]}
    assert {i["exercise_id"] for i in t["template_items"]} <= ex
    assert {i["food_id"] for i in t["meal_template_items"]} <= fd
    assert {"R1", "R2", "T", "E1", "E2", "U", "V1", "V2", "V3"} == {m["code"] for m in t["meal_templates"]}
