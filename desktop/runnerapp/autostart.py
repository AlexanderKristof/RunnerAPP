"""Indítás a Windows-zal együtt (a felhasználó saját Run kulcsában, rendszergazdai jog nélkül)."""
import pathlib
import sys

KEY, NAME = r"Software\Microsoft\Windows\CurrentVersion\Run", "RunnerAPP"


def command() -> str:
    if getattr(sys, "frozen", False):
        return f'"{sys.executable}" --tray'
    return f'"{pathlib.Path(sys.executable).with_name("pythonw.exe")}" -m runnerapp --tray'


def set_enabled(on: bool) -> bool:
    """False, ha ezen a rendszeren nem lehet beállítani."""
    if sys.platform != "win32":
        return False
    import winreg
    with winreg.CreateKey(winreg.HKEY_CURRENT_USER, KEY) as k:
        if on:
            winreg.SetValueEx(k, NAME, 0, winreg.REG_SZ, command())
        else:
            try:
                winreg.DeleteValue(k, NAME)
            except FileNotFoundError:
                pass
    return True
