"""Performance Coach: futásjelentés, napi tanácsok, heti/havi jelentés. Szabályalapú; minden tételnél ott a miért."""
from .profile import est_5k, pace_zones
from .run import pace_at_hr, split_pace, z2_trend
from .util import add_days, days_between, finding, mean, num, pace, rint, rnd

TYPE_HU = {"EASY": "könnyű futás", "TEMPO": "tempófutás", "INTERVAL": "intervall", "LONG": "hosszú futás", "RACE": "verseny", "RECOVERY": "regeneráló futás", "WALK": "séta"}
TARGET_ZONES = {"EASY": (1, 2), "RECOVERY": (1, 2), "LONG": (1, 2), "TEMPO": (3, 4)}
STEADY = ("EASY", "LONG", "RACE", "RECOVERY")  # tempónál és intervallnál a bemelegítés torzítaná a beosztást és a driftet


def acwr(loads, today):
    """Akut (7 nap) / krónikus (28 nap heti átlaga) terhelés. loads: [{date, load}]"""
    acute = chronic = 0.0
    first = None
    for x in loads:
        a = days_between(x["date"], today)
        if a < 0:
            continue
        first = a if first is None else max(first, a)
        if a < 7:
            acute += x["load"]
        if a < 28:
            chronic += x["load"]
    ok = first is not None and first >= 14 and chronic > 0  # két hétnél rövidebb múltból félrevezető lenne
    return {"acute": rnd(acute, 1), "chronic": rnd(chronic / 4, 1), "ratio": rnd(acute / (chronic / 4), 2) if ok else None}


def _similar(history, rtype, n=5):
    return [h for h in history if h["type"] == rtype][-n:]


def _walk(inp):
    """Séta: aktív pihenő; a futások összehasonlításába és rekordjaiba nem számít, a terhelésbe igen."""
    m, b = inp["metrics"], inp["bounds"]
    fs = []
    if inp.get("unwell"):
        fs.append(finding("SAFETY_UNWELL", "alert", "Fájdalmat vagy betegséget jeleztél: a következő napokban pihenj. Ha a tünet pár napon túl is megmarad, vagy erősödik, menj orvoshoz.",
                          "A mai naplóban bejelölted, hogy nem vagy jól."))
    z = m.get("zones_s")
    note = "A séta beszámít a heti terhelésbe, a futások átlagaiba és rekordjaiba nem."
    if z and sum(z) > 0:
        low = (z[0] + z[1]) / sum(z) * 100
        why = f"Az idő {rint(low)}%-a Z1–Z2-ben telt ({b[2]} ütés/perc alatt). {note}"
        if low >= 50:
            fs.append(finding("W_EASY", "good", "Jó aktív pihenő: a pulzusod végig alacsony maradt." if low >= 90 else "Jó aktív pihenő, többnyire alacsony pulzussal.", why))
        else:
            fs.append(finding("W_HARD", "info", "Ez a séta már edzésnek is beillik: a pulzusod többnyire a Z2 fölött volt. Ha pihenőnek szántad, menj lassabban.", why))
    else:
        fs.append(finding("W_DONE", "good", f"{num(m['distance_m'] / 1000)} km séta megvan.", note))
    return fs


def run_report(inp):
    """inp: type, date, metrics, bounds, resting_hr?, max_hr, history [{id, date, type, metrics}] időrendben (a mostani nélkül),
    records {táv: mp} (a mostani nélkül), unwell, loads [{date, load}] a mostanival, goal"""
    m, t, b, hist = inp["metrics"], inp["type"], inp["bounds"], inp["history"]
    if t == "WALK":
        return {"findings": _walk(inp), "next": None}
    fs = []
    sim = _similar(hist, t)
    walky = m["walk_s"] + m["stand_s"] > 0.15 * m["duration_s"]
    if inp.get("unwell"):
        fs.append(finding("SAFETY_UNWELL", "alert", "Fájdalmat vagy betegséget jeleztél: a következő napokban pihenj. Ha a tünet pár napon túl is megmarad, vagy erősödik, menj orvoshoz.",
                          "A mai naplóban bejelölted, hogy nem vagy jól."))

    # tempóbeosztás
    full = [s for s in m["splits"] if s["distance_m"] >= 999]
    if len(full) >= 4 and t in STEADY:
        first, last = mean([split_pace(s) for s in full[:2]]), mean([split_pace(s) for s in full[-2:]])
        d = last - first
        h1, h2 = full[0].get("avg_hr"), full[-1].get("avg_hr")
        hr_txt = f", közben a pulzusod {rint(h1)} → {rint(h2)} lett" if h1 and h2 else ""
        why = f"Első 2 km átlaga {pace(first)}/km, utolsó 2 km {pace(last)}/km."
        if d > 15:
            start = (first + last) / 2
            fs.append(finding("R_START_FAST", "warn", f"Túl gyorsan kezdtél: az első 2 km {rint(d)} mp/km-rel gyorsabb volt a végénél{hr_txt}. Kezdj {pace(start + 5)} körül, így végig tarthatod a {pace(start)} tempót.",
                              why + " Küszöb: 15 mp/km."))
        elif d < -5:
            fs.append(finding("R_NEG_SPLIT", "good", f"Szép beosztás: a végén {rint(-d)} mp/km-rel gyorsabb voltál, mint az elején.", why))
        else:
            fs.append(finding("R_EVEN", "good", "Egyenletes tempót futottál.", why + " Küszöb: 15 mp/km."))

    # zónafegyelem
    z = m.get("zones_s")
    if z and sum(z) > 0 and t in TARGET_ZONES:
        lo, hi = TARGET_ZONES[t]
        tot = sum(z)
        share = sum(z[lo - 1:hi]) / tot * 100
        above = sum(z[hi:]) / tot * 100
        rng = f"{b[lo - 1]}–{b[hi]}"
        why = f"Célzóna Z{lo}–Z{hi} ({rng} ütés/perc): {rint(share)}% benne, {rint(above)}% felette."
        if t != "TEMPO" and above > 50:
            mid = (b[1] + b[2]) / 2
            txt = "Lassíts, a könnyű futás legyen tényleg könnyű." if above > 80 else "Vegyél vissza egy zónát."
            if m.get("avg_hr"):
                p = pace_at_hr(m["avg_pace"], m["avg_hr"], mid, inp.get("resting_hr"))
                txt += f" A Z2 közepéhez ({rint(mid)}) nálad kb. {pace(p)}/km tartozik" + (", ezt futás–séta váltással tarthatod." if p > 510 else ".")
            fs.append(finding("R_ZONE_HIGH", "warn", txt, why + " Küszöb: 50%."))
        elif t == "TEMPO" and share < 40:
            fs.append(finding("R_TEMPO_OFF", "info", "A tempófutás " + ("túl erős volt: kicsit lassabban tovább bírnád." if above > 30 else "túl könnyű volt: a fő részben emeld a pulzust Z3–Z4-be."), why))
        elif share >= 70:
            fs.append(finding("R_ZONE_OK", "good", f"Jó zónafegyelem: az idő {rint(share)}%-a a célzónában telt.", why))

    # pulzusdrift
    dec = m.get("decoupling")
    if dec is not None and t in STEADY:
        why = f"A tempó/pulzus arány az első félidőhöz képest {num(dec)}%-kal romlott; 5% alatt jó."
        if dec > 5:
            fs.append(finding("R_DRIFT", "warn", "Magas pulzusdrift: még kevés az alapállóképesség, vagy meleg volt, vagy fáradt voltál. Tarts több Z2 futást, és igyál előtte eleget.", why))
        elif m["duration_s"] >= 1800:
            fs.append(finding("R_DRIFT_OK", "good", "Stabil maradt a pulzusod a tempóhoz képest.", why if dec > 0 else "A második félidőben nem romlott a tempó/pulzus arány; 5% alatt jó."))

    # aerob hatékonyság a korábbi hasonlókhoz képest
    prev = [h["metrics"]["z2_pace"] for h in sim if h["metrics"].get("z2_pace")]
    if m.get("z2_pace") and len(prev) >= 2:
        d = mean(prev) - m["z2_pace"]
        why = f"Z2-tempó most {pace(m['z2_pace'])}/km, az előző {len(prev)} hasonló futás átlaga {pace(mean(prev))}/km."
        if d >= 5:
            fs.append(finding("R_EFF_UP", "good", f"Fejlődik az állóképességed: azonos pulzuson {rint(d)} mp/km-rel gyorsabb voltál.", why))
        elif d <= -15:
            fs.append(finding("R_EFF_DOWN", "info", f"Azonos pulzuson most {rint(-d)} mp/km-rel lassabb voltál. Meleg, szintemelkedés vagy fáradtság is okozhatja.", why))
    effs = [h["metrics"]["efficiency"] for h in sim if h["metrics"].get("efficiency")]
    if m.get("efficiency") and not walky and len(effs) >= 3 and m["efficiency"] < 0.88 * mean(effs):
        fs.append(finding("SAFETY_HR", "alert", "Szokatlanul magas volt a pulzusod ehhez a tempóhoz. Tarts pihenőnapot, utána könnyű futás jöjjön; ha pihenés után is így marad, vagy panaszod van, kérj orvosi ellenőrzést.",
                          f"Méter/szívverés: {num(m['efficiency'], 2)}, az előző {len(effs)} hasonló futás átlaga {num(mean(effs), 2)}; küszöb: 12% romlás."))

    # kadencia, lépéshossz
    cads = [h["metrics"]["avg_cadence"] for h in sim if h["metrics"].get("avg_cadence")]
    if m.get("avg_cadence") and len(cads) >= 2 and t != "INTERVAL":
        d = m["avg_cadence"] - mean(cads)
        if abs(d) >= 3:
            st = f" Lépéshossz most {num(m['stride_m'], 2)} m." if m.get("stride_m") else ""
            fs.append(finding("R_CAD", "good" if d > 0 else "info", f"A kadenciád {rint(m['avg_cadence'])} lépés/perc, {num(abs(d), 0)} lépéssel {'magasabb' if d > 0 else 'alacsonyabb'} a szokásosnál.",
                              f"Az előző {len(cads)} hasonló futás átlaga {rint(mean(cads))}." + st))

    # séta
    if walky and t != "INTERVAL":
        fs.append(finding("R_WALK", "info", "Sokat sétáltál vagy álltál. Kezdj lassabban, vagy tervezz futás–séta váltást (pl. 4 perc futás, 1 perc séta).",
                          f"Séta {pace(m['walk_s'])}, állás {pace(m['stand_s'])} perc a {pace(m['duration_s'])} percből; küszöb: 15%."))

    # rekordok
    names = {"1000": "1 km", "5000": "5 km", "10000": "10 km"}
    for k, label in names.items():
        v, old = m["best_efforts"].get(k), inp["records"].get(k)
        if v and old and v < old:
            fs.append(finding("R_PR", "good", f"Új {label}-es rekord: {pace(v)}!", f"Az eddigi legjobb {pace(old)} volt."))

    order = {"alert": 0, "warn": 1, "good": 2, "info": 3}
    fs = sorted(enumerate(fs), key=lambda x: (order[x[1]["severity"]], x[0]))
    fs = [f for _, f in fs][:6]
    return {"findings": fs, "next": next_run(inp, any(f["severity"] == "alert" for f in fs))}


def next_run(inp, alert):
    m, t, b = inp["metrics"], inp["type"], inp["bounds"]
    allr = inp["history"] + [{"date": inp["date"], "type": t, "metrics": m}]
    recent = allr[-5:]
    avg_km = mean([r["metrics"]["distance_m"] for r in recent]) / 1000
    ratio = acwr(inp["loads"], inp["date"])["ratio"]
    if alert:
        return {"type": "REST", "distance_km": None, "pace": None, "hr": None, "text": "Következő: 1–2 pihenőnap, utána rövid könnyű futás.", "why": "Biztonsági jelzés a mostani futásnál."}
    longs = [r["date"] for r in allr if r["type"] == "LONG"]
    since_long = days_between(longs[-1], inp["date"]) if longs else 99
    dec = m.get("decoupling")
    if ratio is not None and ratio > 1.3:
        nt, why = "EASY", f"A 7 napos terhelésed a szokásos {num(ratio, 2)}-szorosa (biztonságos: 0,8–1,3)."
    elif t in ("TEMPO", "INTERVAL", "RACE", "LONG"):
        nt, why = "EASY", f"Kemény nap után könnyű jön: most {TYPE_HU[t]} volt."
    elif dec is not None and dec > 8:
        nt, why = "EASY", f"A pulzusdrift {num(dec)}% volt, előbb az alap erősödjön."
    elif since_long >= 6:
        nt, why = "LONG", "Legalább 6 napja nem volt hosszú futás." if longs else "Még nem volt hosszú futásod."
    elif inp.get("goal") in ("speed", "race", "sport"):
        nt, why = "TEMPO", "A gyorsasági célodhoz könnyű futás után jöhet minőségi edzés."
    else:
        nt, why = "EASY", "Az állóképességet a rendszeres Z2 futás építi."
    longest = max(r["metrics"]["distance_m"] for r in allr[-10:]) / 1000
    km = {"EASY": avg_km * 0.95, "LONG": min(longest * 1.1, avg_km * 1.5), "TEMPO": avg_km}[nt]
    km = max(2.0, rnd(km * 2) / 2)
    hr = [b[1], b[2]] if nt != "TEMPO" else [b[3] - 5, b[4] - 5]
    if m.get("avg_hr"):
        low = hr[0] if nt == "TEMPO" else (hr[0] + hr[1]) / 2  # könnyű futásnál a Z2 felső fele adja a tempót
        p = [rint(pace_at_hr(m["avg_pace"], m["avg_hr"], x, inp.get("resting_hr"))) for x in (hr[1], low)]
    else:
        p = pace_zones(est_5k(m["distance_m"], m["duration_s"], None, inp["max_hr"]))["tempo" if nt == "TEMPO" else "easy"]
    return {"type": nt, "distance_km": km, "pace": p, "hr": hr, "why": why,
            "text": f"Következő: {TYPE_HU[nt]}, {num(km)} km, {pace(p[0])}–{pace(p[1])}/km, pulzus {hr[0]}–{hr[1]}."}


def daily_advice(inp):
    """inp: today, runs [{id, date, type, distance_m, avg_cadence, avg_hr, z2_pace}], workouts [{date, sets}],
    daily [{date, resting_hr, sleep_min, unwell}], loads, log [{date, rule_id}] – 7 napon belül nem ismétli ugyanazt."""
    today, fs = inp["today"], []
    runs = [r for r in inp["runs"] if 0 <= days_between(r["date"], today)]
    ago = lambda x: days_between(x["date"], today)
    daily = [d for d in inp["daily"] if 0 <= ago(d) < 30]
    if any(d.get("unwell") for d in daily if ago(d) <= 1):
        fs.append(finding("SAFETY_UNWELL", "alert", "Nem vagy jól: ma pihenj. Tartós vagy erősödő tünetnél menj orvoshoz.", "A naplóban fájdalmat vagy betegséget jeleztél."))
    rhr = [d["resting_hr"] for d in daily if d.get("resting_hr") and ago(d) > 1]
    cur = [d["resting_hr"] for d in daily if d.get("resting_hr") and ago(d) <= 1]
    if cur and len(rhr) >= 5 and cur[-1] - mean(rhr) >= 7:
        fs.append(finding("A_RHR", "warn", "Magas a nyugalmi pulzusod: pihenőnap vagy könnyebb futás javasolt.", f"Most {rint(cur[-1])}, az elmúlt hetek átlaga {rint(mean(rhr))}; küszöb: +7."))
    km7 = sum(r["distance_m"] for r in runs if ago(r) < 7) / 1000
    prev7 = sum(r["distance_m"] for r in runs if 7 <= ago(r) < 14) / 1000
    if prev7 >= 5 and km7 > 1.15 * prev7:
        fs.append(finding("A_KM_JUMP", "warn", "Túl gyorsan nő a heti kilométered. A jövő héten tartsd a mostani szintet vagy kicsit alatta.",
                          f"Az utóbbi 7 nap {num(km7)} km, az előző 7 nap {num(prev7)} km (+{rint((km7 / prev7 - 1) * 100)}%); ajánlott: legfeljebb +10%."))
    ratio = acwr(inp["loads"], today)["ratio"]
    if ratio is not None and ratio > 1.3:
        fs.append(finding("A_ACWR", "warn", "Hirtelen megnőtt az összterhelésed, legyen most könnyebb pár nap.", f"Akut/krónikus arány {num(ratio, 2)}; biztonságos: 0,8–1,3."))
    streak, i = 0, 0
    hard = {r["date"][:10] for r in runs} | {w["date"][:10] for w in inp["workouts"] if w["sets"] >= 10}
    while add_days(today, -i) in hard or (i == 0 and add_days(today, -1) in hard):
        streak += add_days(today, -i) in hard
        i += 1
    if streak >= 4:
        fs.append(finding("A_RECOVERY", "warn", "Több napja nem volt pihenőnapod: iktass be egyet, az izom pihenés közben épül.", f"{streak} egymást követő edzésnap; javaslat: legfeljebb 3."))
    slp = [d["sleep_min"] for d in daily if d.get("sleep_min") and ago(d) < 7]
    if len(slp) >= 3 and mean(slp) < 390:
        fs.append(finding("A_SLEEP", "info", "Keveset alszol, ez rontja a regenerációt és a fogyást is. Célozz 7–9 órát.", f"Az utóbbi {len(slp)} mért éjszaka átlaga {num(mean(slp) / 60)} óra; küszöb: 6,5."))
    cads = [r["avg_cadence"] for r in runs if r.get("avg_cadence") and r["type"] != "INTERVAL"][-3:]
    if len(cads) == 3 and max(cads) < 160:
        fs.append(finding("A_CADENCE", "info", "Próbálj rövidebb, gyorsabb lépésekkel futni: az első cél +5 lépés/perc.", f"Az utolsó 3 futás kadenciája {', '.join(str(rint(c)) for c in cads)}; küszöb: 160."))
    tr = z2_trend(runs, today)
    if tr is not None and tr <= -1:
        fs.append(finding("A_EFF", "good", f"Működik az edzés: azonos pulzuson hetente kb. {num(-tr)} mp/km-rel gyorsulsz.", "A Z2-tempó trendje az utóbbi 8 hétben."))
    said = {x["rule_id"] for x in inp["log"] if 0 < days_between(x["date"], today) < 7}
    return [f for f in fs if f["severity"] == "alert" or f["rule"] not in said]


def period_report(inp):
    """Heti (days=7) vagy havi (days=30) jelentés. inp: date (utolsó nap), days, runs [{date, type, distance_m, duration_s, zones_s?, z2_pace?}],
    workouts [{date, sets, volume_kg}], loads, daily, food [{date, kcal, protein}], goal {primary_goal, kcal_train, kcal_rest, protein_g}"""
    end, n = inp["date"], inp["days"]
    within = lambda x, a=0: a <= days_between(x["date"], end) < a + n
    runs, wo = [r for r in inp["runs"] if within(r)], [w for w in inp["workouts"] if within(w)]
    daily, food = [d for d in inp["daily"] if within(d)], [f for f in inp["food"] if within(f)]
    km = sum(r["distance_m"] for r in runs) / 1000
    km_prev = sum(r["distance_m"] for r in inp["runs"] if within(r, n)) / 1000
    zones = [0.0] * 5
    for r in runs:
        for i, v in enumerate(r.get("zones_s") or []):
            zones[i] += v
    w_now = mean([d["weight_kg"] for d in daily if d.get("weight_kg")])
    w_prev = mean([d["weight_kg"] for d in inp["daily"] if within(d, n) and d.get("weight_kg")])
    kcal, prot = mean([f["kcal"] for f in food]), mean([f["protein"] for f in food])
    rhr = mean([d["resting_hr"] for d in daily if d.get("resting_hr")])
    rhr_prev = mean([d["resting_hr"] for d in inp["daily"] if within(d, n) and d.get("resting_hr")])
    slp = mean([d["sleep_min"] for d in daily if d.get("sleep_min")])
    bloat = mean([d["bloat_1_5"] for d in daily if d.get("bloat_1_5")])
    g, a = inp["goal"], acwr(inp["loads"], end)
    dw = (w_now - w_prev) / (n / 7) if w_now and w_prev else None  # kg/hét
    hu = "A héten" if n == 7 else "A hónapban"
    fs = [finding("P_SUM", "info", f"{hu} {len(runs)} futás ({num(km)} km) és {len(wo)} edzés volt.", f"Előző időszak: {num(km_prev)} km. Edzésvolumen: {num(sum(w['volume_kg'] for w in wo), 0)} kg, {sum(w['sets'] for w in wo)} sorozat.")]
    todo = []
    if any(d.get("unwell") for d in daily):
        fs.append(finding("SAFETY_UNWELL", "alert", "Volt nap, amikor nem voltál jól. Csak panaszmentesen építs tovább; tartós tünetnél menj orvoshoz.", "Napi napló."))
        todo.append("Pihenj, amíg teljesen jól nem vagy, utána könnyű héttel kezdj.")
    if a["ratio"] is not None:
        why = f"7 nap: {num(a['acute'], 0)}, 28 nap heti átlaga: {num(a['chronic'], 0)}; arány {num(a['ratio'], 2)}."
        if a["ratio"] > 1.3:
            fs.append(finding("P_ACWR_HIGH", "warn", "A terhelésed gyorsabban nőtt a biztonságosnál.", why + " Biztonságos: 0,8–1,3."))
            todo.append("Vegyél vissza kb. 20%-ot a terhelésből, minden futás legyen könnyű.")
        elif a["ratio"] < 0.8:
            fs.append(finding("P_ACWR_LOW", "info", "A szokásosnál kevesebbet edzettél.", why))
            todo.append("Térj vissza a szokásos edzésszámhoz, de ne pótold be egyszerre a kimaradtakat.")
        else:
            fs.append(finding("P_ACWR_OK", "good", "A terhelésed a biztonságos sávban van.", why))
    tz = sum(zones)
    if tz > 0 and (zones[0] + zones[1]) / tz < 0.65:
        fs.append(finding("P_POLAR", "warn", "Túl sok a közepes és erős futás.", f"Z1–Z2 az idő {rint((zones[0] + zones[1]) / tz * 100)}%-a; cél: kb. 80%."))
        todo.append("Legalább minden második futás maradjon végig Z2-ben.")
    if dw is not None:
        why = f"Átlagsúly {num(w_now)} kg, előtte {num(w_prev)} kg ({'+' if dw >= 0 else ''}{num(dw, 2)} kg/hét)."
        if g["primary_goal"] == "fat_loss":
            if dw < -0.01 * w_prev:
                fs.append(finding("P_WEIGHT_FAST", "warn", "Túl gyorsan fogysz, ez izomvesztéssel járhat.", why + " Ajánlott: legfeljebb heti 1%."))
                todo.append("Emeld a napi bevitelt 150–200 kcal-lal.")
            elif dw <= -0.2:
                fs.append(finding("P_WEIGHT_OK", "good", "Jó ütemben fogysz.", why))
            else:
                fs.append(finding("P_WEIGHT_STALL", "info", "A súlyod alig változott.", why))
                todo.append("Mérd pontosan az ételeket egy hétig; ha így sem mozdul, vegyél le napi 100–150 kcal-t.")
        else:
            fs.append(finding("P_WEIGHT", "info", "Testsúlytrend.", why))
    if prot is not None and len(food) >= min(4, n):
        target = (g["kcal_train"] + g["kcal_rest"]) / 2
        why = f"Napi átlag {rint(kcal)} kcal és {rint(prot)} g fehérje {len(food)} naplózott napból; cél {rint(target)} kcal és {g['protein_g']} g."
        if prot < 0.85 * g["protein_g"]:
            fs.append(finding("P_PROTEIN", "warn", "Kevés a fehérje.", why))
            todo.append(f"Egyél naponta kb. {rint((g['protein_g'] - prot) / 5) * 5} g-mal több fehérjét, pl. skyr vagy túró formájában.")
        elif abs(kcal - target) <= 0.07 * target:
            fs.append(finding("P_FOOD_OK", "good", "Az étrended a célon van.", why))
        else:
            fs.append(finding("P_KCAL", "info", "A kalóriabeviteled " + ("a cél felett" if kcal > target else "a cél alatt") + " volt.", why))
    if rhr and rhr_prev:
        d = rhr - rhr_prev
        why = f"Nyugalmi pulzus {num(rhr)}, előtte {num(rhr_prev)}."
        if d >= 4:
            fs.append(finding("P_RHR", "warn", "Emelkedik a nyugalmi pulzusod: fáradtságot jelezhet.", why))
            todo.append("Iktass be egy plusz pihenőnapot.")
        elif d <= -2:
            fs.append(finding("P_RHR_OK", "good", "Csökken a nyugalmi pulzusod, jól regenerálódsz.", why))
    if slp and slp < 420:
        fs.append(finding("P_SLEEP", "info", "Kevés az alvás.", f"Átlag {num(slp / 60)} óra; cél 7–9."))
        todo.append("Feküdj le 30 perccel korábban.")
    if bloat and bloat >= 3.5:
        fs.append(finding("P_BLOAT", "info", "Gyakran volt puffadásod: nézd meg, melyik ételek után jön.", f"Átlagpont {num(bloat)} az 5-ből."))
    if not todo:
        todo.append("Folytasd így: a jövő héten legfeljebb 10%-kal több kilométer jöhet.")
    return {"metrics": {"runs": len(runs), "km": rnd(km, 2), "km_prev": rnd(km_prev, 2), "zones_s": [rnd(z, 1) for z in zones], "workouts": len(wo),
                        "volume_kg": rnd(sum(w["volume_kg"] for w in wo), 1), "acwr": a, "weight_avg": rnd(w_now, 2), "weight_change_week": rnd(dw, 2),
                        "kcal_avg": rnd(kcal), "protein_avg": rnd(prot, 1), "resting_hr": rnd(rhr, 1), "sleep_min": rnd(slp), "bloat": rnd(bloat, 1)},
            "findings": fs, "todo": todo[:3]}
