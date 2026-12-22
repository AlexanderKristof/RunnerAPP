"""GPX/TCX beolvasás és GPX-export."""
import datetime as dt
import xml.etree.ElementTree as ET
from xml.sax.saxutils import escape


def _local(e):
    return e.tag.rsplit("}", 1)[-1]


def _time(s):
    t = dt.datetime.fromisoformat(s.strip().replace("Z", "+00:00"))
    return t if t.tzinfo else t.replace(tzinfo=dt.timezone.utc)


def parse(text):
    """-> (kezdés ISO UTC, pontok). GPX és TCX; a trkseg/Lap-on belüli Track határa új szegmens."""
    if "<!DOCTYPE" in text or "<!ENTITY" in text:
        raise ValueError("nem támogatott XML")
    root = ET.fromstring(text)
    kind = _local(root)
    if kind not in ("gpx", "TrainingCenterDatabase"):
        raise ValueError("nem GPX vagy TCX fájl")
    seg_tag, pt_tag = ("trkseg", "trkpt") if kind == "gpx" else ("Track", "Trackpoint")
    raw = []
    for s, seg in enumerate(e for e in root.iter() if _local(e) == seg_tag):
        for p in (e for e in seg if _local(e) == pt_tag):
            q = {"seg": s, "alt": None, "hr": None, "cad": None}
            if kind == "gpx":
                q["lat"], q["lon"] = float(p.get("lat")), float(p.get("lon"))
            for e in p.iter():
                n, tx = _local(e), (e.text or "").strip()
                if not tx:
                    continue
                if n in ("time", "Time"):
                    q["time"] = _time(tx)
                elif n in ("ele", "AltitudeMeters"):
                    q["alt"] = float(tx)
                elif n == "LatitudeDegrees":
                    q["lat"] = float(tx)
                elif n == "LongitudeDegrees":
                    q["lon"] = float(tx)
                elif n == "hr" or (n == "Value" and kind != "gpx"):
                    q["hr"] = float(tx)
                elif n in ("cad", "Cadence", "RunCadence"):
                    c = float(tx)
                    q["cad"] = c * 2 if 0 < c < 120 else c  # egy láb / perc -> lépés / perc
            if "time" in q and "lat" in q and "lon" in q:
                raw.append(q)
    if len(raw) < 2:
        raise ValueError("nincs időbélyeges útvonal a fájlban")
    raw.sort(key=lambda q: q["time"])
    t0 = raw[0]["time"]
    pts = [{"t": (q["time"] - t0).total_seconds(), "lat": q["lat"], "lon": q["lon"], "alt": q["alt"], "hr": q["hr"], "cad": q["cad"], "seg": q["seg"]} for q in raw]
    return t0.astimezone(dt.timezone.utc).strftime("%Y-%m-%dT%H:%M:%S.%fZ"), pts


def export(start_iso, points, name="Futás"):
    t0 = _time(start_iso)
    o = ['<?xml version="1.0" encoding="UTF-8"?>',
         '<gpx version="1.1" creator="RunnerAPP" xmlns="http://www.topografix.com/GPX/1/1" xmlns:gpxtpx="http://www.garmin.com/xmlschemas/TrackPointExtension/v1">',
         f"<trk><name>{escape(name)}</name>"]
    seg = object()
    for p in points:
        if p.get("seg") != seg:
            o.append("<trkseg>" if len(o) == 3 else "</trkseg><trkseg>")
            seg = p.get("seg")
        t = (t0 + dt.timedelta(seconds=p["t"])).astimezone(dt.timezone.utc).strftime("%Y-%m-%dT%H:%M:%S.%f")[:-3] + "Z"
        s = f'<trkpt lat="{p["lat"]:.7f}" lon="{p["lon"]:.7f}">'
        if p.get("alt") is not None:
            s += f'<ele>{p["alt"]:.1f}</ele>'
        s += f"<time>{t}</time>"
        ext = ""
        if p.get("hr"):
            ext += f'<gpxtpx:hr>{p["hr"]:.0f}</gpxtpx:hr>'
        if p.get("cad"):
            ext += f'<gpxtpx:cad>{p["cad"] / 2:.0f}</gpxtpx:cad>'
        if ext:
            s += f"<extensions><gpxtpx:TrackPointExtension>{ext}</gpxtpx:TrackPointExtension></extensions>"
        o.append(s + "</trkpt>")
    o.append("</trkseg></trk></gpx>" if points else "</trk></gpx>")
    return "\n".join(o)
