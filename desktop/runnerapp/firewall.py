"""A Windows tűzfala: beengedi-e a telefont a szinkronszerverhez, és egygombos engedélyezés."""
import os
import sys

RULES = r"SYSTEM\CurrentControlSet\Services\SharedAccess\Parameters\FirewallPolicy\FirewallRules"
FROM = "LocalSubnet,100.64.0.0/10"  # csak az otthoni hálózat és a Tailscale
PROFILES = {"Domain", "Private", "Public"}


def judge(rules: list[str], exe: str, port: int) -> bool:
    """Igaz, ha a bejövő TCP-kapcsolat minden hálózattípuson engedélyezett; a tiltó szabály mindig erősebb."""
    ok = set()
    for r in rules:
        kv = [x.split("=", 1) for x in r.split("|") if "=" in x]
        d = dict(kv)
        if d.get("Active") != "TRUE" or d.get("Dir") != "In" or d.get("Protocol", "6") != "6":
            continue
        if os.path.expandvars(d.get("App", "")).lower() != exe.lower():
            continue
        ports = [v for k, v in kv if k.startswith("LPort")]
        if ports and str(port) not in ports:
            continue
        on = {v for k, v in kv if k == "Profile"} or PROFILES
        if d.get("Action") == "Block":
            return False
        ok |= on
    return ok >= PROFILES


def allowed(port: int, exe: str = "") -> bool:
    """Csak a telepített Windows-programnál vizsgáljuk; ha a szabályok nem olvashatók, nem riasztunk."""
    if sys.platform != "win32" or not (exe or getattr(sys, "frozen", False)):
        return True
    import winreg
    out = []
    try:
        with winreg.OpenKey(winreg.HKEY_LOCAL_MACHINE, RULES) as k:
            for i in range(winreg.QueryInfoKey(k)[1]):
                out.append(str(winreg.EnumValue(k, i)[1]))
    except OSError:
        return True
    return judge(out, exe or sys.executable, port)


def command(port: int, exe: str) -> str:
    """A program régi (akár tiltó) szabályai helyett egyetlen, szűk engedély."""
    n = "netsh advfirewall firewall"
    return (f'/c "{n} delete rule name=all dir=in program="{exe}" & '
            f'{n} add rule name=RunnerAPP dir=in action=allow program="{exe}" protocol=TCP localport={port} remoteip={FROM} profile=any"')


def allow(port: int, exe: str = "") -> bool:
    """Rendszergazdai kérdést nyit meg. Hamis, ha a felhasználó nemet mondott."""
    import ctypes
    return ctypes.windll.shell32.ShellExecuteW(None, "runas", os.path.join(os.environ["SystemRoot"], "System32", "cmd.exe"), command(port, exe or sys.executable), None, 0) > 32
