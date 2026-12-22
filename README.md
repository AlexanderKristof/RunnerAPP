# RunnerAPP

Saját, egyfelhasználós edzés-, futás- és étrendalkalmazás Performance Coach-csal: Android-app és Windows-alkalmazás, közös adatokkal. A teljes specifikáció: [SPEC.md](SPEC.md).

## Android-app telepítése

1. A GitHubon: **Actions → Android APK → a legutóbbi zöld futás → Artifacts → RunnerAPP-debug-apk**. Csomagold ki a zipet a telefonon (vagy a gépen), és nyisd meg az `.apk` fájlt.
2. A telefon rákérdez az ismeretlen forrásra: engedélyezd annak az appnak, amelyikből megnyitottad.

## Aláírt kiadás (`v*` tag)

A kiadáshoz egyszer kell kulcsot készíteni. Őrizd meg: ha elveszik, a következő verzió csak eltávolítás után telepíthető.

```bash
keytool -genkeypair -v -keystore release.jks -alias runnerapp -keyalg RSA -keysize 4096 -validity 10000
```

A repóban a **Settings → Secrets and variables → Actions** alatt vedd fel ezeket:

| Név | Érték |
|---|---|
| `KEYSTORE_BASE64` | a `release.jks` base64-ben: `base64 -w0 release.jks` (Windowson: `[Convert]::ToBase64String([IO.File]::ReadAllBytes("release.jks"))`) |
| `KEYSTORE_PASSWORD` | a tároló jelszava |
| `KEY_ALIAS` | `runnerapp` |
| `KEY_PASSWORD` | a kulcs jelszava |

Ezután egy `v1.0.0` alakú tag feltöltésére elkészül az aláírt APK, és a Release-hez csatolódik. A debug és a kiadott APK aláírása különbözik, ezért az egyikről a másikra váltás előtt az appot el kell távolítani (előtte szinkronizálj a PC-vel).

## Fejlesztés

Szinkronszerver:

```bash
cd desktop
python -m venv .venv
.venv/bin/pip install -r requirements.txt -r requirements-dev.txt
.venv/bin/python -m pytest
.venv/bin/python -m runnerapp.server
```

Android (JDK 21 és Android SDK kell hozzá):

```bash
cd android
./gradlew :core:test :app:testDebugUnitTest :app:assembleDebug
```
