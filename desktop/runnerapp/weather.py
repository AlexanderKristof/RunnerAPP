"""Időjárás az Open-Meteóról (ingyenes, kulcs nélkül, CC BY 4.0). Csak egy kb. 10 km-re kerekített hely megy ki."""
import json
import time
import urllib.request

from .core import life

COLS = "temperature_2m,apparent_temperature,precipitation_probability,precipitation,wind_speed_10m,snowfall"


def url(lat: float, lon: float) -> str:
    return f"https://api.open-meteo.com/v1/forecast?latitude={lat:.1f}&longitude={lon:.1f}&hourly={COLS}&past_days=1&forecast_days=2&timeformat=unixtime&timezone=auto"


def fetch(lat: float, lon: float, at: float | None = None) -> dict | None:
    """A megadott (alapból a mostani) óra időjárása, day: a nap hátralévő része; hiba esetén kivétel."""
    req = urllib.request.Request(url(lat, lon), headers={"User-Agent": "RunnerAPP"})
    with urllib.request.urlopen(req, timeout=12) as r:
        d, t = json.load(r), time.time() if at is None else at
    now = life.weather_at({"hourly": d["hourly"], "t": t})
    return now and {**now, "day": life.day_weather({"hourly": d["hourly"], "t": t, "offset": d.get("utc_offset_seconds") or 0})}


def place(st) -> tuple[float, float] | None:
    """A legutóbbi útvonalas futás kezdőpontja, kerekítve."""
    for r in st.db.rows("runs", "-start_time")[:10]:
        if p := next((p for p in st.points(r["id"]) if p.get("lat")), None):
            return round(p["lat"], 1), round(p["lon"], 1)
    return None
