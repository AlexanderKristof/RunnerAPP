"""Futás elemzése pontokból.

Pont: {"t": mp a rajttól, "lat", "lon", "alt"?, "hr"?, "cad"?, "seg"?}. A `seg` szünet után nő:
két különböző szegmens közti időt és távot nem számoljuk.
"""
import base64
import gzip
import json
import math

from . import conf
from .profile import riegel, zone_of
from .util import mean, rnd, sd, slope

COLS = ("t", "lat", "lon", "alt", "hr", "cad", "seg")
MAX_STRIDE = 2.2  # m; ekkorát hosszú távon senki sem lép


def pack(points):
    """Pontok -> base64(gzip(oszlopos JSON)) – ez megy a run_points.data mezőbe."""
    d = {"v": 1, **{c: [p.get(c) for p in points] for c in COLS}}
    return base64.b64encode(gzip.compress(json.dumps(d, separators=(",", ":")).encode(), mtime=0)).decode()


def unpack(data):
    d = json.loads(gzip.decompress(base64.b64decode(data)))
    cols = [c for c in COLS if c in d]
    return [dict(zip(cols, v)) for v in zip(*[d[c] for c in cols])]


def haversine(la1, lo1, la2, lo2):
    r = math.pi / 180
    a = math.sin((la2 - la1) * r / 2) ** 2 + math.cos(la1 * r) * math.cos(la2 * r) * math.sin((lo2 - lo1) * r / 2) ** 2
    return 2 * 6371000 * math.asin(min(1.0, math.sqrt(a)))


def series(points):
    """Aktív idő és megtett táv minden pontnál, plusz ±10 mp-es ablakkal simított sebesség."""
    at, d = [0.0], [0.0]
    for a, b in zip(points, points[1:]):
        same = (a.get("seg") or 0) == (b.get("seg") or 0)
        at.append(at[-1] + (max(0.0, b["t"] - a["t"]) if same else 0.0))
        d.append(d[-1] + (haversine(a["lat"], a["lon"], b["lat"], b["lon"]) if same else 0.0))
    v, lo, hi, n = [], 0, 0, len(points)
    for i in range(n):
        while at[i] - at[lo] > 10:
            lo += 1
        while hi + 1 < n and at[hi + 1] - at[i] <= 10:
            hi += 1
        span = at[hi] - at[lo]
        v.append((d[hi] - d[lo]) / span if span > 0 else 0.0)
    return at, d, v


def _interp(xs, ys, x, i=1):
    """ys értéke x-nél a növekvő xs mentén; i: innen keres."""
    i = max(1, i)
    while i < len(xs) - 1 and xs[i] < x:
        i += 1
    span = xs[i] - xs[i - 1]
    f = (x - xs[i - 1]) / span if span > 0 else 0.0
    return ys[i - 1] + f * (ys[i] - ys[i - 1]), i


def _avg(points, at, key, t0, t1):
    """Idővel súlyozott átlag a [t0, t1] aktív időszakban."""
    s = w = 0.0
    for i in range(1, len(points)):
        x = points[i].get(key)
        if x and at[i] > t0 and at[i - 1] < t1:
            q = min(at[i], t1) - max(at[i - 1], t0)
            s += x * q
            w += q
    return s / w if w > 0 else None


def splits(points, at, d, v):
    out, total, i, t0, k = [], d[-1], 1, 0.0, 0
    stand = conf.v("stand_kmh") / 3.6
    while k * 1000 < total:
        end = min((k + 1) * 1000.0, total)
        if end - k * 1000 < 50 and k > 0:
            break
        t1, i = _interp(d, at, end, i)
        out.append({"km": k + 1, "distance_m": rnd(end - k * 1000, 1), "duration_s": rnd(t1 - t0, 1),
                    "avg_hr": rnd(_avg(points, at, "hr", t0, t1), 1), "avg_cadence": rnd(_avg(points, at, "cad", t0, t1), 1)})
        part = [j for j in range(1, len(points)) if t0 < at[j] <= t1]
        alts = [points[j].get("alt") for j in part]
        out[-1].update(stand_s=rnd(sum(at[j] - at[j - 1] for j in part if v[j] < stand), 1), gain_m=rnd(climb(alts), 1), loss_m=rnd(climb([a if a is None else -a for a in alts]), 1))
        t0 = t1
        k += 1
    return out


def split_pace(s):
    return s["duration_s"] / s["distance_m"] * 1000


def best_effort(at, d, dist):
    """A leggyorsabb `dist` méteres szakasz ideje, vagy None."""
    if d[-1] < dist:
        return None
    best, j = None, 1
    for i in range(len(d)):
        if d[i] + dist > d[-1]:
            break
        t, j = _interp(d, at, d[i] + dist, j)
        if best is None or t - at[i] < best:
            best = t - at[i]
    return best


def _windows(points, at, d, length):
    """Csúszó ablakok legalább `length` mp-cel: [(kezdet, vég, átlag, a közepes lépés sebessége)] m/s-ban. Szünet és hosszú kiesés fölött nem lép át."""
    out, j = [], 0
    for i in range(len(points)):
        j = max(j, i)
        while j + 1 < len(points) and (at[j] - at[i] < length or j - i < 3):
            j += 1
        span = at[j] - at[i]
        if span < length or j - i < 3:
            break
        if span > max(30.0, 1.5 * length) or (points[i].get("seg") or 0) != (points[j].get("seg") or 0):
            continue
        steps = sorted((d[k] - d[k - 1]) / (at[k] - at[k - 1]) for k in range(i + 1, j + 1) if at[k] > at[k - 1]) if length <= 10 else []
        mean_v = (d[j] - d[i]) / span
        out.append((at[i], at[j], mean_v, steps[len(steps) // 2] if steps else mean_v))
    return out


SETTLE_S = 15.0  # mp; a rögzítő szűrője indulás után utoléri a valódi helyet, és ez addig a valósnál gyorsabbnak látszik


def top_speed(points, at, d, sport="run"):
    """(legnagyobb elért sebesség km/h-ban vagy None, gyanúsan gyors-e). Az 5 mp-ig tartott sebesség számít; egy-egy GPS-ugrás nem,
    a futva nem hihető, tartósan gyors szakasz (kerékpár, autó) pedig az egész mérést gyanússá teszi."""
    if sport in ("treadmill", "swim"):
        return None, False
    lim = conf.v("top_bike_kmh" if sport == "bike" else "top_run_kmh") / 3.6
    n, step = len(points), [0.0] + [b - a for a, b in zip(d, d[1:])]
    over = lambda i: at[i] > at[i - 1] and step[i] / (at[i] - at[i - 1]) > lim
    for i in range(1, n - 1):  # egyetlen kiugró GPS-pont (oda és vissza): az egyenes út számít helyette
        if over(i) and over(i + 1):
            a, b = points[i - 1], points[i + 1]
            x = haversine(a["lat"], a["lon"], b["lat"], b["lon"])
            if x / (at[i + 1] - at[i - 1]) <= lim:
                step[i] = step[i + 1] = x / 2
    d, slow = [0.0], [0.0]
    for i in range(1, n):
        d.append(d[-1] + step[i])
        slow.append(slow[-1] + (0.0 if over(i) else step[i]))  # a hosszabb ablakokat egy ugrás ne húzza fel
    ws = _windows(points, at, d, 5.0)
    bad = [(a, b) for a, b, m, s in ws if min(m, s) > lim]
    odd, t, end = False, 0.0, -1.0
    for a, b in bad:  # mennyi ideig ment a határ fölött
        t += b - max(a, end)
        end = b
    odd = t >= 20
    if sport != "bike":
        for length, key in ((60.0, "top_run_min_kmh"), (600.0, "top_run_long_kmh")):
            odd = odd or any(m > conf.v(key) / 3.6 for _, _, m, _ in _windows(points, at, slow, length))
    if odd:
        return None, True
    jumps = [((at[i - 1] + at[i]) / 2) for i in range(1, n) if over(i)]
    starts = [at[i] for i in range(n) if i == 0 or (points[i].get("seg") or 0) != (points[i - 1].get("seg") or 0)]
    best, k, z = 0.0, 0, 0
    for a, b, m, s in ws:  # az ugrást érintő ablak nem mérvadó, és indulás vagy szünet után a GPS-simításnak is be kell állnia
        while z + 1 < len(starts) and starts[z + 1] <= a:
            z += 1
        if a - starts[z] < SETTLE_S:
            continue
        while k < len(jumps) and jumps[k] < a:
            k += 1
        if not (k < len(jumps) and jumps[k] <= b):
            best = max(best, min(m, s))
    return (rnd(best * 3.6, 1) if best > 0 else None), False


def clean_alt(points):
    """(pontok, megbízhatatlan-e a magasság). A GPS magassága olykor egy pillanat alatt métereket ugrik, utána más szinten folytatódik.
    A kis ugrást eltolásként kivesszük; ha összesen sok, az egész görbe használhatatlan, és inkább nincs magasság, mint kitalált emelkedő."""
    out, last, off, total = [], None, 0.0, 0.0
    for p in points:
        if p.get("alt") is not None:
            if last:
                dh = p["alt"] - last["alt"]
                if abs(dh) > max(2.5, 3.0 * (p["t"] - last["t"])):
                    off -= dh
                    total += abs(dh)
            last = p
            p = {**p, "alt": p["alt"] + off}
        out.append(p)
    return ([{**p, "alt": None} for p in points], True) if total >= ALT_JUMPS_M else (out if total else points, False)


ALT_JUMPS_M = 20.0  # ennyi méternyi ugrás fölött a GPS-magasság nem használható


def climb(alts):
    """Összes emelkedés; ellentett magasságokkal az összes lejtés."""
    alts = [a for a in alts if a is not None]
    if len(alts) < 2:
        return None
    n, pre = len(alts), [0.0]
    for a in alts:
        pre.append(pre[-1] + a)
    sm = [(pre[min(n, i + 8)] - pre[max(0, i - 7)]) / (min(n, i + 8) - max(0, i - 7)) for i in range(n)]
    gain, ref = 0.0, sm[0]
    for a in sm:  # 2 m-es hiszterézis a GPS-magasság zaja ellen
        if a > ref + 2:
            gain += a - ref
            ref = a
        elif a < ref - 2:
            ref = a
    return gain


def segments(at, d, v):
    """Futás / séta / állás szakaszok; a 10 mp-nél rövidebbek az előzőbe olvadnak."""
    out, stand, walk = [], conf.v("stand_kmh") / 3.6, conf.v("walk_kmh") / 3.6
    for i in range(1, len(at)):
        if at[i] <= at[i - 1]:
            continue
        kind = "stand" if v[i] < stand else "walk" if v[i] < walk else "run"
        if out and out[-1]["kind"] == kind:
            out[-1]["end_s"], out[-1]["d1"] = at[i], d[i]
        else:
            out.append({"kind": kind, "start_s": at[i - 1], "end_s": at[i], "d0": d[i - 1], "d1": d[i]})
    merged = []
    for s in out:
        if merged and (s["end_s"] - s["start_s"] < 10 or merged[-1]["kind"] == s["kind"]):
            merged[-1]["end_s"], merged[-1]["d1"] = s["end_s"], s["d1"]
        else:
            merged.append(dict(s))
    return [{"kind": s["kind"], "start_s": rnd(s["start_s"], 1), "end_s": rnd(s["end_s"], 1),
             "distance_m": rnd(s["d1"] - s["d0"], 1)} for s in merged]


def intervals(points, at, d, v):
    """Gyors ismétlések automatikus felismerése: a sebességeket két csoportra bontja (gyors/lassú), és a váltakozást keresi.
    A séta–futás váltakozást is megtalálja; hogy melyik, azt a futástípus felismerése dönti el."""
    stand = conf.v("stand_kmh") / 3.6
    xs = [(v[i], at[i] - at[i - 1]) for i in range(1, len(at)) if at[i] > at[i - 1] and v[i] >= stand]
    if not xs:
        return []
    lo, hi = min(x for x, _ in xs), max(x for x, _ in xs)
    for _ in range(25):
        mid = (lo + hi) / 2
        a = b = wa = wb = 0.0
        for x, w in xs:
            if x < mid:
                a += x * w
                wa += w
            else:
                b += x * w
                wb += w
        if wa == 0 or wb == 0:
            return []
        lo, hi = a / wa, b / wb
    if hi / lo < conf.v("interval_ratio"):
        return []
    mid, raw = (lo + hi) / 2, []
    for i in range(1, len(at)):
        if at[i] <= at[i - 1]:
            continue
        fast = v[i] >= mid
        if raw and raw[-1][0] == fast:
            raw[-1][2], raw[-1][4] = at[i], d[i]
        else:
            raw.append([fast, at[i - 1], at[i], d[i - 1], d[i]])
    seg = []
    for r in raw:
        if seg and (r[2] - r[1] < 10 or seg[-1][0] == r[0]):
            seg[-1][2], seg[-1][4] = r[2], r[4]
        else:
            seg.append(list(r))
    reps = [r for r in seg if r[0] and r[2] - r[1] >= conf.v("interval_min_s")]
    if len(reps) < conf.v("interval_reps"):
        return []
    lens = [r[2] - r[1] for r in reps]
    span = reps[-1][2] - reps[0][1]
    if sd(lens) > 0.5 * mean(lens) or sum(lens) > 0.88 * span:  # néhány piros lámpa még nem intervall
        return []
    return [{"n": k + 1, "start_s": rnd(r[1], 1), "end_s": rnd(r[2], 1), "distance_m": rnd(r[4] - r[3], 1), "pace": rnd((r[2] - r[1]) / (r[4] - r[3]) * 1000, 1),
             "avg_hr": rnd(_avg(points, at, "hr", r[1], r[2]), 1)} for k, r in enumerate(reps)]


HR_MIN = 0.5  # ennél kisebb lefedettségnél a pulzus még nem jellemzi a futást


def hr_coverage(points, at=None):
    """Az idő mekkora részére (0–1) van pulzus."""
    at = at or series(points)[0]
    return sum(at[i] - at[i - 1] for i in range(1, len(points)) if points[i].get("hr")) / at[-1] if len(points) > 1 and at[-1] > 0 else 0.0


def analyze(points, bounds, weight_kg=75.0, steps=None, kcal_factor=1.036, sport="run"):
    """Minden mutató egy futásról. bounds: a hat pulzuszóna-határ."""
    if len(points) < 2:
        return None
    at, d, v = series(points)
    dist, dur = d[-1], at[-1]
    if dur <= 0 or dist < 10:
        return None
    if hr_coverage(points, at) < HR_MIN:  # az óra adata részletekben érkezik: töredékből félrevezető átlag és zóna jönne ki
        points = [{**p, "hr": None} for p in points]
    points, alt_bad = clean_alt(points)
    n, STAND_MS, WALK_MS = len(points), conf.v("stand_kmh") / 3.6, conf.v("walk_kmh") / 3.6
    moving = walk = stand = z2_t = z2_d = 0.0
    zones = [0.0] * 5
    for i in range(1, n):
        q = at[i] - at[i - 1]
        if v[i] >= STAND_MS:
            moving += q
            if v[i] < WALK_MS:
                walk += q
        else:
            stand += q
        hr = points[i].get("hr")
        if hr:
            z = zone_of(hr, bounds)
            zones[z - 1] += q
            if z == 2 and at[i] > 300 and v[i] >= WALK_MS:
                z2_t += q
                z2_d += d[i] - d[i - 1]
    hrs = [p["hr"] for p in points if p.get("hr")]
    avg_hr, avg_cad = _avg(points, at, "hr", 0, dur), _avg(points, at, "cad", 0, dur)
    avg_cad = real_cadence(dist, moving, avg_cad)
    n_steps = real_steps(dist, steps) or (avg_cad * moving / 60 if avg_cad else None)
    decoupling = None
    if hrs and dur >= 1200:
        half = dur / 2
        dh, _ = _interp(at, d, half)
        h1, h2 = _avg(points, at, "hr", 0, half), _avg(points, at, "hr", half, dur)
        if h1 and h2:
            e1, e2 = dh / half / h1, (dist - dh) / (dur - half) / h2
            decoupling = (e1 - e2) / e1 * 100 if e1 > 0 else None
    sp = splits(points, at, d, v)
    full = [s for s in sp if s["distance_m"] >= 999]
    fast = min(full, key=lambda s: (s["duration_s"], s["km"]), default=None)
    slow = max(full, key=lambda s: (s["duration_s"], -s["km"]), default=None)
    be = {str(int(e)): rnd(best_effort(at, d, e), 1) for e in sorted(x["distance_m"] for x in conf.items("race_distances")) if 0 < e <= d[-1]}
    alts = [p.get("alt") for p in points]
    top, odd = top_speed(points, at, d, sport)
    return {
        "distance_m": rnd(dist, 1), "duration_s": rnd(dur, 1), "moving_time_s": rnd(moving, 1),
        "avg_pace": rnd(dur / dist * 1000, 1), "avg_hr": rnd(avg_hr, 1), "max_hr": max(hrs) if hrs else None,
        "avg_cadence": rnd(avg_cad, 1), "stride_m": rnd(dist / n_steps, 3) if n_steps else None,
        "elevation_gain_m": rnd(climb(alts), 1), "elevation_loss_m": rnd(climb([a if a is None else -a for a in alts]), 1), "kcal": rnd(kcal_factor * weight_kg * dist / 1000),
        "moving_pace": rnd(moving / dist * 1000, 1), "intervals": intervals(points, at, d, v),
        "pauses": [{"at_s": rnd(at[i], 1), "len_s": rnd(points[i]["t"] - points[i - 1]["t"], 1)} for i in range(1, n) if (points[i].get("seg") or 0) != (points[i - 1].get("seg") or 0)],
        "zones_s": [rnd(z, 1) for z in zones] if hrs else None,
        "decoupling": rnd(decoupling, 2), "z2_pace": rnd(z2_t / z2_d * 1000, 1) if z2_t >= 300 and z2_d > 0 else None,
        "efficiency": rnd(dist / dur * 60 / avg_hr, 4) if avg_hr else None,  # m/perc szívverésenként
        "walk_s": rnd(walk, 1), "stand_s": rnd(stand, 1), "splits": sp, "best_efforts": be,
        "fastest_km": fast["km"] if fast else None, "slowest_km": slow["km"] if slow else None,
        "segments": segments(at, d, v), "top_kmh": top, "odd": odd, "alt_bad": alt_bad,
    }


def real_steps(dist, steps):
    """Hiányos lépésadatból irreálisan hosszú lépés jönne ki (MAX_STRIDE fölött): azt inkább hiányzónak vesszük."""
    return steps if steps and dist / steps <= MAX_STRIDE else None


def real_cadence(dist, moving_s, cad):
    return cad if cad and moving_s and real_steps(dist, cad * moving_s / 60) else None


def proof(i, points):
    """Összeillenek-e a futás egymástól független adatai: {"level": "ok" | "likely" | "", "title", "text"}, vagy None, ha nincs mit mondani.
    Aminek ellentmondanak az adatok, arról nem ír semmit: a jelzés dicséret, a hiánya nem vád."""
    sport, watch = i["sport"], i["source"] != "MANUAL" or i.get("hr_matched")
    if sport not in ("run", "treadmill") or i.get("mock") or i.get("odd") or i["source"] == "GPX" or (sport == "run" and i["source"] == "MANUAL"):
        return None
    pts = points if sport == "run" and len(points) > 1 else []
    dur, dist, hr = i["duration_s"] or 0, i["distance_m"] or 0, i.get("avg_hr") if watch else None
    route, total, good, bad = False, 0.0, 0.0, 0.0
    if pts:
        at, d, v = series(pts)
        dur, dist, walk = at[-1], d[-1], conf.v("walk_kmh") / 3.6
        gaps = 0.0
        for k in range(1, len(pts)):
            q = at[k] - at[k - 1]
            gaps += q if q > 15 else 0
            if v[k] >= walk:
                total += q
                c = pts[k].get("cad")
                if c:
                    if 120 <= c <= 240 and v[k] * 60 / c <= MAX_STRIDE:
                        good += q
                    else:
                        bad += q
        route = gaps <= 0.1 * dur
    if dur < 300 or (sport == "run" and dist < 500) or (pts and total < 180):
        return None
    if good + bad > 0:
        if bad > 0.2 * (good + bad):
            return None
        steps = good >= 0.8 * total
    else:
        n = i.get("steps") or 0
        steps = 110 <= n / dur * 60 <= 240 and (dist < 10 or dist / n <= MAX_STRIDE)
    if hr and hr < i["hr_floor"]:
        return None
    if route and steps:
        return {"level": "ok", "title": "Igazolt futás", "text": "Az útvonalad és a lépéseid végig összeillenek" + (", és a pulzusod is futásra vall." if hr else ".")}
    if steps and hr:
        return {"level": "likely", "title": "Valószínű futás", "text": "A lépéseid és a pulzusod futásra vallanak. " + ("Beltérben" if sport == "treadmill" else "Teljes útvonal nélkül") + " ennél biztosabbat nem lehet mondani."}
    need = [n for n, x in (("útvonal", sport == "run" and not route), ("lépésszám", not steps), ("pulzus", sport == "treadmill" and not hr)) if x]
    return {"level": "", "title": "", "text": f"{'A „Valószínű futás”' if sport == 'treadmill' else 'Az „Igazolt futás”'} jelzéshez még hiányzik: {', '.join(need)}."}


def summary_only(run, bounds=None):
    """Mutatók pont nélküli (kézi, vagy útvonal nélkül importált) futáshoz."""
    dist, dur = run["distance_m"], run["duration_s"]
    steps = real_steps(dist, run.get("steps"))
    return {"distance_m": dist, "duration_s": dur, "moving_time_s": run.get("moving_time_s") or dur,
            "avg_pace": rnd(dur / dist * 1000, 1), "avg_hr": run.get("avg_hr"), "max_hr": run.get("max_hr"),
            "avg_cadence": real_cadence(dist, run.get("moving_time_s") or dur, run.get("avg_cadence")), "stride_m": rnd(dist / steps, 3) if steps else None,
            "elevation_gain_m": run.get("elevation_gain_m"), "kcal": run.get("kcal"), "zones_s": None, "decoupling": None, "z2_pace": None,
            "efficiency": rnd(dist / dur * 60 / run["avg_hr"], 4) if run.get("avg_hr") else None, "walk_s": 0.0, "stand_s": 0.0,
            "elevation_loss_m": None, "moving_pace": rnd((run.get("moving_time_s") or dur) / dist * 1000, 1), "intervals": [], "pauses": [],
            "splits": [], "best_efforts": {}, "fastest_km": None, "slowest_km": None, "segments": [], "top_kmh": None, "odd": False, "alt_bad": False}


def pace_at_hr(avg_pace, avg_hr, hr, resting_hr=None):
    """Várható tempó egy másik pulzuson: a sebesség a pulzustartalékkal arányos."""
    rest = resting_hr or conf.v("default_rest_hr")
    return avg_pace * max(1.0, avg_hr - rest) / max(1.0, hr - rest)


def predict(efforts):
    """Becsült versenyidők a legjobb szakaszokból: {táv: mp}. A 3 km feletti szakasz az irányadó."""
    e = {int(k): v for k, v in efforts.items()}
    base = {k: v for k, v in e.items() if k >= 3000} or {k: v for k, v in e.items() if k == 1000}
    if not base:
        return {}
    out = {str(int(x["distance_m"])): rnd(min(riegel(v, k, x["distance_m"]) for k, v in base.items())) for x in conf.items("race_distances") if x["predict"] and x["distance_m"] > 0}
    if 1000 in e and "1000" in out:
        out["1000"] = rnd(min(out["1000"], e[1000]))
    return out


def records(runs):
    """runs: [{id, start_time, metrics}] -> rekordok távonként, a leghosszabb futás (longest) és a legnagyobb sebesség (top)."""
    out = {}
    for r in runs:
        m = r["metrics"]
        for k, v in m["best_efforts"].items():
            if k not in out or v < out[k]["value"]:
                out[k] = {"value": v, "run_id": r["id"], "date": r["start_time"][:10]}
        if m.get("top_kmh") and ("top" not in out or m["top_kmh"] > out["top"]["value"]):
            out["top"] = {"value": m["top_kmh"], "run_id": r["id"], "date": r["start_time"][:10]}
        if "longest" not in out or m["distance_m"] > out["longest"]["value"]:
            out["longest"] = {"value": m["distance_m"], "run_id": r["id"], "date": r["start_time"][:10]}
    return out


def z2_trend(runs, today, weeks=8):
    """Z2-tempó változása mp/km hetente (negatív = gyorsulsz). runs: [{date, z2_pace}]"""
    from .util import days_between
    pts = [(days_between(r["date"], today), r["z2_pace"]) for r in runs if r.get("z2_pace")]
    pts = [(-a / 7, p) for a, p in pts if 0 <= a <= weeks * 7]
    if len(pts) < 3:
        return None
    return rnd(slope([x for x, _ in pts], [y for _, y in pts]), 2)


def resample(points, n=50):
    _, d, _ = series(points)
    out, i = [], 1
    for k in range(n):
        x = d[-1] * k / (n - 1)
        la, i = _interp(d, [p["lat"] for p in points], x, i)
        lo, _ = _interp(d, [p["lon"] for p in points], x, i)
        out.append((la, lo))
    return out, d[-1]


def same_route(a, b):
    """Azonos útvonal: hossz ±10%, és a megfelelő pontok átlagosan 60 m-en belül."""
    if len(a) < 2 or len(b) < 2:
        return False
    (pa, da), (pb, db_) = resample(a), resample(b)
    if min(da, db_) <= 0 or abs(da - db_) > 0.1 * max(da, db_):
        return False
    return mean([haversine(x[0], x[1], y[0], y[1]) for x, y in zip(pa, pb)]) <= 60


def load(metrics, run_type):
    """Edzésterhelés: perc × zónaszám; pulzus nélkül a típus szerinti becslés."""
    if metrics.get("zones_s") and sum(metrics["zones_s"]) > 0:
        return rnd(sum(z / 60 * (i + 1) for i, z in enumerate(metrics["zones_s"])), 1)
    return rnd(metrics["duration_s"] / 60 * conf.run_type(run_type)["load"], 1)
