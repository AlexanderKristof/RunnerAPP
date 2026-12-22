"""Napi biztonsági mentés egy választott mappába (lehet a Google Drive, OneDrive vagy Dropbox helyi mappája is)."""
import os
import pathlib
import random
import sqlite3
from contextlib import closing

from .store import today

KEEP = 14
NAME = "RunnerAPP-mentes-{}.db"


def run(db: pathlib.Path, folder: str) -> pathlib.Path:
    """Mentés a mai dátummal; a felhőmappába csak a kész fájl kerül. A legutóbbi 14 mentés marad meg."""
    out = pathlib.Path(folder)
    if not out.is_dir():
        raise OSError("a mentési mappa nem érhető el")
    dst, tmp = out / NAME.format(today()), pathlib.Path(db).with_suffix(".mentes")
    try:
        tmp.unlink(missing_ok=True)
        with closing(sqlite3.connect(db, timeout=30)) as a, closing(sqlite3.connect(tmp)) as b:
            a.backup(b)
        part = dst.with_suffix(".resz")
        part.write_bytes(tmp.read_bytes())
        os.replace(part, dst)
    finally:
        tmp.unlink(missing_ok=True)
    for old in sorted(out.glob(NAME.format("*")))[:-KEEP]:
        old.unlink(missing_ok=True)
    return dst


def check(path) -> None:
    """Hibát dob, ha a fájl nem ép RunnerAPP-mentés."""
    try:
        with closing(sqlite3.connect(f"{pathlib.Path(path).resolve().as_uri()}?mode=ro", uri=True)) as c:
            names = {x[0] for x in c.execute("SELECT name FROM sqlite_master WHERE type='table'")}
            if not {"runs", "goals", "settings"} <= names or c.execute("PRAGMA quick_check").fetchone()[0] != "ok":
                raise ValueError
    except (sqlite3.DatabaseError, ValueError):
        raise ValueError("Ez nem ép RunnerAPP-mentés.") from None


def stage(src, data: pathlib.Path) -> None:
    """A visszaállítás a következő indításkor lép életbe, amikor az adatbázist még senki nem használja."""
    check(src)
    tmp = data / "visszaallitas.resz"
    tmp.write_bytes(pathlib.Path(src).read_bytes())
    with closing(sqlite3.connect(tmp)) as c:  # új szám: a telefon így tudja, hogy mindent újra el kell küldenie
        c.execute(f"PRAGMA user_version={random.randrange(1, 2 ** 31)}")
        c.commit()
    os.replace(tmp, data / "visszaallitas.db")


def apply_staged(data: pathlib.Path) -> bool:
    new, db = data / "visszaallitas.db", data / "runnerapp.db"
    if not new.exists():
        return False
    for x in ("-wal", "-shm", "-journal"):
        (data / f"runnerapp.db{x}").unlink(missing_ok=True)
    if db.exists():
        os.replace(db, data / "runnerapp-visszaallitas-elott.db")
    os.replace(new, db)
    return True
