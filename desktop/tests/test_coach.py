"""A Performance Coach próbája: az arany teszteset, a generált esetek ellentmondás-vizsgálata és a szabályregiszter épsége."""
import json
import pathlib
import re
import sys

import pytest

from runnerapp.core import api, coach, conf, rules, runfacts
from runnerapp.paths import shared_dir

sys.path.insert(0, str(pathlib.Path(__file__).resolve().parents[2] / "shared/tools"))
import scenarios as sc  # noqa: E402

GOLD = json.loads((shared_dir() / "testdata/run_2026-12-22.json").read_text("utf-8"))
RUNS = sc.runs()
OTHER = {"workout_report": sc.workouts(), "daily_advice": sc.days(), "food_report": sc.foods(), "food_week": sc.food_weeks(), "period_report": sc.periods()}


def test_arany_eset():
    r, f = coach.run_report(GOLD["input"]), runfacts.facts(GOLD["input"])
    by = {h["rule"]: h for h in r["findings"]}
    for e in GOLD["expected_findings"]:
        assert e["rule"] in by, e["what"]
        for c in e["contains"]:
            assert c in by[e["rule"]]["text"], (e["what"], by[e["rule"]]["text"])
    for k, x in GOLD["expected_facts"].items():
        v = rules.lookup(f, k.split("."))
        assert v == pytest.approx(x, abs=0.6) if isinstance(x, (int, float)) and not isinstance(x, bool) else v == x, k
    assert {h["section"] for h in r["findings"] if h["main"]} == {"good", "improve", "week", "food", "next"}
    assert by["R_START_FAST"]["at"] == {"km": 2, "from_s": 325, "to_s": 634}  # erre ugrik a grafikon


# amik együtt ellentmondanának
CLASH = [({"R_START_FAST", "R_POSITIVE"}, {"R_EVEN", "R_NEG_SPLIT"}), ({"R_ZONE_ALL", "R_ZONE_HIGH", "R_HOT", "R_HARDER", "R_HARDER_SAME", "R_HARDER_NP"}, {"R_ZONE_OK", "R_PLAN_OK", "R_FAST_OK"}), ({"R_FATIGUE", "R_DRIFT"}, {"R_DRIFT_OK", "X_KEEP"}), ({"R_EFF_UP", "R_FITTER"}, {"R_EFF_DOWN", "SAFETY_HR"}),
         ({"R_EASIER", "R_EASIER_NP"}, {"R_PLAN_OK", "R_HARDER", "R_HARDER_SAME"}), ({"R_ABORTED", "R_SHORT", "R_FAR"}, {"R_PLAN_OK"}), ({"K_REST"}, {"K_OK", "K_CHANGE", "X_START", "X_KEEP", "X_ZONE"}), ({"K_OK"}, {"K_HARD", "K_OVER", "K_TOO_MANY"}), ({"R_CAD_UP"}, {"R_CAD_DOWN", "R_CAD_LOW"}), ({"R_REPS_EVEN"}, {"R_REPS_FADE", "R_REPS_MIX"}),
         ({"SAFETY_UNWELL"}, {"X_NEXT", "K_OK", "R_FITTER_"}), ({"W_EASY"}, {"W_HARD"}), ({"A_OK"}, {"A_RHR", "A_ACWR", "A_SLEEP", "A_RECOVERY", "SAFETY_UNWELL_D"}), ({"E_ON"}, {"E_OVER", "E_UNDER", "E_PROT_LOW"}), ({"G_KCAL_OK"}, {"G_KCAL_OVER", "G_KCAL_UNDER"}), ({"P_ACWR_OK"}, {"P_ACWR_HIGH", "P_ACWR_LOW"}), ({"P_KEEP"}, {"P_ACWR_HIGH", "P_KM_JUMP", "SAFETY_UNWELL_P"})]
BAD = re.compile(r"None|nan|inf\b|[{}\[\]|]|  |\.\.|-0(?![,\d])|–-")


def check(fs, extra=()):
    ids = [f["rule"] for f in fs]
    for a, b in CLASH:
        assert not (a & set(ids) and b & set(ids)), (a & set(ids), b & set(ids))
    for f in fs:
        assert f["text"] and f["why"], f["rule"]
        assert f["severity"] in rules.ORDER and f["section"] in ("good", "improve", "week", "food", "next", "missing")
    for t in [x for f in fs for x in (f["text"], f["why"], f["todo"] or "")] + list(extra):
        assert not BAD.search(t), t
    shown = [f for f in fs if f["main"] and f["section"] in ("good", "improve")]
    assert len(shown) <= conf.v("show_top")


@pytest.mark.parametrize("name", RUNS)
def test_futas(name):
    r = api.call("run_report", RUNS[name])
    check(r["findings"], [r["title"], *(x["text"] for x in r["numbers"]), *(x["why"] for x in r["numbers"])])
    main = {f["section"] for f in r["findings"] if f["main"]}
    assert r["title"] and r["numbers"] and main & {"good", "improve", "next"}
    walk = RUNS[name]["type"] in ("WALK", "BIKE", "SWIM") or name in ("too_fast", "belt_bare")
    assert (r["next"] is None) == walk and {"week", "food"} <= main
    n = r["next"]
    if n and n["type"] != "REST":
        assert n["pace"][0] < n["pace"][1] and n["hr"][0] < n["hr"][1] and n["distance_km"] >= 2
    dur = (r.get("numbers") and RUNS[name].get("metrics") or {}).get("duration_s", 1e9)
    assert all(f["at"]["to_s"] > f["at"]["from_s"] >= 0 and f["at"]["to_s"] <= dur + 1 for f in r["findings"] if f["at"])


@pytest.mark.parametrize("fn,name", [(f, n) for f, x in OTHER.items() for n in x])
def test_mas_modulok(fn, name):
    r = api.call(fn, OTHER[fn][name])
    fs = r if isinstance(r, list) else r["findings"]
    assert fs
    check(fs, () if isinstance(r, list) else [r["title"]])


def test_hianyos_adat_egyesevel():
    """Bármelyik adat hiányozhat: hiba nélkül lefut, és amit lehet, megmond."""
    for name in ("fatigue", "intervals_fade", "hilly", "w_easy"):
        i = api._with_metrics(RUNS[name])
        for k in [k for k in i if k not in ("type", "date", "metrics", "bounds", "max_hr")]:
            assert api.call("run_report", {x: v for x, v in i.items() if x != k and x != "points"})["title"], (name, k)
        for k in [k for k in i["metrics"] if k not in ("distance_m", "duration_s")]:
            assert api.call("run_report", {**{x: v for x, v in i.items() if x != "points"}, "metrics": {x: v for x, v in i["metrics"].items() if x != k}})["title"], (name, k)


def test_minden_szabaly_megszolal():
    seen = set()
    for fn, xs in {"run_report": RUNS, **OTHER}.items():
        for i in xs.values():
            r = api.call(fn, i)
            seen |= {f["rule"] for f in (r if isinstance(r, list) else r["findings"])}
    assert not {r["id"] for r in rules.RULES if r["section"] not in ("title", "numbers")} - seen


def test_regiszter():
    ids = [r["id"] for r in rules.RULES]
    assert len(ids) == len(set(ids))
    for r in rules.RULES:
        assert r["severity"] in rules.ORDER and r["text"] and set(r["scope"].split()) <= {"run", "walk", "sport", "workout", "daily", "food", "foodweek", "period"}, r["id"]
        assert set(r.get("unless", "").split()) <= set(ids), r["id"]
        for k in re.findall(r"cfg\.(\w+)", json.dumps(r, ensure_ascii=False)):
            assert k in conf.SPEC["values"], (r["id"], k)


def test_kuszob_atallithato():
    i = RUNS["fast_start"]
    has = lambda r, k: any(f["rule"] == k for f in r["findings"])
    assert has(api.call("run_report", i), "R_POSITIVE")
    r = api.call("run_report", {**i, "config": {"values": {"even_s": 20, "show_top": 3}}})
    assert sum(f["main"] and f["section"] in ("good", "improve") for f in r["findings"]) <= 3
    assert conf.v("even_s") == 6  # a felülírás csak arra a hívásra szólt
    low = {"values": {"cadence_low": 150}}
    assert has(api.call("run_report", {**RUNS["low_cadence"], "history": []}), "R_CAD_LOW") and not has(api.call("run_report", {**RUNS["low_cadence"], "history": [], "config": low}), "R_CAD_LOW")


def test_szemelyes_alapszint():
    """Akinek a nagy gyorsulás-lassulás a szokása, annál a határ is máshol van."""
    def hist(d):
        return [{**h, "metrics": {**h["metrics"], "splits": sc.splits(*[(400 + k * d, 138) for k in range(5)])}} for h in RUNS["easy"]["history"]]
    f = lambda d: runfacts.facts(api._with_metrics({**RUNS["fast_start"], "history": hist(d)}))["pacing"]["limit"]
    assert f(1) < f(9)


def test_nem_ismetli_magat():
    texts = {api.call("run_report", {**RUNS["easy"], "date": d})["findings"][k]["text"] for d in ("2026-06-26", "2026-06-27", "2026-06-28") for k in range(4)}
    assert len(texts) > 4
