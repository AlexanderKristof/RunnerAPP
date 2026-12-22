# pyinstaller runnerapp.spec  ->  dist/RunnerAPP/
a = Analysis(
    ["run.py"],
    datas=[("../shared/schema.json", "shared"), ("../shared/version.txt", "shared"), ("../shared/seed", "shared/seed"), ("../shared/coach", "shared/coach"), ("runnerapp/web", "runnerapp/web"), ("runnerapp/assets", "runnerapp/assets")],
    hiddenimports=["sqlalchemy.dialects.sqlite"],
    excludes=["tkinter", "pytest", "PIL", "PySide6.QtQuick3D", "PySide6.Qt3DCore", "PySide6.QtCharts", "PySide6.QtDataVisualization", "PySide6.QtMultimedia"],
)
pyz = PYZ(a.pure)
exe = EXE(pyz, a.scripts, exclude_binaries=True, name="RunnerAPP", console=False, icon="runnerapp/assets/icon.ico")
coll = COLLECT(exe, a.binaries, a.datas, name="RunnerAPP")
