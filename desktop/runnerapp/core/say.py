"""Magyar szöveg kimondva: számok és rövidítések szavakkal, majd kiejtés (IPA) az Imre hangnak."""
import re

ONES = ("nulla", "egy", "kettő", "három", "négy", "öt", "hat", "hét", "nyolc", "kilenc")
TENS = ("", "tizen", "huszon", "harminc", "negyven", "ötven", "hatvan", "hetven", "nyolcvan", "kilencven")
ROUND = {10: "tíz", 20: "húsz"}
ORD = {"egy": "egyedik", "kettő": "kettedik", "három": "harmadik", "négy": "negyedik", "öt": "ötödik", "hat": "hatodik", "hét": "hetedik", "nyolc": "nyolcadik", "kilenc": "kilencedik", "tíz": "tizedik", "húsz": "huszadik", "harminc": "harmincadik"}
MONTHS = {"jan": "január", "febr": "február", "márc": "március", "ápr": "április", "máj": "május", "jún": "június", "júl": "július", "aug": "augusztus", "szept": "szeptember", "okt": "október", "nov": "november", "dec": "december"}
UNITS = {"km/h": "kilométer per óra", "/km": " kilométerenként", "km": "kilométer", "kcal": "kilokalória", "kg": "kilogramm", "bpm": "ütés per perc", "%": "százalék", "°C": "fok", "°": "fok", "cm": "centiméter", "mm": "milliméter", "g": "gramm", "m": "méter", "mp": "másodperc"}


def number(n):
    if n >= 1000:
        k, r = divmod(n, 1000)
        return ("" if k == 1 else number(k).replace("kettő", "két")) + "ezer" + ("" if not r else " " + number(r))
    if n >= 100:
        k, r = divmod(n, 100)
        return ("" if k == 1 else number(k).replace("kettő", "két")) + "száz" + ("" if not r else number(r))
    if n in ROUND:
        return ROUND[n]
    return TENS[n // 10] + (ONES[n % 10] if n % 10 or not n else "")


def ordinal(n):
    w = number(n)
    if n == 1:
        return "első"
    if n == 2:
        return "második"
    return next((w[: -len(k)] + ORD[k] for k in sorted(ORD, key=len, reverse=True) if w.endswith(k)), w + "adik")


ABC = "a-zA-ZáéíóöőúüűÁÉÍÓÖŐÚÜŰ"
_any = lambda xs: "|".join(f"[{x[0].upper()}{x[0]}]{x[1:]}" for x in xs)
SHORT, NAMES = _any(MONTHS), _any(MONTHS.values())


def words(text):
    """Számok, órák, dátumok és mértékegységek kiírva, ahogy kimondjuk."""
    n = lambda x: number(int(x))
    t = text.replace("\u00a0", " ")
    t = re.sub(r"(?<=[0-9]) (?=[0-9]{3}(?![0-9]))", "", t)
    t = re.sub(r"([0-9]+):([0-9]{2})(?=(?:–[0-9]+:[0-9]{2})? ?/km)", lambda m: f"{n(m[1])} perc" + (f" {n(m[2])}" if int(m[2]) else ""), t)
    t = re.sub(r"([0-9]{1,2}):([0-9]{2})", lambda m: f"{n(m[1])} óra" + (f" {n(m[2])} perc" if int(m[2]) else ""), t)
    t = re.sub(rf"(?<![{ABC}])({SHORT})\.", lambda m: MONTHS[m[1].lower()], t)
    t = re.sub(rf"([0-9]{{4}})\. (?={NAMES})", lambda m: n(m[1]) + " ", t)
    t = re.sub(rf"(?<![{ABC}])({NAMES}) ([0-9]{{1,2}})(?![0-9])(?:-([a-záéíóöőúüű]+)|\.)?", lambda m: f"{m[1]} {_day(int(m[2]), m[3])}", t)
    t = re.sub(rf"([0-9]{{1,2}})-(?=(?:[éáe]n|[ea]|i|ei|ig|t[őó]l)(?![{ABC}]))", lambda m: ordinal(int(m[1])), t)
    for u in sorted(UNITS, key=len, reverse=True):
        after = ABC if u in ("/km", "%", "°C", "°") else ""
        t = re.sub(rf"(?<=[0-9{after}]) ?{re.escape(u)}(?![0-9{ABC}])", " " + UNITS[u], t)
    t = re.sub(r"([0-9]+)[,.]([0-9]+)", lambda m: f"{n(m[1])} egész {n(m[2])} " + {1: "tized", 2: "század"}.get(len(m[2]), "ezred"), t)
    t = re.sub(r"(?<![^ ])[-−](?=[0-9])", "mínusz ", t)
    t = re.sub(r"([0-9]+)\.(?= [a-záéíóöőúüű])", lambda m: ordinal(int(m[1])), t)
    t = re.sub(r"([0-9]+) ?× ?(?=[0-9])", lambda m: n(m[1]) + "szor ", t)
    t = re.sub(r"[0-9]+", lambda m: n(m[0]) if len(m[0]) < 7 else " ".join(n(x) for x in m[0]), t)
    t = re.sub(r"kettő (?=[a-záéíóöőúüű])(?!és |vagy |egész )", "két ", t)
    t = re.sub(rf"(?<=[{ABC}])-(?=[{ABC}])", "", t)
    for a, b in ((" + ", " és "), ("·", ","), ("–", ", "), ("„", ""), ("”", ""), ("(", ", "), (")", "")):
        t = t.replace(a, b)
    return re.sub(" (?=[,.!?])", "", re.sub("[ \n\t]+", " ", t)).strip()


def _day(n, end=None):
    """A hónap napja: „huszonnegyedike”, raggal „huszonnegyedikén”."""
    w = {1: "elsej", 2: "második"}.get(n) or ordinal(n)
    back = n != 1 and w.endswith(("adik", "odik"))
    if not end:
        return w + ("a" if back else "e")
    return w + ("á" if back else "é") + end[1:] if end[0] in "éáea" and len(end) > 1 else w + end if end in ("a", "e", "i") else w + ("á" if back else "é") + end


VOWELS = {"a": "ɑ", "á": "aː", "e": "ɛ", "é": "eː", "i": "i", "í": "iː", "o": "o", "ó": "oː", "ö": "ø", "ő": "øː", "u": "u", "ú": "uː", "ü": "y", "ű": "yː"}
CONS = {"dzs": "dʒ", "cs": "tʃ", "dz": "dz", "gy": "ɟ", "ly": "j", "ny": "ɲ", "sz": "s", "ty": "c", "zs": "ʒ", "b": "b", "c": "ts", "d": "d", "f": "f", "g": "ɡ", "h": "h", "j": "j", "k": "k", "l": "l", "m": "m", "n": "n", "p": "p", "q": "k", "r": "r", "s": "ʃ", "t": "t", "v": "v", "w": "v", "x": "ks", "y": "i", "z": "z"}
LONG = {"ccs": "cs", "ddzs": "dzs", "ddz": "dz", "ggy": "gy", "lly": "ly", "nny": "ny", "ssz": "sz", "tty": "ty", "zzs": "zs"}
TWICE = set("fslʃnzɲjmvʒ")  # hosszan ejtve kétszer írjuk, a zárhangokat hosszúsággal
MERGE = {("t", "ʃ"): "tʃ", ("t", "s"): "ts", ("t", "j"): "c", ("d", "j"): "ɟ", ("d", "ʃ"): "tʃ", ("d", "s"): "ts", ("n", "j"): "ɲ", ("ɟ", "j"): "ɟ", ("c", "j"): "c", ("ɲ", "j"): "ɲ", ("t", "ts"): "ts", ("t", "tʃ"): "tʃ", ("ɡ", "k"): "k", ("k", "ɡ"): "ɡ", ("d", "t"): "t", ("t", "d"): "d", ("b", "p"): "p"}


# összetett szavak határa és néhány szokásos hasonulás; a | csak elválaszt
FIX = (("szség", "ség"), ("zság", "sság"), ("zség", "sség"), ("zkod", "szkod"), ("ztsz", "z|tsz"), ("öttség", "öt|ség"))
SPLIT = re.compile(r"(?<=[sztlkg])(?=(?:szám|szint|szerk|szakasz|színek|gomb|sor)(?!ít))")
LONG_GY = re.compile(r"^egy(?=ütt|ik|ált|ért|ez|ensúly)")
PLAIN = {"a", "az", "és", "is", "hogy", "ha", "de", "vagy", "mert"}  # gyenge hangsúlyú szavak


def word(w):
    """Egy szó kiejtése; a hangsúly mindig az első magánhangzón."""
    for a, b in FIX:
        w = w.replace(a, b)
    w = LONG_GY.sub("eggy", SPLIT.sub("|", w))
    out, i = [], 0
    while i < len(w):
        for table, n in ((LONG, 4), (LONG, 3), (CONS, 3), (CONS, 2), (CONS, 1), (VOWELS, 1)):
            x = w[i:i + n]
            if len(x) == n and x in table:
                out.append([CONS[LONG[x]], 2] if table is LONG else [table[x], 1])
                i += n
                break
        else:
            if w[i] == "|":
                out.append(["", 1])
            i += 1
    vowel = lambda p: p != "" and p[0] in "ɑaɛeioøuy"
    for k in range(len(out) - 1):
        if out[k][0] == "z" and out[k + 1][0] == "t":
            out[k][0] = "s"
    res = []
    for p in out:
        last = res[-1] if res else None
        if last and p[0] and not vowel(p[0]):
            if last[0] == p[0]:
                last[1] = 2
                continue
            if last[0] == "n" and p[0] == "l" and len(res) > 1 and res[-2][0] == "aː":
                last[0], last[1] = "l", 2
                continue
            if last[1] == 1 and (last[0], p[0]) in MERGE:
                last[0], last[1] = MERGE[last[0], p[0]], 2 if len(res) < 2 or vowel(res[-2][0]) else 1
                continue
            if last[0] == "l" and p[0] == "j":
                last[0] = "ʎ"
        res.append(list(p))
    s, stressed = "", False
    for k, (p, n) in enumerate(res):
        if vowel(p) and not stressed:
            s, stressed = s + "ˈ", True
        if p == "dz" and k and vowel(res[k - 1][0]):
            n = 2
        side = k + 1 < len(res) and not vowel(res[k + 1][0])  # mássalhangzó előtt megrövidül
        s += p if n == 1 or side or p == "r" else p * 2 if p in TWICE else p + "ː"
    return s


def speak(text):
    """Mondatonként a kiejtés; ezt kapja a hang."""
    out = []
    for s in re.split(r"(?<=[.!?])\s+", words(text)):
        t = ""
        for x in re.findall(rf"[{ABC}]+|[.,!?;:]", s):
            if x in ".,!?;:":
                t = t.rstrip(".,!?;: ") + x if t else t
            else:
                w = word(x.lower())
                t += (" " if t else "") + (w.replace("ˈ", "ˌ") if x.lower() in PLAIN else w)
        if any(c.isalpha() for c in t):
            out.append(t if t[-1] in ".!?" else t.rstrip(",;:") + ".")
    return out
