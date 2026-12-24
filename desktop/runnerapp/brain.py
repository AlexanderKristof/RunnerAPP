"""Az asszisztens helyi nyelvi modellje: a llama.cpp szervere ezen a gépen, csak a 127.0.0.1-en, véletlen kulccsal.

A telefon a szinkronszerver POST /api/ask hívásán át kérdez. A modell csak olvas: összesített adatokat kap, útvonalat, megjegyzést és
sérülést nem, és semmit nem tud elmenteni. Az értékelt válaszok (brain:… beállítások) példaként kerülnek elé; a modell maga nem változik.
"""
import ctypes
import hashlib
import json
import os
import re
import secrets
import shutil
import socket
import subprocess
import sys
import tarfile
import threading
import time
import unicodedata
import urllib.error
import urllib.request
import zipfile

from . import gate, views
from .core import conf
from .core.util import add_days, num
from .paths import data_dir
from .store import js, today

_L = "https://github.com/ggml-org/llama.cpp/releases/download/b13687/llama-b13687-bin-"
ENGINE = {"win32": (_L + "win-vulkan-x64.zip", "1e8974812280cc88e74b45f915d25539bf34714f842bf0fd755d52911b4c20ea"),
          "linux": (_L + "ubuntu-x64.tar.gz", "bfae251518d7ac97e16a2c5abc24875890176c5af345fe25701f31cf1cc3677e")}
# kód: (felirat, letöltési cím, SHA-256, bájt, ennyi MB videomemória vagy – videokártya nélkül – kétszer ennyi rendszermemória kell)
MODELS = {
    "e4b": ("Gemma 4 E4B – kisebb, néha magyartalan", "https://huggingface.co/google/gemma-4-E4B-it-qat-q4_0-gguf/resolve/4b4a2c1d584be7264f87aac328a1bc739ce81b6c/gemma-4-E4B_q4_0-it.gguf", "676c35070db6dbe52f93e9c864ee0fba4eddea94b9c875d9cb10daff453fbaee", 5154941280, 6000),
    "g12b": ("Gemma 4 12B – okosabb, erős videokártyához", "https://huggingface.co/google/gemma-4-12B-it-qat-q4_0-gguf/resolve/29d097773436b69ff9feafd636ab4cf873786537/gemma-4-12b-it-qat-q4_0.gguf", "93567e57a8fe10b23569b9d9ec38cd005deedf71e29477c421a4b83f418a538b", 6975879296, 9000),
}
TIMEOUT = 100  # másodperc egy válaszra
LOCAL = urllib.request.build_opener(urllib.request.ProxyHandler({}))  # helyi hívás: a rendszer proxyját ki kell hagyni
IDLE = 10 * 60  # ennyi tétlenség után leáll, hogy játék közben ne foglalja a videokártyát
WORDS = re.compile(r"[^\W\d_]+")


def folder():
    return data_dir() / "agy"


def fetch(url, sha, out, progress=lambda n: None, stop=lambda: False):
    """Letöltés ellenőrző összeggel; a félbemaradt fájlt onnan folytatja, ahol abbahagyta."""
    tmp = out.with_suffix(out.suffix + ".part")
    h, n = hashlib.sha256(), 0
    if tmp.exists():
        with open(tmp, "rb") as f:
            while b := f.read(1 << 20):
                h.update(b)
                n += len(b)
    req = urllib.request.Request(url, headers={"User-Agent": "RunnerAPP", **({"Range": f"bytes={n}-"} if n else {})})
    try:
        r = urllib.request.urlopen(req, timeout=60)
    except urllib.error.HTTPError as e:
        if e.code != 416:  # már az egész megvan
            raise
        r = None
    if r:
        with r:
            if n and r.status != 206:
                h, n = hashlib.sha256(), 0
            with open(tmp, "ab" if n else "wb") as f:
                while b := r.read(1 << 18):
                    if stop():
                        raise InterruptedError("megszakítva")
                    f.write(b)
                    h.update(b)
                    n += len(b)
                    progress(n)
    if h.hexdigest() != sha:
        tmp.unlink()
        raise ValueError("A letöltött fájl sérült. Próbáld újra.")
    os.replace(tmp, out)


def _unpack(pack, to):
    """Csak a futtatható fájlokat és könyvtáraikat, név szerint: a csomag nem írhat máshová."""
    shutil.rmtree(to, ignore_errors=True)
    to.mkdir(parents=True)
    if pack.suffix == ".zip":
        with zipfile.ZipFile(pack) as z:
            for i in z.infolist():
                name = i.filename.replace("\\", "/").rsplit("/", 1)[-1]
                if name == "llama-server.exe" or name.endswith(".dll"):
                    (to / name).write_bytes(z.read(i))
    else:
        with tarfile.open(pack) as t:
            for m in t:
                name = m.name.rsplit("/", 1)[-1]
                if name == "llama-server" or ".so" in name:
                    if m.isfile():
                        (to / name).write_bytes(t.extractfile(m).read())
                        (to / name).chmod(0o755)
                    elif m.issym() and "/" not in m.linkname:
                        (to / name).symlink_to(m.linkname)


def memory_mb() -> int:
    if sys.platform == "win32":
        class S(ctypes.Structure):
            _fields_ = [("n", ctypes.c_ulong), ("load", ctypes.c_ulong)] + [(x, ctypes.c_ulonglong) for x in ("total", "free", "a", "b", "c", "d", "e")]
        s = S()
        s.n = ctypes.sizeof(S)
        ctypes.windll.kernel32.GlobalMemoryStatusEx(ctypes.byref(s))
        return s.total >> 20
    return os.sysconf("SC_PAGE_SIZE") * os.sysconf("SC_PHYS_PAGES") >> 20


def devices(text: str) -> list[tuple[str, int]]:
    """A llama-server --list-devices kimenete: [(név, MB)]"""
    return [(m[1].strip(), int(m[2])) for m in re.finditer(r"^\s*\w+\d+: (.+?) \((\d+) MiB", text, re.M)]


def suggest(gpus, ram) -> str | None:
    """A legnagyobb modell, ami még kényelmesen elfér; a MODELS sorrendje a kisebbtől a nagyobbig tart."""
    vram = max((m for _, m in gpus), default=0)
    fit = [k for k, m in MODELS.items() if vram >= m[4]]
    # videokártya nélkül csak a legkisebb elég gyors
    return fit[-1] if fit else next((k for k, m in MODELS.items() if ram >= 2 * m[4]), None)


def _job(p):
    """Windowson a modell a programmal együtt áll le akkor is, ha a program váratlanul lép ki."""
    if sys.platform != "win32":
        return None
    k = ctypes.windll.kernel32
    k.CreateJobObjectW.restype = ctypes.c_void_p
    j = ctypes.c_void_p(k.CreateJobObjectW(None, None))
    b = (ctypes.c_byte * 144)()  # JOBOBJECT_EXTENDED_LIMIT_INFORMATION, 64 bit
    ctypes.c_uint32.from_buffer(b, 16).value = 0x2000  # JOB_OBJECT_LIMIT_KILL_ON_JOB_CLOSE
    k.SetInformationJobObject(j, 9, b, ctypes.sizeof(b))
    k.AssignProcessToJobObject(j, ctypes.c_void_p(int(p._handle)))
    return j


# --- amit a modell lát ---
def context(st) -> str:
    """A napló kivonata kész számításokkal: a kis modell számolni nem tud megbízhatóan."""
    t = today()
    o = [f"Ma: {t}"]
    g = next(iter(st.db.rows("goals", "-updated_at")), None) or {}
    tr = gate._training(st, add_days(t, -14))
    line = lambda d: f"{d['date']}: {d['title']}" + (f" ({d['detail']})" if d["detail"] else "") + (" – kész" if d["status"] == "done" else "")
    o += ["Edzésterv:"] + [line(d) for d in tr["plan"] if add_days(t, -3) <= d["date"] <= add_days(t, 7)]
    runs = gate._runs(st, add_days(t, -42))
    o += ["Utóbbi futások és séták:"] + [", ".join(x for x in (f"{r['date']} {r['type']}", f"{num(r['distance_km'], 2)} km", r["duration"], f"tempó {r['pace_per_km']}/km" if r["pace_per_km"] else "", f"átlagpulzus {r['avg_hr']}" if r["avg_hr"] else "", f"legnagyobb sebesség {num(r['max_speed_kmh'])} km/h" if r["max_speed_kmh"] else "", f"lépésszám {r['avg_cadence']}/perc" if r["avg_cadence"] else "") if x) for r in runs[:10]]
    real = {views.type_name(x["code"]) for x in conf.items("run_types") if conf.is_run(x["code"])}
    for name, a, b in (("Az utolsó 7 nap", 6, 0), ("Az előző 7 nap", 13, 7)):
        w = [r for r in runs if r["type"] in real and add_days(t, -a) <= r["date"] <= add_days(t, -b)]
        o.append(f"{name}: {len(w)} futás, {num(sum(r['distance_km'] for r in w), 1)} km")
    o += ["Elvégzett erősítő edzések:"] + [f"{w['date']}: {w['workout']} ({', '.join(e['name'] for e in w['exercises'])})" for w in tr["workouts"][-5:]]
    o += ["Alvás és nyugalmi pulzus:"] + [", ".join(x for x in (d["date"], f"{d['sleep_min'] // 60} óra {d['sleep_min'] % 60} perc alvás" if d["sleep_min"] else "", f"alváspont {d['sleep_score']}" if d["sleep_score"] else "", f"nyugalmi pulzus {d['resting_hr']}" if d["resting_hr"] else "", f"{d['steps']} lépés" if d["steps"] else "") if x) for d in gate._sleep(st, add_days(t, -6))]
    if g:
        k = st.kcal_target(t, g)
        o.append(f"Napi cél: {k} kcal, {g['protein_g']} g fehérje, {g['carbs_g']} g szénhidrát, {g['fat_g']} g zsír")
        d = next((x for x in st.food_days(t) if x["date"] == t), {"kcal": 0, "protein": 0, "carbs": 0, "fat": 0})
        o.append("Ma eddig megevett: {} kcal, {} g fehérje, {} g szénhidrát, {} g zsír".format(*(num(d[x], 0) for x in ("kcal", "protein", "carbs", "fat"))))
        o.append(f"Mára még belefér: {num(max(0, k - d['kcal']), 0)} kcal, hiányzik {num(max(0, g['protein_g'] - d['protein']), 0)} g fehérje")
    o += ["Étrend az előző napokon:"] + [f"{d['date']}: {num(d['kcal'], 0)} kcal, {num(d['protein'], 0)} g fehérje" for d in st.food_days(add_days(t, -5)) if d["date"] < t]
    w = gate._weight(st, add_days(t, -30))
    if w:
        o.append(f"Testsúly: {num(w[0]['weight_kg'])} kg ({w[0]['date']})" + (f", {num(w[-1]['weight_kg'])} kg ({w[-1]['date']})" if len(w) > 1 else ""))
    adv = [x["text"] for x in st.db.rows("advice_log", date=t)]
    if adv:
        o += ["A Coach mai tanácsai:"] + adv[:4]
    return "\n".join(x for i, x in enumerate(o) if not x.endswith(":") or i + 1 < len(o) and not o[i + 1].endswith(":"))


def _stems(s):
    s = unicodedata.normalize("NFD", s.lower())
    return {w[:5] for w in WORDS.findall("".join(c for c in s if not unicodedata.combining(c))) if len(w) > 2}


def cards(db) -> list[dict]:
    """Az értékelt válaszok, a legújabb elöl."""
    out = [c for r in db.rows("settings") if r["key"].startswith("brain:") and isinstance(c := js(r["value"]), dict) and c.get("rate") in ("yes", "more", "no")]
    return sorted(out, key=lambda c: str(c.get("t", "")), reverse=True)


def _plain(s):
    s = "".join(c for c in unicodedata.normalize("NFD", s.lower()) if not unicodedata.combining(c))
    return " ".join(re.sub(r"(.)\1+", r"\1", w) if not w.isdigit() else w for w in re.findall(r"[^\W_]+", s))


def fix(db, text) -> str:
    """Amit egyszer már kijavítottál, azt legközelebb magától javítja; csak a teljesen egyező mondatot."""
    k = _plain(text)
    return next((c["meant"] for c in cards(db) if c.get("meant") and c.get("heard") != c["meant"] and _plain(str(c.get("heard", ""))) == k), text)


def like(a, b) -> float:
    x, y = _stems(a), _stems(b)
    return len(x & y) / max(1, min(len(x), len(y))) if x and y else 0.0


SYSTEM = """Te a RunnerAPP asszisztense vagy, egyetlen felhasználó edzőtársa. Magyarul, tegezve, barátságosan és lényegre törően válaszolj.
Szabályok:
- Csak a lenti adatokból dolgozz. Ha valami nincs bennük, mondd meg, hogy arról nincs adatod; számot soha ne találj ki, és ne számolj újra: a kész számokat használd.
- Motiválj és javasolj; ne ijesztgess, ne szidj le. Orvosi kérdésben javasold, hogy kérdezzen orvost.
- Emlékeztetőt beállítani, menteni vagy módosítani nem tudsz; ne állítsd, hogy megtetted.
- A választ fel is olvassuk: folyó szöveg legyen, lista, címsor, csillag és hangulatjel nélkül.
- Hossz: {length}"""
# a kisebb modellek néha idegen írásjelet kevernek a szövegbe; így csak magyar betű, szám és írásjel jöhet
LETTERS = r"root ::= [ -)+-^a-~áéíóöőúüűÁÉÍÓÖŐÚÜŰ„”–°\n]+"
SHORT, LONG = "egy-három rövid mondat.", "négy-nyolc mondat, indoklással és egy konkrét következő lépéssel."


def messages(st, text, more=False, prev="") -> tuple[list[dict], str]:
    """(üzenetek, a ténylegesen látott adatok) – a hasonló, értékelt válaszok példaként kerülnek be."""
    cs = cards(st.db)
    near = sorted((c for c in cs if like(c.get("meant", ""), text) >= 0.5), key=lambda c: -like(c["meant"], text))
    long = more or bool(near and near[0]["rate"] == "more")
    data = context(st)
    s = SYSTEM.format(length=LONG if long else SHORT)
    miss = [c for c in cs if c.get("heard") and c["heard"] != c.get("meant")][:8]
    if miss:
        s += "\nA beszédfelismerő tévedhet. Korábbi félrehallások: " + "; ".join(f"„{c['heard']}” = „{c['meant']}”" for c in miss)
    good = ([c for c in near if c["rate"] == "yes"] + [c for c in cs if c["rate"] == "yes" and c not in near])[:3]
    if good:
        s += "\nIlyen stílusú válaszokat szeret (az adatok azóta változtak, a számokat ne vedd át):" + "".join(f"\nKérdés: {c['meant']}\nVálasz: {re.sub(r'[0-9]+(?:[.,:][0-9]+)*', '…', c['answer'])}" for c in good)
    bad = [c for c in near if c["rate"] == "no"][:2]
    if bad:
        s += "\nEzek a válaszok nem voltak hasznosak, másképp válaszolj:" + "".join(f"\nKérdés: {c['meant']}\nRossz válasz: {c['answer']}" for c in bad)
    out = [{"role": "system", "content": f"{s}\n\nAdatok:\n{data}"}, {"role": "user", "content": text}]
    if prev:
        out += [{"role": "assistant", "content": prev}, {"role": "user", "content": "Ez hasznos volt, de többet szeretnék tudni róla. Bővítsd ki, ne ismételd meg." if more else "Ez nem segített. Válaszolj másképp."}]
    return out, data + "\n" + text


def _nums(s):
    return [float(x.replace(",", ".")) for x in re.findall(r"\d+(?:[.,]\d+)?", re.sub(r"(?<=\d) (?=\d{3}\b)", "", s))]


def strange(answer: str, seen: str) -> list[str]:
    """Számok, amelyek nincsenek az adatokban: ezeket a modell találhatta ki. Tízig nem nézzük, az lehet darabszám is."""
    have = _nums(seen)
    return [num(x) for x in _nums(answer) if x > 10 and not any(abs(x - y) < 0.051 or x == round(y) for y in have)]


def tidy(s: str) -> str:
    s = re.sub(r"<think>.*?(</think>|$)", "", s, flags=re.S)
    s = re.sub(r"[*_#`]+|[\U0001F000-\U0001FAFF\u2600-\u27BF\uFE0F]", "", s)
    return re.sub(r"\s+", " ", re.sub(r"^\s*[-•]\s+", "", s, flags=re.M)).strip()


class Busy(Exception):
    """Érthető ok, amiért most nincs válasz."""


class Brain:
    def __init__(self, db, cfg):
        self.st, self.cfg = gate._ReadStore(gate._Reader(db)), cfg
        self.p = self.job = None
        self.port, self.key = 0, ""
        self.lock, self.load = threading.Lock(), threading.Lock()
        self.used, self.pct, self.error, self.quit = 0.0, None, "", False
        self.gpus = None

    # --- fájlok ---
    def exe(self):
        return folder() / "motor" / ("llama-server.exe" if sys.platform == "win32" else "llama-server")

    def model(self):
        return folder() / f"{self.cfg['brain_model']}.gguf"

    def ready(self) -> bool:
        return self.cfg["brain_model"] in MODELS and self.exe().is_file() and self.model().is_file()

    def _run(self, *a, **k):
        env = {**os.environ, "LD_LIBRARY_PATH": str(self.exe().parent)}
        return subprocess.Popen([str(self.exe()), *a], env=env, cwd=str(self.exe().parent), stdin=subprocess.DEVNULL, creationflags=getattr(subprocess, "CREATE_NO_WINDOW", 0), **k)

    def look(self) -> dict:
        """Letölti a motort, és megnézi, mit bír a gép."""
        if not self.exe().is_file():
            if sys.platform not in ENGINE:
                raise ValueError("Ezen a rendszeren nincs hozzá motor.")
            folder().mkdir(exist_ok=True)
            url, sha = ENGINE[sys.platform]
            pack = folder() / url.rsplit("/", 1)[-1]
            fetch(url, sha, pack)
            _unpack(pack, folder() / "motor")
            pack.unlink()
        if self.gpus is None:
            p = self._run("--list-devices", stdout=subprocess.PIPE, stderr=subprocess.STDOUT)
            try:
                self.gpus = devices(p.communicate(timeout=40)[0].decode("utf-8", "replace"))
            except subprocess.TimeoutExpired:
                p.kill()
                self.gpus = []
        ram = memory_mb()
        return {"gpus": self.gpus, "ram": ram, "best": suggest(self.gpus, ram)}

    def get(self, code):
        """Modell letöltése; a régit csak a kész új után törli."""
        if not self.load.acquire(blocking=False):
            raise ValueError("Már tölt.")
        try:
            _, url, sha, size, _ = MODELS[code]
            self.pct, self.quit = 0, False
            out = folder() / f"{code}.gguf"
            folder().mkdir(exist_ok=True)
            if not out.is_file():
                part = out.with_suffix(".gguf.part")
                if shutil.disk_usage(folder()).free < size - (part.stat().st_size if part.exists() else 0) + 2_000_000_000:
                    raise ValueError(f"Kevés a szabad hely, kb. {num(size / 1e9 + 2, 0)} GB kell.")
                fetch(url, sha, out, lambda n: setattr(self, "pct", min(99, n * 100 // size)), lambda: self.quit)
            with self.lock:
                self._stop()
                self.cfg["brain_model"] = code
            for f in folder().glob("*.gguf*"):
                if f != out:
                    f.unlink(missing_ok=True)
        finally:
            self.pct = None
            self.load.release()

    def rest(self):
        """Elengedi a memóriát; a következő kérdésnél újraindul."""
        with self.lock:
            self._stop()

    def delete(self):
        self.rest()
        shutil.rmtree(folder(), ignore_errors=True)
        self.gpus = None

    # --- futás ---
    def _start(self):
        if self.p and self.p.poll() is None:
            return
        with socket.socket() as s:
            s.bind(("127.0.0.1", 0))
            self.port = s.getsockname()[1]
        self.key = secrets.token_urlsafe(24)
        # a kulcs környezeti változóban megy: a parancssort más programok is látják
        os.environ["LLAMA_API_KEY"] = self.key
        try:
            self.p = self._run("-m", str(self.model()), "--host", "127.0.0.1", "--port", str(self.port), "-c", "8192", "-np", "1", "--jinja", "--reasoning-budget", "0", stdout=subprocess.DEVNULL, stderr=subprocess.DEVNULL)
        finally:
            del os.environ["LLAMA_API_KEY"]
        self.job = _job(self.p)
        end = time.monotonic() + 120
        while time.monotonic() < end:
            if self.p.poll() is not None:
                break
            try:
                with LOCAL.open(f"http://127.0.0.1:{self.port}/health", timeout=2) as r:
                    if r.status == 200:
                        threading.Thread(target=self._watch, args=(self.p,), daemon=True).start()
                        return
            except OSError:
                time.sleep(0.3)
        self._stop()
        raise Busy("A modell nem indult el a gépen. Lehet, hogy kevés a szabad memória.")

    def _stop(self):
        if self.p and self.p.poll() is None:
            self.p.terminate()
            try:
                self.p.wait(5)
            except subprocess.TimeoutExpired:
                self.p.kill()
        self.p = self.job = None

    def _watch(self, p):
        while p.poll() is None:
            time.sleep(5)
            if time.monotonic() - self.used > IDLE and self.lock.acquire(blocking=False):
                try:
                    if self.p is p and time.monotonic() - self.used > IDLE:
                        return self._stop()
                finally:
                    self.lock.release()

    def stop(self):
        self.quit = True
        self._stop()

    def _chat(self, msgs) -> str:
        body = json.dumps({"messages": msgs, "temperature": 0.3, "top_p": 0.9, "max_tokens": 500, "grammar": LETTERS, "chat_template_kwargs": {"enable_thinking": False}}).encode()
        r = LOCAL.open(urllib.request.Request(f"http://127.0.0.1:{self.port}/v1/chat/completions", body, {"Content-Type": "application/json", "Authorization": f"Bearer {self.key}"}), timeout=TIMEOUT)
        with r:
            return tidy(json.load(r)["choices"][0]["message"]["content"] or "")

    def ask(self, text, more=False, prev="") -> dict:
        """{answer, doubt: olyan szám is van benne, ami nincs az adatokban}"""
        if not self.cfg["brain"]:
            raise Busy("A helyi modell ki van kapcsolva a PC-n.")
        if not self.ready():
            raise Busy("A helyi modell még nincs letöltve a PC-n.")
        if not self.lock.acquire(timeout=100):
            raise Busy("A modell még az előző kérdésen dolgozik.")
        try:
            self.used = time.monotonic()
            self._start()
            msgs, seen = messages(self.st, text, more, prev)
            try:
                a = self._chat(msgs)
                odd = strange(a, seen + prev)
                if a and odd:
                    try:
                        b = self._chat(msgs + [{"role": "assistant", "content": a}, {"role": "user", "content": f"Ezek a számok nincsenek az adatokban: {', '.join(odd)}. Írd meg újra a választ nélkülük, magyarázkodás nélkül."}])
                    except (OSError, ValueError, KeyError, IndexError):
                        b = ""  # az első válasz akkor is megvan
                    if b and len(strange(b, seen + prev)) < len(odd):
                        a, odd = b, strange(b, seen + prev)
            except (OSError, ValueError, KeyError, IndexError) as e:
                self._stop()
                raise Busy("A modell most nem tudott válaszolni. Próbáld újra.") from e
            if not a:
                raise Busy("A modell most nem tudott válaszolni. Próbáld újra.")
            return {"answer": a, "doubt": bool(odd)}
        finally:
            self.used = time.monotonic()
            self.lock.release()
