# RunnerAPP

Saját, egyfelhasználós edzés-, futás- és étrendalkalmazás Performance Coach-csal: Android-app és Windows-alkalmazás, közös adatokkal. A teljes specifikáció: [SPEC.md](SPEC.md).

| | Telefon | Windows |
|---|---|---|
| Futásrögzítés GPS-szel, hangos bemondással | ✓ | |
| Séták külön típusként, a futások statisztikáitól elválasztva | ✓ | ✓ |
| Pulzus, futások és séták az órából (Health Connect) | ✓ | szinkronnal |
| Futáselemzés térképpel, összehasonlítás, trendek, hőtérkép | ✓ | ✓ |
| GPX/TCX import, GPX export | ✓ | ✓ |
| Edzésnaplózás pihenőórával | ✓ | megtekintés |
| Heti terv, sablonszerkesztő, gyakorlattár | ✓ | ✓ |
| Étrendnapló, ételek, receptek, menü, bevásárlólista | ✓ | ✓ |
| Vonalkód-olvasás | ✓ | kézzel beírva |
| Coach-jelentés minden futáshoz, sétához, edzéshez, naphoz, héthez és hónaphoz | ✓ | ✓ |
| Testreszabható futástípusok, étkezések, célok, zónák, távok és határértékek | ✓ | ✓ |

Minden része ingyenes: nincs előfizetés, fizetős szolgáltatás vagy API-kulcs. (A Tailscale személyes csomagja is ingyenes.)

A tanácsok általános edzéselméleti útmutatások, nem orvosi tanácsok.

## Beüzemelés

A telefon a PC nélkül is teljesen használható. A PC-re akkor van szükség, ha nagy képernyőn is látni akarod az adataidat, vagy másolatot szeretnél róluk.

### 1. Android-app

1. A telefonon nyisd meg a **[Releases](https://github.com/AlexanderKristof/RunnerAPP/releases/latest)** oldalt, töltsd le a `RunnerAPP-v….apk` fájlt, és nyisd meg.
2. A telefon rákérdez az ismeretlen forrásra: engedélyezd annak az appnak, amelyikből megnyitottad.
3. Az első indításkor a varázsló végigvezet a profilon és a célokon.
4. Futás előtt engedélyezd a **helymeghatározást** és az **értesítéseket**.
5. Kapcsold ki az akkumulátor-optimalizálást, különben a rendszer futás közben leállíthatja a rögzítést. Samsungon: **Beállítások → Alkalmazások → RunnerAPP → Akkumulátor → Korlátlan**.

### 2. Pulzus a Galaxy Watch-ból

1. A telefonon a **Samsung Health → Beállítások → Health Connect** alatt engedélyezd az adatok megosztását (pulzus, edzés, lépések, alvás, testsúly).
2. A RunnerAPP-ban a **Futás** képernyő menüjében válaszd az **Az óra adatai** pontot, és add meg az engedélyeket. A korábbi futásaid és sétáid is átjönnek, utána óránként és minden megnyitáskor magától frissül.
3. Futáskor és sétánál indítsd el az edzést az órán is. A futás után az app megkeresi az azonos időszak pulzusát, és hozzárendeli. A Samsung Health néha csak percekkel vagy órákkal később adja át az adatot, ezért az app többször is próbálkozik.

### 3. Windows-app

1. A GitHubon a **[Releases](https://github.com/AlexanderKristof/RunnerAPP/releases/latest)** alól töltsd le és futtasd a `RunnerAPP-Setup-….exe` fájlt. Rendszergazdai jog nem kell.
2. A telepítő nincs aláírva, ezért a SmartScreen figyelmeztethet: **További információ → Futtatás mindenképpen**.
3. Az első indításkor a Windows tűzfal rákérdez a hálózati hozzáférésre. Engedélyezd, különben a telefon nem éri el a gépet.
4. Az ablak bezárása után a program a tálcán fut tovább, hogy a telefon szinkronizálni tudjon. Kilépni a tálcaikon jobb gombos menüjéből lehet. A **Beállításokban** bekapcsolható, hogy a Windows-zal együtt induljon.

### 4. Tailscale, hogy útközben is menjen a szinkron

1. Telepítsd a [Tailscale-t](https://tailscale.com/download) a PC-re és a telefonra is, és lépj be mindkettőn ugyanazzal a fiókkal.
2. A PC-n a RunnerAPP **Beállítások** oldala kiírja a gép címeit. A 100-zal kezdődő a Tailscale-cím.
3. A telefonon a **Beállítások → Szinkronizálás a PC-vel** alatt írd be a címet (pl. `http://100.101.102.103:5000`) és a tokent (a PC-n: **Token másolása**).

A szinkron ezután magától fut. Ha a PC ki van kapcsolva, a telefon összegyűjti a változásokat, és később küldi el. Ha ugyanazt mindkét helyen módosítottad, a későbbi módosítás marad meg.

A szerver a gép összes hálózatán figyel az 5000-es porton, de token nélkül minden `/api` hívást elutasít. A kapcsolat sima HTTP, a titkosítást a Tailscale adja: **a portot ne nyisd ki az internet felé a routeren**, és idegen Wi-Fin csak a Tailscale-címet használd.

### 5. Frissítés

1. Először a PC-t frissítsd: **Beállítások → Verzió és frissítés**. A program naponta kétszer magától is megnézi a GitHubon, van-e új kiadás (kikapcsolható), és gombnyomásra letölti, ellenőrzi és telepíti a mostani mappájába. A régi PC-program nem ismeri a testreszabás adatait, azzal az új telefonos app szinkronja hibát ad.
2. A telefonos app is magától frissül: Wi-Fin letölti az új kiadást, és akkor telepíti, amikor nem használod (futás és edzés közben soha). Az első alkalommal az Android engedélyt kér rá. Kézzel: **Beállítások → Verzió és frissítés**.
3. Az **Actions** alól letöltött próba-APK más aláírású és nem frissül magától. Ha ilyenről váltasz a kiadott appra, előbb szinkronizálj a PC-vel, és csak utána távolítsd el; az első képernyőn a **Már használtam: visszaállítás a PC-ről** mindent visszatölt.

A régi futásjelentések az első indításkor újraszámolódnak.

## Performance Coach

Minden jelentés ugyanúgy épül fel: **Számok · Ami jól ment · Amin javíts · Hatás a hétre · Evés · Következő futás**. A legfontosabb 3–6 megállapítás látszik, a többi a **Több megállapítás** gombbal nyílik. A **Miért?** megmutatja, miből következik, a **Mutasd** kijelöli a szakaszt a térképen és a grafikonokon. Ha a heti terven is változtatni érdemes, egy gomb átírja.

A Coach a saját zónáidhoz, tervedhez és az utóbbi 8 heted átlagához mér. Ha valamilyen adat hiányzik, a többiből akkor is készül jelentés, és kiírja, mi hiányzott.

A **Testreszabás** oldalon (telefonon a Beállításokból, PC-n a bal oldali menüből) minden határérték és lista átírható, és szinkronizálódik.

## Adatok és mentés

- PC: `%APPDATA%\RunnerAPP` (`runnerapp.db` az adatbázis, `config.json` a token és a beállítások). A mentéshez lépj ki a programból, és másold át a mappát.
- Telefon: az app saját tárhelyén. Eltávolításkor törlődik, ezért előtte szinkronizálj.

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
| `KEY_ALIAS` | elhagyható, ha `runnerapp` |
| `KEY_PASSWORD` | elhagyható, ha ugyanaz, mint a tárolóé |

A verziószám a `shared/version.txt` fájlban van, a telefonos és a Windows-program is ezt mutatja. Új kiadáshoz írd át, majd töltsd fel az ugyanilyen számú taget (pl. `v1.0.1`): elkészül a Windows-telepítő és az aláírt APK, és a Release-hez csatolódnak. A Windows-telepítőhöz nem kell kulcs; kulcs nélkül csak az APK marad ki. A debug és a kiadott APK aláírása különbözik, ezért az egyikről a másikra váltás előtt az appot el kell távolítani (előtte szinkronizálj a PC-vel). A kulcsot őrizd meg: ha elvész, a telefon az új kiadást csak eltávolítás után engedi telepíteni. Ha a kulcsot a kiadás után adod meg, az **Actions → Android APK → Run workflow** a tagre indítva pótolja az APK-t.

## Fejlesztés

Windows-app és szinkronszerver (Python 3.12):

```bash
cd desktop
python -m venv .venv
.venv/bin/pip install -r requirements.txt -r requirements-dev.txt
.venv/bin/python -m pytest
.venv/bin/python -m runnerapp
```

A `python -m runnerapp.server` csak a szervert indítja, ablak nélkül. A telepítőt a `desktop.yml` készíti (PyInstaller és Inno Setup), majd telepíti és végig is próbálja.

Android (JDK 21 és Android SDK kell hozzá):

```bash
cd android
./gradlew :core:test :app:testDebugUnitTest :app:assembleDebug
```

Az elemző és Coach-logika Kotlinban és Pythonban is megvan. A `shared/testdata` közös mintái mindkét oldalon ugyanazt az eredményt várják el.

A Coach szabályai nem a kódban vannak: a `shared/coach/rules.json` tartalmazza a feltételeket, a szövegváltozatokat és az indoklásokat, a `shared/coach/config.json` pedig a határértékeket és a listákat. Új szabályhoz elég egy új elem a `rules.json`-ban. A közös minták újragenerálása: `python shared/tools/build_testdata.py`. A telefon adatbázis-osztályai a `shared/schema.json`-ból készülnek (`python shared/tools/gen_entities.py`).

## Felhasznált elemek és licencek

- PySide6: LGPLv3. PySide6-Fluent-Widgets: GPLv3, a szerzője a kereskedelmi használatot külön licenchez köti. Ha a Windows-programot másnak is továbbadod, a GPLv3 feltételei vonatkoznak rá.
- Leaflet (BSD-2), Apache ECharts (Apache-2.0), MapLibre (BSD-2).
- Térkép: © OpenStreetMap közreműködői (ODbL). Bolti termékek: [Open Food Facts](https://world.openfoodfacts.org) (ODbL).
- A gyakorlatok leírása és animációja saját készítésű. A beépített ételek tápértékei közelítő értékek, az Ételek között átírhatók.
