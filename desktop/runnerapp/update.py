"""Frissítés a programból: az új telepítőt a projekt nyilvános GitHub-kiadásai közül tölti le, és ellenőrzés után indítja el."""
import hashlib
import json
import os
import re
import subprocess
import sys
import urllib.error
import urllib.request

from .paths import data_dir, shared_dir

REPO = "AlexanderKristof/RunnerAPP"
LATEST = f"https://api.github.com/repos/{REPO}/releases/latest"
SOURCE = f"https://github.com/{REPO}/releases/download/"  # máshonnan nem töltünk le telepítőt
VERSION = (shared_dir() / "version.txt").read_text("utf-8").strip()


def parts(v: str) -> tuple:
    n = [int(x) for x in re.findall(r"\d+", v)]
    while n and n[-1] == 0:  # 1.0 == 1.0.0
        n.pop()
    return tuple(n)


def _open(url, accept="application/octet-stream", timeout=25):
    return urllib.request.urlopen(urllib.request.Request(url, headers={"User-Agent": "RunnerAPP", "Accept": accept}), timeout=timeout)


def check(current=VERSION) -> dict | None:
    """Az újabb kiadás adatai, vagy None, ha ez a legfrissebb. Hálózati hibánál OSError."""
    try:
        with _open(LATEST, "application/vnd.github+json") as r:
            rel = json.loads(r.read())
    except urllib.error.HTTPError as e:
        if e.code == 404:  # még nincs kiadás
            return None
        raise
    v = rel["tag_name"].lstrip("v")
    if parts(v) <= parts(current):
        return None
    for a in rel["assets"]:
        algo, _, digest = (a.get("digest") or "").partition(":")
        if re.fullmatch(r"RunnerAPP-Setup-[\d.]+\.exe", a["name"]) and a["browser_download_url"].lower().startswith(SOURCE.lower()) and algo == "sha256" and digest:
            return {"version": v, "name": a["name"], "url": a["browser_download_url"], "size": a["size"], "sha256": digest}
    return None  # a kiadás telepítője még készül


def download(rel: dict, progress=lambda pct: None) -> str:
    """Letölti és ellenőrzi a telepítőt; a kész fájl útvonalát adja vissza."""
    d = data_dir() / "update"
    d.mkdir(exist_ok=True)
    for f in d.iterdir():  # korábbi vagy félbemaradt letöltések
        try:
            f.unlink()
        except OSError:
            pass
    out, tmp, h, n = d / rel["name"], d / (rel["name"] + ".part"), hashlib.sha256(), 0
    with _open(rel["url"], timeout=60) as r, open(tmp, "wb") as f:
        while b := r.read(1 << 18):
            f.write(b)
            h.update(b)
            n += len(b)
            progress(min(100, n * 100 // max(1, rel["size"])))
    if h.hexdigest() != rel["sha256"]:
        tmp.unlink()
        raise ValueError("A letöltött telepítő sérült, ezért nem indítottam el. Próbáld újra.")
    os.replace(tmp, out)
    return str(out)


def can_install() -> bool:
    return sys.platform == "win32" and bool(getattr(sys, "frozen", False))


def install(path: str) -> None:
    """Csendben telepít az eddigi mappába, majd a telepítő újraindítja a programot. A hívó ezután kilép."""
    env = {k: v for k, v in os.environ.items() if not k.startswith("_PYI")}
    env["PYINSTALLER_RESET_ENVIRONMENT"] = "1"  # az új példány ne a régi csomag környezetét örökölje
    subprocess.Popen([path, "/SILENT", "/SUPPRESSMSGBOXES", "/NORESTART", "/FRISSITES=1"], env=env, close_fds=True, cwd=os.path.dirname(path))
