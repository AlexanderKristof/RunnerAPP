"""Opcionális AI-magyarázat a felhasználó saját Claude API-kulcsával. Csak összesített mutatók mennek ki, GPS-útvonal soha."""
from .core.util import rint, rnd
from .store import Store, dumps, js, local_date, today

SYSTEM = ("Egy hobbisportoló futó- és erőedzője vagy. A felhasználói üzenet elején JSON-ban megkapod a már kiszámolt, összesített mutatókat és a szabályalapú elemző megállapításait. "
          "Magyarul, tegezve, közvetlenül írj. Csak a kapott számokra támaszkodj; ha egy kérdéshez hiányzik adat, mondd meg, mi hiányzik. A tempó mp/km-ben van, a szövegben perc:mp/km alakban írd. "
          "Legfeljebb 150 szó, sima szöveg, markdown és felsorolásjelek nélkül. Fájdalomnál, betegségnél vagy tartósan szokatlan pulzusnál pihenést és orvosi vizsgálatot javasolj, edzést ne.")
EXPLAIN = "Foglald össze ezt a jelentést: mi a legfontosabb tanulság, miért, és mit csináljak legközelebb?"


class AiError(Exception):
    pass


def report_context(r: dict) -> dict:
    return {"jelentes": r["scope"], "datum": r["date"], "mutatok": js(r["metrics"]), "megallapitasok": js(r["findings"])}


def overview(st: Store) -> dict:
    s, g = st.snapshot(), None
    if s.goal:
        g = {k: s.goal[k] for k in ("primary_goal", "mode", "kcal_train", "kcal_rest", "protein_g")} | {"verseny": js(s.goal["target_event"])}
    runs = [{"datum": local_date(r["start_time"]), "tipus": r["run_type"], "tav_m": rint(m["distance_m"]), "tempo": rnd(m["avg_pace"]), "pulzus": m["avg_hr"], "z2_tempo": m["z2_pace"], "drift_szazalek": m["decoupling"]} for r in s.runs[:8] for m in [s.metrics(r)]]
    return {"ma": today(), "cel": g, "pulzuszona_hatarok": s.bounds, "becsult_5km_mp": rint(s.est_5k()), "utolso_30_nap": st.period_report("MONTH", today()), "utolso_futasok": runs}


def messages(context: dict, turns: list[tuple[str, str]]) -> list[dict]:
    """turns: [("user"|"assistant", szöveg)], az elsőhöz kerülnek az adatok"""
    return [{"role": r, "content": f"Adatok:\n{dumps(context)}\n\n{t}" if i == 0 else t} for i, (r, t) in enumerate(turns)]


def ask(cfg: dict, context: dict, turns: list[tuple[str, str]], client=None) -> str:
    import anthropic  # csak akkor töltjük be, ha tényleg kell
    client = client or anthropic.Anthropic(api_key=cfg["ai_key"], timeout=300)
    try:
        r = client.beta.messages.create(model=cfg["ai_model"], max_tokens=16000, system=SYSTEM, messages=messages(context, turns), output_config={"effort": "low"},
                                        betas=["server-side-fallback-2026-07-01"], fallbacks="default")
    except anthropic.AuthenticationError:
        raise AiError("Hibás API-kulcs. Ellenőrizd a Beállításokban.") from None
    except anthropic.PermissionDeniedError:
        raise AiError("Ennek a kulcsnak nincs jogosultsága ehhez.") from None
    except anthropic.NotFoundError:
        raise AiError("Nincs ilyen modell. Ellenőrizd a nevét a Beállításokban.") from None
    except anthropic.RateLimitError:
        raise AiError("Elérted a kulcsod korlátját, próbáld később.") from None
    except anthropic.APIStatusError as e:
        raise AiError("A Claude API most nem válaszol, próbáld később." if e.status_code >= 500 else f"Hiba ({e.status_code}): {e.message}") from None
    except anthropic.APIConnectionError:
        raise AiError("Nincs kapcsolat a Claude API-val.") from None
    out = "".join(b.text for b in r.content if b.type == "text").strip()
    if r.stop_reason == "refusal" or not out:
        raise AiError("Erre most nem érkezett válasz. Fogalmazd át a kérdést.")
    return out
