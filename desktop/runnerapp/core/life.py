"""Hétköznapok: ünnepek, szünetek, futóruha az időjáráshoz, ételötletek, cipők és a rákérdezések."""
import datetime as dt

from . import conf, nutrition
from .util import add_days, day, days_between, mean, num, pace, rint, rnd

MONTHS = ("jan.", "febr.", "márc.", "ápr.", "máj.", "jún.", "júl.", "aug.", "szept.", "okt.", "nov.", "dec.")
FIXED = {(1, 1): "Újév", (3, 15): "Nemzeti ünnep", (5, 1): "A munka ünnepe", (8, 20): "Szent István ünnepe", (10, 23): "Nemzeti ünnep", (11, 1): "Mindenszentek", (12, 24): "Szenteste", (12, 25): "Karácsony", (12, 26): "Karácsony", (12, 31): "Szilveszter"}
SOFT = ("LIGHT", "RETURN")
PIECES = {"Tojás, egész": 55, "Főtt tojás": 55, "Pirítós (toast) kenyér": 30, "Tortilla lap, búza": 62, "Túró Rudi": 30, "Pufasztott rizs szelet": 9, "Abonett": 7}  # ezeket egészben eszi az ember


def hu_date(d):
    d = day(d)
    return f"{MONTHS[d.month - 1]} {d.day}."


def easter(y):
    """Húsvétvasárnap (Gergely-naptár)."""
    a, b, c = y % 19, y // 100, y % 100
    h = (19 * a + b - b // 4 - (b - (b + 8) // 25 + 1) // 3 + 15) % 30
    k = (32 + 2 * (b % 4) + 2 * (c // 4) - h - c % 4) % 7
    m = (a + 11 * h + 22 * k) // 451
    n = h + k - 7 * m + 114
    return dt.date(y, n // 31, n % 31 + 1).isoformat()


def holiday(date):
    """Magyar ünnepnap neve vagy None."""
    d = day(date)
    moving = {-2: "Nagypéntek", 0: "Húsvét", 1: "Húsvéthétfő", 49: "Pünkösd", 50: "Pünkösdhétfő"}
    return FIXED.get((d.month, d.day)) or moving.get(days_between(easter(d.year), date))


def holidays(start, end):
    return [{"date": d, "name": n} for d in (add_days(start, i) for i in range(days_between(start, end) + 1)) if (n := holiday(d))]


def day_break(date, breaks):
    """Az adott napra érvényes időszak: átfedésnél a később kezdődő."""
    return max((b for b in breaks if b["date_from"] <= date <= b["date_to"]), key=lambda b: (b["date_from"], b["mode"]), default=None)


def day_factor(date, breaks):
    """(mód, szorzó): OFF 0; LIGHT, MORE a beállított arány; RETURN fokozatosan ér fel a teljes mennyiségre."""
    b = day_break(date, breaks)
    if not b:
        return "", 1.0
    m = b["mode"]
    if m == "OFF":
        return m, 0.0
    if m == "LIGHT":
        return m, conf.v("light_pct") / 100
    if m == "MORE":
        return m, conf.v("more_pct") / 100
    lo = conf.v("return_pct") / 100
    return m, lo + (1 - lo) * days_between(b["date_from"], date) / max(1, days_between(b["date_from"], b["date_to"]))


# --- időjárás és futás előtti tanács ---
def weather_at(i):
    """Az Open-Meteo órás válaszából a t (Unix-idő, mp) körüli időjárás; None, ha azt az órát nem fedi le. i: hourly, t"""
    h = i["hourly"]
    ts = h.get("time") or []
    k = min(range(len(ts)), key=lambda n: abs(ts[n] - i["t"]), default=None)
    if k is None or abs(ts[k] - i["t"]) > 3600:
        return None
    at = lambda name, n=k: (h.get(name) or [])[n] if n < len(h.get(name) or []) else None
    if at("temperature_2m") is None:
        return None
    pct = [x for x in (at("precipitation_probability"), at("precipitation_probability", k + 1)) if x is not None]
    return {"temp": at("temperature_2m"), "feels": at("apparent_temperature"), "wind": at("wind_speed_10m"), "rain_pct": max(pct) if pct else None, "rain": at("precipitation")}


DAY_PARTS = (("Délelőtt", 0, 12), ("Délután", 12, 18), ("Este", 18, 24))


def day_weather(i):
    """A nap hátralévő része: meddig melegszik, és délelőtt, délután, este várható-e eső. None, ha nincs adat.
    i: hourly, t, offset (a helyi idő eltérése mp-ben)"""
    h, off = i["hourly"], i.get("offset") or 0
    col = lambda name: h.get(name) or []
    at = lambda name, k: col(name)[k] if k < len(col(name)) and col(name)[k] is not None else 0.0
    today_, temps = (int(i["t"]) + off) // 86400, col("temperature_2m")
    hours = [(k, (int(x) + off) // 3600 % 24) for k, x in enumerate(col("time")) if (int(x) + off) // 86400 == today_ and x + 3600 > i["t"] and k < len(temps) and temps[k] is not None]
    if not hours:
        return None
    pct, mm, snow = (lambda k: at("precipitation_probability", k)), (lambda k: at("precipitation", k)), (lambda k: at("snowfall", k))
    wet = lambda k: pct(k) >= conf.v("rain_pct") or mm(k) >= 0.1
    now, (kmax, hmax), kmin = temps[hours[0][0]], max(hours, key=lambda x: (temps[x[0]], -x[1])), min(hours, key=lambda x: (temps[x[0]], x[1]))[0]
    lines, parts, rains = [], [], []
    if rint(temps[kmax]) > rint(now):
        lines.append(f"Napközben {num(temps[kmax], 0)} fokig melegszik, {hmax} óra körül.")
    elif rint(temps[kmin]) < rint(now):
        lines.append(f"Később {num(temps[kmin], 0)} fokig hűl.")
    for name, a, b in DAY_PARTS:
        ks = [x for x in hours if a <= x[1] < b]
        if not ks:
            continue
        k, hh = max(ks, key=lambda x: (pct(x[0]), mm(x[0]), -x[1]))
        rain = any(wet(x[0]) for x in ks)
        what = "havazás" if any(wet(x[0]) and snow(x[0]) > 0 for x in ks) else "eső"
        parts.append({"name": name, "wet": rain, "pct": pct(k), "hour": hh, "mm": rnd(sum(mm(x[0]) for x in ks), 1)})
        if not rain:
            rains.append(f"{name} nem várható eső.")
        else:
            sure = pct(k) >= 60 or sum(mm(x[0]) for x in ks) >= 1
            verb = f"{what} várható" if sure else ("havazhat" if what == "havazás" else "eshet az eső")
            rains.append(f"{name} {verb}, a legnagyobb esély {num(pct(k), 0)} százalék, {hh} óra körül." if pct(k) else f"{name} {verb}.")
    if any(p["wet"] for p in parts):
        lines += rains
    else:
        lines.append("Ma már nem várható eső." if hours[0][1] >= 12 else "Ma nem várható eső.")
    # futni szárazon, reggel 6 és este 9 között a legjobb
    day_hours, tip = [x for x in hours if 6 <= x[1] < 21], None
    if day_hours and any(wet(x[0]) for x in day_hours):
        if not wet(day_hours[0][0]):
            first = next(x[1] for x in day_hours if wet(x[0]))
            tip = f"Futni {first} óra előtt érdemes, még az eső előtt." if first - day_hours[0][1] >= 1 else None
        else:
            last = max(x[1] for x in day_hours if wet(x[0]))
            tip = f"Futni {last + 1} óra után érdemes, addigra kisebb az eső esélye." if last < 20 else None
    return {"max": temps[kmax], "min": temps[kmin], "parts": parts, "lines": lines, "tip": tip}


def outfit(i):
    """i: now {temp, feels, wind, rain_pct, rain}, past [{date, temp, feels, feel (-1 fázott, 0 jó, 1 melege volt)}] időrendben, today, name, plan, day (day_weather)"""
    now, past = i["now"], [p for p in i.get("past") or [] if p.get("temp") is not None]
    feels = now["temp"] if now.get("feels") is None else now["feels"]
    of = lambda p: p["temp"] if p.get("feels") is None else p["feels"]
    near = [p["feel"] for p in past if p.get("feel") is not None and abs(of(p) - feels) <= 8][-5:]
    shift = rnd(mean(near) * conf.v("feel_step_c"), 1) if near else 0.0
    kits = sorted(conf.items("outfits"), key=lambda x: x["max_c"])
    pick = lambda t: next((k for k in kits if t + shift <= k["max_c"]), kits[-1])
    kit = pick(feels)
    wind = "erős széllel" if (now.get("wind") or 0) >= 30 else "szeles" if (now.get("wind") or 0) >= 18 else ""
    felt = f", de {num(feels, 0)} foknak érződik" if rint(feels) != rint(now["temp"]) else ""
    lines = [f"Most {num(now['temp'], 0)} fok van{felt}{', ' + wind if wind else ''}."]
    day_ = i.get("day") or {}
    lines += day_.get("lines") or []
    if past:
        p = past[-1]
        gone = days_between(p["date"], i["today"])
        when = "Tegnap" if gone == 1 else "Ma korábban" if gone == 0 else f"Legutóbb ({hu_date(p['date'])})"
        diff, was = rint(feels - of(p)), pick(of(p))
        layers = int(kit["layers"] - was["layers"])
        word = lambda n: "egy réteggel" if n == 1 else f"{n} réteggel"
        less = f"{word(-layers)} kevesebb elég" if layers < 0 else f"{word(layers)} több kell" if layers > 0 else "ugyanannyi réteg jó lesz"
        change = f"most {abs(diff)} fokkal {'melegebb' if diff > 0 else 'hidegebb'} van" if diff else "most is hasonló az idő"
        felt = {1: ", és meleged volt", -1: ", és fáztál", 0: ", és jó volt a ruhád"}.get(p.get("feel"), "")
        lines.append(f"{when} {num(of(p), 0)} foknak érződött{felt}; {change}, {less}.")
    lines.append(f"Vegyél fel: {kit['name']}.")
    if day_ and pick(feels + day_["max"] - now["temp"])["layers"] < kit["layers"]:
        lines.append(f"Ha a legmelegebb órákban indulsz, elég ennyi: {pick(feels + day_['max'] - now['temp'])['name']}.")
    if near and abs(shift) >= 0.5:
        lines.append("Ezt a korábbi visszajelzéseidhez igazítottam: " + ("általában meleged szokott lenni." if shift > 0 else "általában fázni szoktál."))
    if (now.get("rain") or 0) > 0 or (now.get("rain_pct") or 0) >= conf.v("rain_pct"):
        lines.append("Esik, vigyél vékony esőkabátot és sapkát." if (now.get("rain") or 0) > 0 else f"{num(now['rain_pct'], 0)}% eséllyel eső jön, egy vékony esőkabát jól jöhet.")
    if now["temp"] <= 1:
        lines.append("Lehet csúszós szakasz, ott vegyél vissza a tempóból.")
    if feels >= conf.v("hot_c"):
        lines.append("Meleg van: vigyél vizet, keress árnyékot, és fuss lassabban a szokásosnál.")
    if day_.get("tip"):
        lines.append(day_["tip"])
    if i.get("plan"):
        lines.append(f"A mai terv: {i['plan']}.")
    hi = f"Szia{' ' + i['name'] if i.get('name') else ''}! "
    return {"kit": kit["name"], "layers": int(kit["layers"]), "shift": shift, "lines": lines, "speech": hi + " ".join(lines) + " Jó futást!"}


# --- ételötletek ---
def _parts(idea, by):
    """[(étel, gramm)] vagy None, ha valamelyik hozzávaló nincs meg vagy tiltott."""
    out = []
    for x in idea["items"].split("|"):
        g, _, n = x.strip().partition(" ")
        f = by.get(n.strip())
        if not f or not f.get("allowed", 1) or not g.isdigit() or int(g) < 1:
            return None
        out.append((f, float(g)))
    return out or None


def _scaled(idea, parts, kcal):
    t = nutrition.total([{"food": f, "grams": g} for f, g in parts])["kcal"]
    k = min(1.8, max(0.5, kcal / t)) if t > 0 else 1.0
    items = []
    for f, g in parts:
        s = PIECES.get(f["name"], 5)
        items.append({"food": f, "grams": float(max(1, rint(g * k / s)) * s)})
    return {"code": idea["code"], "name": idea["name"], "items": [{"food_id": x["food"]["id"], "name": x["food"]["name"], "grams": x["grams"]} for x in items], "totals": nutrition.total(items)}


def _ideas(foods, slot):
    by = {f["name"]: f for f in foods}
    return [(i, p) for i in conf.items("meal_ideas") if slot in [s.strip() for s in i["slot"].split("|")] and (p := _parts(i, by))]


def slot_kcal(slot, kcal):
    """Az étkezés része a napi célból."""
    ss = {x["code"]: max(0.0, x["share"]) for x in conf.items("meal_slots")}
    part = ss.get(slot) or 10
    return kcal * part / max(1.0, sum(ss.values()))


def meal_idea(i):
    """Egy ötlet egy étkezésre. i: foods, slot, kcal (az étkezésé), seed, exclude [kódok]"""
    xs = _ideas(i["foods"], i["slot"])
    xs = [x for x in xs if x[0]["code"] not in (i.get("exclude") or [])] or xs
    if not xs:
        return None
    idea, parts = xs[(i["seed"] * 7919 + 17) % 2147483648 % len(xs)]
    return {"slot": i["slot"], **_scaled(idea, parts, i["kcal"])}


def day_ideas(i):
    """Teljes nap ötletekből, a napi célhoz méretezve. i: foods, kcal, protein, seed"""
    opts = [(s["code"], xs) for s in conf.items("meal_slots") if s["share"] > 0 and (xs := _ideas(i["foods"], s["code"]))]
    if not opts:
        return None
    share = {s["code"]: s["share"] for s in conf.items("meal_slots")}
    whole = sum(share[c] for c, _ in opts)
    x, best = (i["seed"] * 7919 + 17) % 2147483648, None
    for _ in range(40):
        meals, used = [], set()
        for slot, xs in opts:
            free = [y for y in xs if y[0]["code"] not in used] or xs
            x = (x * 1103515245 + 12345) % 2147483648
            idea, parts = free[(x // 65536) % len(free)]
            used.add(idea["code"])
            meals.append({"slot": slot, **_scaled(idea, parts, i["kcal"] * share[slot] / whole)})
        t = {k: rnd(sum(m["totals"][k] for m in meals), 1) for k in meals[0]["totals"]}
        err = max(abs(t["kcal"] - i["kcal"]) / i["kcal"], max(0.0, i["protein"] * 0.9 - t["protein"]) / max(1.0, i["protein"]))
        if best is None or err < best[0]:
            best = (err, {"meals": meals, "totals": t})
        if err <= 0.05:
            break
    return best[1]


# --- cipők ---
def shoe(i):
    """i: name, start_km, runs [{date, distance_m, duration_s, walk}] időrendben -> km, runs, lines (dicséret és rekordok), milestone"""
    rs, step = i["runs"], conf.v("shoe_step_km")
    km = (i.get("start_km") or 0) + sum(r["distance_m"] for r in rs) / 1000
    out = {"km": rnd(km, 1), "runs": len(rs), "lines": [], "milestone": None}
    if not rs:
        out["lines"].append("Ezzel a cipővel még nem futottál itt. Az első közös kör rád vár!")
        return out
    out["lines"].append(f"Ebben a cipőben már {num(km)} km van, {len(rs)} alkalommal húztad fel. Szép munka!")
    done = int(km // step) * step
    if done > 0:
        if km - rs[-1]["distance_m"] / 1000 < done:
            out["milestone"] = rnd(done)
            out["lines"].insert(0, f"Átlépted a {num(done, 0)} km-t ebben a cipőben. Gratulálok!")
        out["lines"].append(f"{num(done + step - km)} km múlva jön a {num(done + step, 0)}.")
    runs = [r for r in rs if not r.get("walk")]
    if runs:
        a = max(runs, key=lambda r: r["distance_m"])
        out["lines"].append(f"Ebben futottad: {num(a['distance_m'] / 1000)} km, {hu_date(a['date'])} Ez a cipő leghosszabb útja.")
    fast = [r for r in runs if r["distance_m"] >= 3000 and r["duration_s"] > 0]
    if len(fast) > 1:
        b = min(fast, key=lambda r: r["duration_s"] / r["distance_m"])
        out["lines"].append(f"A leggyorsabb futása: {pace(b['duration_s'] / b['distance_m'] * 1000)} /km, {hu_date(b['date'])}")
    return out


# --- kérdések: mindig csak rákérdez, magától nem változtat ---
def questions(i):
    """i: today, freq (month/week/off), answered [kulcsok], last (utolsó mozgás napja), breaks, plan [{date, type, done}], since (a legrégebbi adat napja)
    -> [{key, kind, title, text}] fontossági sorrendben"""
    t, seen, breaks, out = i["today"], set(i["answered"]), i["breaks"], []
    ask = lambda key, kind, title, text, **kw: key not in seen and out.append({"key": key, "kind": kind, "title": title, "text": text, "date": kw.get("date")})
    here = day_break(t, breaks)
    last = i.get("last")
    gone = days_between(last, t) if last else 0
    away = bool(last) and gone >= conf.v("away_days")
    if away and not here:
        ask(f"away:{last}", "away", "Jó újra látni!", f"{gone} napja nem volt mozgásod. Betegség vagy szünet miatt maradt ki? Kérsz egy könnyebb visszatérést?")
    if i["freq"] != "off" and i.get("since") and not (here and here["mode"] == "OFF"):
        start = add_days(t, -day(t).weekday()) if i["freq"] == "week" else t[:8] + "01"
        if i["since"] < start:
            ask(f"plan:{start}", "plan", "Új hét, új terv?" if i["freq"] == "week" else "Új hónap, új terv?", "Marad az eddigi terv, vagy változtatsz valamin?")
    missed = [d for d in i["plan"] if d["type"] != "REST" and not d["done"] and 0 < days_between(d["date"], t) <= day(t).weekday() and day_factor(d["date"], breaks)[0] != "OFF"]
    if missed and not away:
        d = missed[-1]
        ask(f"missed:{d['date']}", "missed", "Kimaradt egy edzés", f"A(z) {hu_date(d['date'])} edzés kimaradt, ez belefér. Átrendezzem a hét hátralévő részét?", date=d["date"])
    soon = [h for h in holidays(t, add_days(t, 10)) if not day_break(h["date"], breaks) and any(d["date"] == h["date"] and d["type"] != "REST" and not d["done"] for d in i["plan"])]
    if soon:
        h = soon[0]
        ask(f"holiday:{h['date']}", "holiday", f"Jön: {h['name']}", f"{hu_date(h['date'])} ünnepnap, és edzés van rá tervezve. Marad így, vagy legyen pihenő vagy könnyebb időszak?", date=h["date"])
    return out
