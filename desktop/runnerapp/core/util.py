import datetime as dt
import math


def rnd(x, n=0):
    """Felfelé kerekítés félnél (a Python round() bankári, a Kotliné nem – ez mindkét oldalon azonos)."""
    if x is None:
        return None
    k = 10 ** n
    return math.floor(x * k + 0.5) / k


def rint(x):
    return int(math.floor(x + 0.5))


def num(x, n=1):
    """Magyar számformátum: tizedesvessző, fölösleges nullák nélkül."""
    s = f"{rnd(x, n):.{n}f}"
    if "." in s:
        s = s.rstrip("0").rstrip(".")
    return ("0" if s == "-0" else s).replace(".", ",")


def pace(sec):
    s = rint(sec)
    return f"{s // 60}:{s % 60:02d}"


def clock(sec):
    s = rint(sec)
    return f"{s // 3600}:{s // 60 % 60:02d}:{s % 60:02d}" if s >= 3600 else f"{s // 60}:{s % 60:02d}"


def mean(xs):
    return sum(xs) / len(xs) if xs else None


def sd(xs):
    """Tapasztalati szórás; egy elemnél 0."""
    if len(xs) < 2:
        return 0.0
    m = mean(xs)
    return math.sqrt(sum((x - m) ** 2 for x in xs) / (len(xs) - 1))


def day(s):
    return dt.date.fromisoformat(s[:10])


def add_days(s, n):
    return (day(s) + dt.timedelta(days=n)).isoformat()


def days_between(a, b):
    return (day(b) - day(a)).days


def slope(xs, ys):
    """Legkisebb négyzetes egyenes meredeksége."""
    n = len(xs)
    if n < 2:
        return None
    mx, my = sum(xs) / n, sum(ys) / n
    d = sum((x - mx) ** 2 for x in xs)
    return sum((x - mx) * (y - my) for x, y in zip(xs, ys)) / d if d > 0 else None
