# RunnerAPP

Saját, egyfelhasználós edzés-, futás- és étrendalkalmazás Performance Coach-csal. A teljes specifikáció: [SPEC.md](SPEC.md).

## Szinkronszerver (fejlesztői futtatás)

```bash
cd desktop
python -m venv .venv
.venv/bin/pip install -r requirements.txt -r requirements-dev.txt
.venv/bin/python -m pytest
.venv/bin/python -m runnerapp.server
```
