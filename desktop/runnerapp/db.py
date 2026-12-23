"""SQLite-tárolás a shared/schema.json alapján, SQLAlchemy Core-ral.

Minden táblában van egy csak szerveroldali `synced_at` oszlop: mikor (a szerver órája szerint)
került be vagy módosult itt a sor. A telefon ez alapján kapja meg a változásokat, így a két óra
eltérése nem okoz kimaradást. Az ütközést az `updated_at` dönti el.
"""
import datetime as dt
import json
import random
import threading
import uuid

import sqlalchemy as sa

from .paths import shared_dir

NS = uuid.UUID("6f6b6f73-7275-6e6e-6572-617070000001")
SEED_TIME = "2025-01-01T00:00:00.000000Z"
COMMON = ("id", "updated_at", "deleted")
TYPES = {"text": sa.Text, "int": sa.Integer, "real": sa.Float}


def uid(kind: str, key: str) -> str:
    return str(uuid.uuid5(NS, f"{kind}:{key}"))


def iso(t: dt.datetime) -> str:
    return t.astimezone(dt.timezone.utc).strftime("%Y-%m-%dT%H:%M:%S.%fZ")


def now_iso() -> str:
    return iso(dt.datetime.now(dt.timezone.utc))


def normalize_time(s: str) -> str:
    """Azonos szélességű ISO UTC alak, hogy a szöveges összehasonlítás időrendet adjon."""
    t = dt.datetime.fromisoformat(s.replace("Z", "+00:00"))
    return iso(t if t.tzinfo else t.replace(tzinfo=dt.timezone.utc))


def load_schema() -> dict:
    return json.loads((shared_dir() / "schema.json").read_text("utf-8"))["tables"]

OLD_NAMES = ("A edzés", "B edzés", "Push", "Pull", "Legs", "Felsőtest", "Alsótest")  # az 1.2.1-ig


class Database:
    def __init__(self, url: str, seed: bool = True):
        kw = {"connect_args": {"check_same_thread": False, "timeout": 30}}
        if url in ("sqlite://", "sqlite:///:memory:"):
            kw["poolclass"] = sa.pool.StaticPool
        self.engine = sa.create_engine(url, **kw)
        self.lock = threading.RLock()  # írás és szinkron egyszerre csak egy szálon: a synced_at így szigorúan nő
        self.schema = load_schema()
        self.meta = sa.MetaData()
        self.t = {}
        for name, cols in self.schema.items():
            self.t[name] = sa.Table(
                name, self.meta,
                sa.Column("id", sa.Text, primary_key=True),
                *[sa.Column(c, TYPES[ty]) for c, ty in cols.items()],
                sa.Column("updated_at", sa.Text, nullable=False),
                sa.Column("deleted", sa.Integer, nullable=False, default=0),
                sa.Column("synced_at", sa.Text, nullable=False, default="", index=True),
            )
        self.meta.create_all(self.engine)
        self._add_missing_columns()
        with self.engine.connect() as c:
            self._last = max([c.execute(sa.select(sa.func.max(t.c.synced_at))).scalar() or "" for t in self.t.values()] + [""])
        self.listeners = []
        self.serial = self._serial()
        if seed:
            self.seed()

    def _serial(self) -> int:
        """Az adatbázis egyedi száma. Ha a telefon mást lát, mint eddig (új gép, visszaállított mentés), mindent újra elküld."""
        with self.engine.begin() as c:
            n = c.exec_driver_sql("PRAGMA user_version").scalar()
            if not n:
                n = random.randrange(1, 2 ** 31)
                c.exec_driver_sql(f"PRAGMA user_version={n}")
        return n

    def drop_points(self, run_ids) -> int:
        """Részletes futásadatok törlése csak ezen a gépen: az időbélyeg nem változik, így a telefon a saját beállítása szerint dönt."""
        t, n = self.t["run_points"], 0
        with self.lock:
            with self.engine.begin() as c:
                for i in run_ids:
                    n += c.execute(t.update().where(t.c.run_id == i, t.c.deleted == 0, t.c.data != "").values(data="")).rowcount
            if n:
                with self.engine.connect().execution_options(isolation_level="AUTOCOMMIT") as c:
                    c.exec_driver_sql("VACUUM")
        return n

    def _add_missing_columns(self):
        insp = sa.inspect(self.engine)
        with self.engine.begin() as c:
            for name, t in self.t.items():
                have = {x["name"] for x in insp.get_columns(name)}
                for col in t.columns:
                    if col.name not in have:
                        c.exec_driver_sql(f'ALTER TABLE "{name}" ADD COLUMN "{col.name}" {col.type.compile(self.engine.dialect)}')

    def seed(self):
        """A közös JSON-ok betöltése. Meglévő (akár módosított) sort nem ír felül."""
        d = shared_dir() / "seed"
        with self.lock, self.engine.begin() as c:
            for f in ("exercises.json", "foods.json", "templates.json"):
                for table, rows in json.loads((d / f).read_text("utf-8")).items():
                    if rows:
                        c.execute(sa.dialects.sqlite.insert(self.t[table]).on_conflict_do_nothing(), [{**r, "synced_at": ""} for r in rows])
                    if table == "workout_templates":  # a régi, semmitmondó gyári nevek cseréje; amit átneveztél, az marad
                        t = self.t[table]
                        for r in rows:
                            c.execute(t.update().where(t.c.id == r["id"], t.c.name.in_(OLD_NAMES)).values(name=r["name"], note=r["note"]))

    # --- időbélyeg ---
    def _tick(self) -> str:
        n = now_iso()
        if n <= self._last:
            n = iso(dt.datetime.fromisoformat(self._last.replace("Z", "+00:00")) + dt.timedelta(microseconds=1))
        self._last = n
        return n

    # --- helyi olvasás és írás (asztali felület) ---
    def rows(self, table: str, order: str | None = None, include_deleted=False, **where) -> list[dict]:
        t = self.t[table]
        q = sa.select(t)
        if not include_deleted:
            q = q.where(t.c.deleted == 0)
        for k, v in where.items():
            q = q.where(t.c[k] == v)
        if order:
            q = q.order_by(t.c[order.lstrip("-")].desc() if order[0] == "-" else t.c[order])
        with self.engine.connect() as c:
            return [self._public(r) for r in c.execute(q).mappings()]

    def get(self, table: str, id_: str) -> dict | None:
        r = self.rows(table, id=id_)
        return r[0] if r else None

    def put(self, table: str, row: dict) -> dict:
        """Beszúrás vagy módosítás; a meg nem adott mezők megmaradnak."""
        t = self.t[table]
        with self.lock:
            with self.engine.begin() as c:
                id_ = row.get("id") or str(uuid.uuid4())
                old = c.execute(sa.select(t).where(t.c.id == id_)).mappings().first()
                new = {k: None for k in self.schema[table]} | (dict(old) if old else {}) | {k: v for k, v in row.items() if k in t.c}
                # az új időbélyeg akkor is nagyobb a réginél, ha a telefon órája siet
                stamp = now_iso()
                if old and stamp <= old["updated_at"]:
                    stamp = iso(dt.datetime.fromisoformat(old["updated_at"].replace("Z", "+00:00")) + dt.timedelta(microseconds=1))
                new.update(id=id_, updated_at=stamp, deleted=int(row.get("deleted", 0)), synced_at=self._tick())
                c.execute(sa.dialects.sqlite.insert(t).values(new).on_conflict_do_update(index_elements=["id"], set_=new))
        return self._public(new)

    def delete(self, table: str, id_: str) -> None:
        if self.get(table, id_):
            self.put(table, {"id": id_, "deleted": 1})

    @staticmethod
    def _public(r) -> dict:
        d = dict(r)
        d.pop("synced_at", None)
        return d

    # --- szinkron ---
    def sync(self, since: str, changes: dict, limit: int = 500) -> dict:
        since = normalize_time(since) if since else ""
        clean = {}
        for table, rows in changes.items():
            if table not in self.t:
                raise ValueError(f"ismeretlen tábla: {table}")
            clean[table] = [self._validate(table, r) for r in rows]
        with self.lock:
            applied = {}  # (tábla, id) -> synced_at; ezeket nem küldjük vissza
            with self.engine.begin() as c:
                for table, rows in clean.items():
                    t = self.t[table]
                    for r in rows:
                        old = c.execute(sa.select(t).where(t.c.id == r["id"])).mappings().first()
                        if old and old["updated_at"] > r["updated_at"]:
                            # a szerveré az újabb: a telefon biztosan kapja meg, még ha régebben szinkronizálta is
                            c.execute(t.update().where(t.c.id == r["id"]).values(synced_at=self._tick()))
                            continue
                        if old and old["updated_at"] == r["updated_at"]:
                            continue
                        r["synced_at"] = self._tick()
                        c.execute(sa.dialects.sqlite.insert(t).values(r).on_conflict_do_update(index_elements=["id"], set_=r))
                        applied[(table, r["id"])] = r["synced_at"]
            out, server_time, more = self._changes_since(since, limit, applied)
        for f in self.listeners:  # üres lista: a telefon bejelentkezett, de nem hozott újat
            f(sorted({t for t, _ in applied}))
        return {"db": self.serial, "server_time": server_time, "changes": out, "has_more": more}

    def _changes_since(self, since, limit, skip):
        found = []
        with self.engine.connect() as c:
            for name, t in self.t.items():
                q = sa.select(t).where(t.c.synced_at > since, t.c.synced_at != "").order_by(t.c.synced_at).limit(limit + 1 + len(skip))
                found += [(r["synced_at"], name, r) for r in c.execute(q).mappings()]
        found.sort(key=lambda x: x[0])
        out, n, last = {}, 0, since
        for stamp, name, r in found:
            if skip.get((name, r["id"])) != stamp:
                if n == limit:
                    return out, last, True
                out.setdefault(name, []).append(self._public(r))
                n += 1
            last = stamp
        return out, last or self._tick(), False

    def _validate(self, table, r):
        if not isinstance(r, dict) or not isinstance(r.get("id"), str) or not r["id"] or not isinstance(r.get("updated_at"), str):
            raise ValueError(f"hibás sor: {table}")
        row = {"id": r["id"], "updated_at": normalize_time(r["updated_at"]), "deleted": 1 if r.get("deleted") else 0}
        for col, ty in self.schema[table].items():
            v = r.get(col)
            if v is not None:
                if isinstance(v, (dict, list)):
                    raise ValueError(f"hibás érték: {table}.{col}")
                v = str(v) if ty == "text" else int(v) if ty == "int" else float(v)
            row[col] = v
        return row
