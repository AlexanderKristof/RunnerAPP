import os
import pathlib
import sys

import pytest

sys.path.insert(0, str(pathlib.Path(__file__).resolve().parents[1]))
os.environ.setdefault("QT_QPA_PLATFORM", "offscreen")

from runnerapp.db import Database  # noqa: E402


@pytest.fixture
def db(tmp_path):
    return Database(f"sqlite:///{tmp_path / 't.db'}")
