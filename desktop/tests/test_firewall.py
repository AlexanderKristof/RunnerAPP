import os
import sys
import time

import pytest

from runnerapp import firewall as f

EXE = r"C:\Users\Teszt Elek\AppData\Local\Programs\RunnerAPP\RunnerAPP.exe"


def rule(action="Allow", app=EXE, extra="", active="TRUE"):
    return f"v2.33|Action={action}|Active={active}|Dir=In|Protocol=6|{extra}App={app}|Name=RunnerAPP|"


def test_judge():
    assert not f.judge([], EXE, 5000)
    assert f.judge([rule()], EXE.upper(), 5000)
    assert f.judge([rule(extra="LPort=5000|")], EXE, 5000) and not f.judge([rule(extra="LPort=80|")], EXE, 5000)
    assert not f.judge([rule(), rule("Block")], EXE, 5000), "a tiltás erősebb"
    assert f.judge([rule(), rule("Block", active="FALSE"), rule("Block", app="C:\\mas.exe")], EXE, 5000)
    assert not f.judge([rule(extra="Profile=Private|")], EXE, 5000), "nyilvánosnak jelölt otthoni Wi-Fin nem érne el"
    assert f.judge([rule(extra="Profile=Private|Profile=Domain|"), rule(extra="Profile=Public|")], EXE, 5000)


@pytest.mark.skipif(sys.platform != "win32" or not os.environ.get("CI"), reason="a valódi tűzfalat csak a CI Windows-gépén állítjuk")
def test_real_firewall(tmp_path):
    exe = str(tmp_path / "Proba App" / "RunnerAPP.exe")
    assert not f.allowed(5000, exe)
    assert f.allow(5000, exe)
    for _ in range(40):
        if f.allowed(5000, exe):
            break
        time.sleep(0.5)
    assert f.allowed(5000, exe)
