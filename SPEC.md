# Edzés- és futóalkalmazás Performance Coach-csal – specifikáció (Claude Code-nak)
Cél
Saját, egyfelhasználós, széles körű edzés-, futás- és étrendalkalmazás.

* Android app (APK) a telefonon (Samsung Galaxy A34): edzéstervezés és -naplózás, futások térképpel és elemzéssel, étrendnapló nagy ételadatbázissal. Offline-first: minden a telefonon tárolódik, és akkor is működik, ha a PC ki van kapcsolva.
* Windows-alkalmazás (Windows 11 kinézet): PySide6 + QFluentWidgets, beépített Flask szinkronszerverrel és SQLite-tal. Amikor a PC fut, a telefon szinkronizál vele, és a gépen is látszik minden: térképek, grafikonok, Coach-elemzések, tervszerkesztő.
* Futások: az app maga rögzíti őket a telefon GPS-ével (útvonal, táv, tempó, térkép). A pulzust és a kadenciát a Samsung Galaxy Fit3 adja: Fit3 → Samsung Health → Health Connect → az app utólag párosítja hozzá a futáshoz.
* A kód GitHubon van, az APK-t GitHub Actions építi, és onnan töltöm le.

Repo felépítése

```
/android            Kotlin + Jetpack Compose app
/desktop            Windows-app: PySide6 + QFluentWidgets, beépített Flask szinkronszerver, SQLite
/shared/seed        JSON seed adatok (gyakorlatok, ételek, gyakorlatképek) – mindkét oldal ebből tölt
/shared/testdata    minta futások/edzések elvárt elemzési eredményekkel (Kotlin és Python tesztekhez)
/.github/workflows  android.yml (APK build), desktop.yml (Windows .exe build)
SPEC.md
README.md           telepítés és indítás lépései magyarul
```

0. Első indítás: profil, célok, mód
Varázsló az első indításkor (később a Profil képernyőn bármikor módosítható):

* Személyes adatok: nem, életkor, magasság, testsúly, (opcionális) testzsír %, nyugalmi pulzus, maxpulzus (ha nem ismert: becslés 220 − életkor, később a futásokból felülírható a mért maximummal), sportmúlt (mióta sportol, milyen sportok, jelenlegi heti edzésszám), jelenlegi futószint (pl. legutóbbi futás: táv, idő, átlagpulzus), sérülések vagy korlátozások (szabad szöveg + gyakori pontok: térd, combhajlító, váll, hát), elérhető napok és napi idő, eszközök.
* Mód: Csak futás / Csak edzés / Futás + edzés. Átváltható, és ilyenkor az app újragenerálja a tervet.
* Célok (több is választható, egy elsődleges): állóképesség, gyorsaság, adott táv (5 km / 10 km / félmaraton, céldátummal és célidővel), fogyás, izomtömeg, erő, általános fittség, sportág-specifikus (pl. foci: ismételt sprintek, irányváltás).
* Ebből számolódik: kalóriacél (Mifflin–St Jeor × aktivitás ± cél), fehérjecél (1,6–2,2 g/ttkg), pulzuszónák (Karvonen-módszerrel, ha a nyugalmi pulzus ismert), tempózónák (a legutóbbi futásból becsült, később a futásokból frissített), és a kezdő heti terv.

Program-generátor

* A cél, a mód, a szint és az elérhető napok alapján heti tervet generál: futónapok (könnyű / tempó / intervall / hosszú / regeneráló), edzésnapok (sablon a saját eszközökből), pihenőnap.
* Célonkénti nézetek (fülek/ablakok): pl. „Állóképesség”, „Gyorsaság”, „Erő”, „Fogyás”. Mindegyik fül mutatja a célhoz tartozó edzéseket, a haladást és a következő lépést. A fülek között szabadon lehet váltani, és az elsődleges cél bármikor átállítható.
   * Állóképesség: Z2-volumen, hosszú futás fokozatos növelése, aerob hatékonyság trendje.
   * Gyorsaság: intervallumok (pl. 6×400 m, 5×1 km), emelkedős futás, laza gyorsítások (strides), tempófutás; 1 km / 5 km becsült idő.
   * Erő/izom: progresszió gyakorlatonként, volumen izomcsoportonként.
   * Fogyás: kalóriamérleg, súlytrend, heti átlag.
* Alkalmazkodás: a terv hetente frissül az elvégzett edzések, a futások mutatói és a visszajelzések alapján (pl. kimaradt edzés → nem duplázza, hanem átütemezi; túl magas pulzus könnyű tempónál → több Z2; jól megy → óvatos emelés, max. ~10%/hét).
* Minden generált edzés szerkeszthető, cserélhető, és a generátor ezt figyelembe veszi.

1. Gyakorlatkönyvtár és edzésszerkesztő
Gyakorlatkönyvtár (seed: legalább 150 gyakorlat, bővíthető saját gyakorlattal):

* Mezők: név (magyar), angol név, izomcsoportok (elsődleges/másodlagos), eszköz (testsúly, kézisúlyzó, rúd, gumiszalag, húzódzkodó, tolódzkodó, gép, kettlebell…), mozgásminta (guggolás, csípőhajlítás, vízszintes/függőleges nyomás és húzás, törzs, kardió), nehézség (1–3), mérés típusa (ismétlés, ismétlés+súly, idő, táv), rövid leírás 3–5 lépésben, gyakori hibák, egyoldalas-e.
* Szűrés eszköz szerint („csak ami otthon van”), izomcsoport és mozgásminta szerint, kereséssel.
* A felhasználó beállíthatja a saját eszközeit (pl. 12 kg kézisúlyzó, húzódzkodó, tolódzkodó, sárga gumiszalag), és a szűrés alapból ehhez igazodik.

Edzésszerkesztő:

* Edzéssablon létrehozása (pl. „A edzés”): gyakorlatok sorrendje, sorozat, ismétlés-tartomány, tartalékismétlés (RIR), pihenőidő, megjegyzés. Szuperszett-csoportosítás.
* Gyakorlatcsere egy gombbal: ugyanabból a mozgásmintából és izomcsoportból, a saját eszközökkel elvégezhető alternatívák.
* Heti terv: melyik napon melyik sablon vagy futás. Kész sablonok seedként: otthoni full body A/B, push/pull/legs, felsőtest/alsótest.
* Edzés közben: sorozatonként ismétlés és súly felvitele, pihenőidő-számláló rezgéssel, a múltkori eredmény mutatása, és javaslat a következőre (kettős progresszió: ha minden sorozat elérte a tartomány tetejét, akkor több ismétlés vagy súly következik).
* Statisztika gyakorlatonként: becsült 1RM (Epley), összvolumen, ismétlésrekordok, grafikon.

2. Futások: térkép, adatok, elemzés
Adatforrások:

1. Saját GPS-rögzítés az appban (ELSŐDLEGES forrás):
   * Foreground service a telefon GPS-ével (Fused Location Provider, 1 mp-es pontok, nagy pontosság). Állandó értesítés a futás közben, a képernyő zárva is rögzít.
   * Futás képernyő: start / szünet / folytatás / stop gombok (a stop hosszú nyomásra, hogy véletlenül ne álljon le), élő térkép az útvonallal, eltelt idő, táv, aktuális és átlagtempó, aktuális km tempója.
   * Hangjelzés és magyar nyelvű hangbemondás (TextToSpeech) minden km-nél: táv, idő, az utolsó km tempója. Opcionálisan figyelmeztetés, ha a tempó kilép a beállított tartományból.
   * Automatikus szünet, ha áll a felhasználó (pl. lámpánál); GPS-zaj szűrése (pontatlan pontok eldobása, ugrások kiszűrése, simítás).
   * Akkumulátor-optimalizálás alóli kivétel kérése, hogy a Samsung ne állítsa le a rögzítést a háttérben.
   * A futás végén a pulzust, a kadenciát és a lépésszámot a Health Connectből (a Fit3 adatai a Samsung Healthen keresztül) párosítja hozzá időbélyeg alapján. Mivel a Samsung Health késve szinkronizál, a párosítást később is újra lehessen futtatni („Pulzusadatok frissítése” gomb, plusz automatikus újrapróbálás 1 órán belül).
   * Futás típusa a mentéskor választható: könnyű / tempó / intervall / hosszú / verseny.
2. Health Connect import: a Samsung Healthben (Fit3-mal) rögzített futások `ExerciseSessionRecord` + `ExerciseRoute` (ha van), `DistanceRecord`, `HeartRateRecord`, `StepsCadenceRecord`, `SpeedRecord`, `StepsRecord`, `TotalCaloriesBurnedRecord`. Duplikáció ellen a rekord-azonosítóval tárolja, és nem importálja azt a futást, amit az app maga már rögzített (időbeli átfedés alapján).
3. GPX/TCX import fájlból, és GPX-export minden futásból.

Futás részletei képernyő:

* Térkép: OpenStreetMap csempékkel (Androidon MapLibre vagy osmdroid, a PC-n Leaflet), API-kulcs nélkül. Az útvonal színezhető tempó, pulzus vagy kadencia szerint. Km-jelölők a térképen.
* Összesítő: táv, idő, átlagtempó, mozgási idő, átlag- és maxpulzus, kadencia, lépéshossz (táv / lépésszám), szintkülönbség, kalória.
* Km-részidők táblázata (tempó, pulzus, kadencia km-enként).
* Grafikonok az idő vagy a táv függvényében: tempó, pulzus, kadencia; idő a pulzuszónákban (Z1–Z5, a beállított maxpulzus alapján).
* Séta- és állásszakaszok felismerése (pl. 3:00/km-nél lassabb szakaszok külön jelölve).

Elemzés az előző futásokhoz képest:

* Aerob hatékonyság: tempó azonos pulzuson (pl. Z2-ben átlagos tempó), trend az utolsó 4–8 hétben. Ez mutatja, hogy fejlődik-e az állóképesség.
* Pulzusdrift: az első és a második félidő tempó/pulzus aránya (decoupling %). 5% alatt jó.
* Kadencia- és lépéshossz-trend.
* Heti és havi kilométer, futások száma, leghosszabb futás.
* Rekordok: 1 km, 5 km, 10 km legjobb idő (a futásokon belüli legjobb szakasz alapján), leghosszabb táv.
* Összehasonlítás egy kiválasztott korábbi futással, vagy azonos útvonalon a korábbiakkal (útvonal-hasonlóság alapján).

Tanácsok (szabályalapú motor, nem AI; minden tanácsnál látszik, miből következik):

* Ha a „könnyű” futás pulzusa >80%-ban Z2 felett volt → „Lassíts, a könnyű futás legyen tényleg könnyű.”
* Ha a heti km több mint 10–15%-kal nő az előző héthez képest → figyelmeztetés a túlterhelésre.
* Ha a tempó azonos pulzuson javul → pozitív visszajelzés számokkal.
* Ha a kadencia tartósan 160 alatt van → rövidebb, gyorsabb lépések javaslata.
* Ha a drift magas, vagy a nyugalmi/futás eleji pulzus szokatlanul magas → „pihenőnap vagy könnyebb futás javasolt”.
* Ha több egymást követő napon is volt futás erős edzéssel → regenerációs emlékeztető.
* A tanácsok általános edzéselméleti útmutatások, nem orvosi tanácsok. Ezt az app egyszer, az első indításkor írja ki.

Futótervek: kész sablonok (pl. 5 km javítás, 10 km felkészülés, alap-állóképesség), heti struktúra (könnyű / tempó / intervall / hosszú futás), a célpulzus- és tempózónák a saját adatokból számolva.
3. Étrend: ételadatbázis és összeállítás
Ételadatbázis:

* Seed: legalább 300 gyakori étel és alapanyag 100 g-ra vetítve (kcal, fehérje, szénhidrát, zsír, rost, só), magyar nevekkel, kategóriákkal (hús, hal, tejtermék, tojás, gabona, zöldség, gyümölcs, olaj, édesség, ital, magyar ételek – pl. gulyás, halászlé, rakott krumpli, főzelékek, pörkölt, bejgli –, gyorséttermi ételek, bolti termékek). Forrásként nyílt adatbázisok használhatók (pl. USDA FoodData Central), a magyar ételekre becsült receptértékek.
* Vonalkód-olvasás (kamera, ML Kit) és keresés az Open Food Facts nyílt adatbázisában (online, ingyenes). A talált termék elmentődik a helyi adatbázisba.
* Saját étel és saját recept: hozzávalók grammal, adagszám, ebből automatikusan számolt makrók.
* Gyakori adagméretek (pl. 1 tojás = 55 g, 1 szelet pirítós = 30 g).

Napló és összeállítás:

* Étkezésenként (reggeli, tízórai, ebéd, uzsonna, vacsora, extra) ételek grammal, vagy egy mentett „étkezés-sablon” egy kattintással (pl. a régi R1, E1 kódok).
* Napi cél: kcal, fehérje, szénhidrát, zsír. A cél kiszámolható (Mifflin–St Jeor + aktivitás + cél: fogyás/szinten tartás/tömegnövelés), vagy kézzel megadható. Edzés- és pihenőnapra külön cél.
* Napi és heti összesítő, makrók kördiagramon, fehérje az egész napra elosztva.
* Étrendgenerátor (szabályalapú): a kedvenc/engedélyezett ételekből napi menüt állít össze a kcal- és fehérjecélhoz (±5%), cserelehetőséggel ételenként.
* Bevásárlólista a heti tervből.

Performance Coach
A Racecraft elemzőjéhez hasonlóan: adatokból összegzés és konkrét, számokkal alátámasztott tanácsok.
Működés:

* Szabályalapú elemzőmotor (determinisztikus, tesztelhető, offline is működik). Minden tanácsnál látszik a „miért”: melyik adat, melyik küszöb, összehasonlítva mivel (pl. az előző 5 hasonló futás átlagával).
* Opcionális AI-magyarázat: a Beállításokban megadható saját API-kulcs (pl. Claude API). Ilyenkor a coach a már kiszámolt mutatókból folyó szöveges összegzést és kérdezz-felelek lehetőséget ad. Kulcs nélkül is teljes értékű marad. Az AI soha nem kap nyers GPS-útvonalat, csak összesített mutatókat.

Futás utáni összegzés („Coach-jelentés”):

* Mi ment jól és mi nem, 3–5 pontban, a futás típusához (könnyű/tempó/intervall/hosszú) mérve.
* Tempóbeosztás: pozitív/negatív split, túl gyors kezdés felismerése (pl. „Az első 2 km 25 mp/km-rel gyorsabb volt a végénél, közben a pulzus 152-ről 168-ra nőtt. Kezdj 6:45-tel, és így végig bírod a 6:30-at.”).
* Zónafegyelem: mennyi idő ment a célzónában. Ha a könnyű futás nagyrészt Z3+ volt: „Vegyél vissza egy zónát: ehhez a pulzushoz nálad ~6:50/km tempó tartozik.”
* Pulzusdrift és fáradás: ha a drift >5%: kevés alapállóképesség, meleg vagy fáradtság a jele, javaslat hozzá.
* Kadencia és lépéshossz a korábbiakhoz képest.
* Fejlődés: aerob hatékonyság (tempó azonos pulzuson), becsült 5 km/10 km idő változása.
* Következő futás javaslata: típus, táv, tempó- és pulzustartomány.

Edzés utáni összegzés:

* Volumen izomcsoportonként, rekordok, a múltkorihoz képest jobb/rosszabb gyakorlatok.
* Progressziós javaslat a következő alkalomra (kettős progresszió, RIR alapján).
* Ha egy gyakorlat 3 alkalom óta nem fejlődik: variáció vagy deload javaslata.
* Egyensúly-figyelés: pl. túl kevés húzás a nyomáshoz képest, vagy elhanyagolt combhajlító.

Heti és havi jelentés:

* Edzésterhelés: futás-km, idő zónánként, edzésvolumen, terhelési arány (akut 7 nap / krónikus 28 nap; 0,8–1,3 között biztonságos, fölötte figyelmeztetés).
* Regeneráció: nyugalmi pulzus trendje (ha a Health Connectben van), alvás, közérzet/puffadás pontszám.
* Testsúly és étrend: heti átlagsúly, kalória- és fehérjeátlag, ezek viszonya a célhoz.
* 2–3 kiemelt teendő a következő hétre.

Biztonsági szabályok: ha szokatlanul magas pulzus, hirtelen romló teljesítmény vagy a felhasználó által jelzett fájdalom/betegség jelenik meg, a coach nem erőltet edzést, hanem pihenést javasol, és tartós tünetnél orvosi ellenőrzést. Az app egyszer, az első indításkor jelzi, hogy a tanácsok nem orvosi tanácsok.
Vizuális és interaktív elemek
Edzés:

* Gyakorlatonként kép vagy animáció a helyes kivitelezésről. Forrás: nyílt licencű gyakorlat-adatbázis képekkel (pl. a „free-exercise-db”; a licencet a beépítés előtt ellenőrizni kell), plusz a leírás és a gyakori hibák.
* Interaktív izomtérkép (elöl/hátul nézetű SVG test): megérintve az izomcsoportot, kiszűri a hozzá tartozó gyakorlatokat; heti hőtérkép-nézetben pedig színezi, melyik izmot mennyit edzetted.
* Progressziós grafikonok gyakorlatonként (ismétlés, súly, becsült 1RM, volumen), zoomolható idővonallal.
* Edzésnaptár hőtérképpel (GitHub-stílus: melyik nap mennyi terhelés volt).

Futás:

* Interaktív térkép szinkronizált grafikonokkal: a grafikon egy pontjára mutatva (vagy húzva) a térképen kiemelődik a hely, és fordítva. Csúszka a futás „visszajátszásához”.
* Útvonal színezése tempó / pulzus / kadencia / emelkedés szerint, km-jelölők, a leggyorsabb és leglassabb szakasz kiemelve.
* Részidő-oszlopdiagram, pulzuszóna-kördiagram, tempóeloszlás-hisztogram.
* Két futás egymásra vetítve (tempó- és pulzusgörbe táv szerint), és azonos útvonalon a korábbi futások összevetése.
* Összes futás hőtérképe a térképen (merre futsz a legtöbbet).
* Trendek: heti km, aerob hatékonyság, becsült versenyidők, kadencia, nyugalmi pulzus.

Étrend: makró-kördiagram, napi kalória a célhoz képest (oszlop), súlytrend mozgóátlaggal, és súly kontra kalóriaátlag egy grafikonon.
Dizájn
Android: Material 3 (Material You), dinamikus színek a háttérkép alapján, sötét és világos mód, lekerekített kártyák, finom animációk (Compose animációk, átmenetek a képernyők között), nagy, edzés közben is könnyen megnyomható gombok. A futásrögzítő képernyő kontrasztos, napfényben is olvasható.
Windows-alkalmazás (Windows 11 / Fluent Design):

* Natív asztali app: PySide6 + PySide6-Fluent-Widgets (QFluentWidgets) – Windows 11 stílusú vezérlők, Mica/akril (üveges, áttetsző) háttér, Segoe UI Variable betűtípus, lekerekített sarkok, bal oldali navigációs sáv, csempés (kártyás) kezdőképernyő, sötét/világos mód a rendszerbeállítást követve. (A QFluentWidgets licencét ellenőrizni kell; saját, nem kereskedelmi használatra megfelelő.)
* A térképek és az interaktív grafikonok `QWebEngineView`-ban futnak (Leaflet + Apache ECharts vagy Chart.js), a Fluent témához igazított színekkel.
* A Flask szerver az asztali app része: az app indításával elindul, és a tálcán (system tray) fut tovább, így a telefon akkor is tud szinkronizálni, ha az ablak be van zárva. Opció: indítás a Windows-zal együtt.
* Csomagolás: egyetlen telepíthető `.exe` (PyInstaller + Inno Setup), szintén GitHub Actionsből buildelve.

4. Napi adatok és összkép

* Reggeli súly (7 napos mozgóátlaggal), lépésszám (Health Connectből), alvás (Health Connectből, ha van), puffadás/közérzet (1–5), megjegyzés.
* Kezdőképernyő („Ma”): a mai edzés vagy futás, a mai étkezések állása, a legutóbbi futás rövid elemzése, és a napi tanács(ok).
* Heti összegzés: edzések, km, átlag kcal/fehérje, súlyváltozás.

Android app – technológia
Kotlin, Jetpack Compose (Material 3, dinamikus színek, sötét mód), Room, WorkManager (szinkronizálás), Ktor vagy Retrofit, Health Connect (`androidx.health.connect:connect-client`), MapLibre Android vagy osmdroid (OSM), ML Kit Barcode Scanning, Vico vagy MPAndroidChart (grafikonok), Fused Location Provider (GPS). minSdk 28, targetSdk a legfrissebb stabil. A felület nyelve magyar.
Navigáció (alsó sáv): Ma · Edzés · Futás · Coach · Étrend. A „Ma” képernyő jobb felső sarkából érhető el a Profil, a célok, a napi adatok és a Beállítások. A Coach fülön belül a célonkénti nézetek (állóképesség, gyorsaság, erő, fogyás) lapozhatók.
Windows-alkalmazás és szerver (`/desktop`)
Python 3.12, PySide6 + QFluentWidgets (Windows 11 kinézet, lásd Dizájn), beépített Flask szerver (szinkronizálási API) külön szálon, SQLite (SQLAlchemy), QWebEngineView-ban Leaflet + ECharts. Ugyanazokat a nézeteket mutatja nagy képernyőn: kezdő csempék, futástérkép és -elemzés, futások összehasonlítása, Coach-jelentések, trendek, edzés- és étrendszerkesztő, program-generátor, profil és célok. Az elemző és coach logika Pythonban is meglegyen, a Kotlin-változattal azonos eredménnyel; ezt közös teszt-adatkészlet (`/shared/testdata`: minta futások és edzések elvárt kimenetekkel) biztosítja mindkét oldalon.
Adatmodell (azonos séma a telefonon és a PC-n)
Minden szinkronizált táblában van: `id` (UUID szöveg), `updated_at` (ISO, UTC), `deleted` (0/1). A telefonon plusz egy helyi `dirty` jelző.

* equipment: name, owned (0/1), note
* exercises: name, name_en, primary_muscles, secondary_muscles, equipment, pattern, difficulty, measure_type, unilateral, instructions, common_mistakes, is_custom
* workout_templates: name, note
* template_items: template_id, exercise_id, order, sets, rep_min, rep_max, rir, rest_s, superset_group, note
* plan_days: date, type (WORKOUT / RUN / REST), template_id, run_plan (JSON: táv, zóna, típus)
* workout_sessions: date, template_id, start_time, end_time, note
* workout_sets: session_id, exercise_id, set_no, reps, weight_kg, duration_s, distance_m, rir
* runs: start_time, end_time, distance_m, duration_s, moving_time_s, avg_hr, max_hr, avg_cadence, elevation_gain_m, kcal, run_type (EASY / TEMPO / INTERVAL / LONG / RACE), source (APP_GPS / HEALTH_CONNECT / GPX / MANUAL), source_id, hr_matched (0/1), note
* run_points: run_id, t, lat, lon, alt, hr, cadence, speed (nagy tábla; szinkronizáláskor tömörítve, pl. futásonként egy gzip-elt JSON blob)
* run_splits: run_id, km, duration_s, avg_hr, avg_cadence
* foods: name, category, kcal_100g, protein_100g, carbs_100g, fat_100g, fiber_100g, salt_100g, barcode, source (SEED / OFF / CUSTOM), default_portion_g
* recipes / recipe_items: recipe_id, food_id, grams, servings
* meal_templates / meal_template_items: pl. R1, E1 és a hozzájuk tartozó ételek grammal
* food_logs: date, slot, food_id vagy recipe_id, grams
* daily: date (egyedi), weight_kg, steps, sleep_min, bloat_1_5, note
* profile: sex, birth_year, height_cm, sport_history (szöveg), years_training, weekly_sessions, resting_hr, max_hr, max_hr_measured (0/1), injuries (JSON), available_days (JSON), minutes_per_day
* goals: valid_from, mode (RUN / STRENGTH / BOTH), primary_goal, secondary_goals (JSON), target_event (táv, dátum, célidő), kcal_train, kcal_rest, protein_g, carbs_g, fat_g, hr_zones (JSON), pace_zones (JSON)
* generated_plans: week_start, goal_snapshot (JSON), days (JSON), version
* coach_reports: date, scope (RUN / WORKOUT / WEEK / MONTH), ref_id, metrics (JSON), findings (JSON: szabály-azonosító, szöveg, súlyosság, alátámasztó számok), ai_text (opcionális)
* advice_log: date, rule_id, text, related_id (hogy ugyanaz a tanács ne ismétlődjön naponta)

Szinkronizálás

* Végpont: `POST /api/sync`, `Authorization: Bearer <token>` fejléccel (a token a szerver `config.json`-jában van).
* Kérés: `{ "since": "<utolsó szerveridő>", "changes": { "<tábla>": [sorok...] } }`. A telefon a `dirty=1` sorokat küldi, lapozva (max. 500 sor/kérés).
* A szerver soronként dönt: ha nincs ilyen `id`, beszúrja; ha van, a nagyobb `updated_at` nyer.
* Válasz: `{ "server_time": "...", "changes": {...} }`. A telefon beírja, `dirty=0`-t állít, és elmenti a `server_time`-ot.
* A seed adatok (gyakorlatok, ételek) nem szinkronizálódnak, mert mindkét oldal ugyanabból a `/shared/seed` JSON-ból tölti őket. Csak a saját és módosított sorok mennek át.
* Mikor fut: app indításakor, „Szinkronizálás most” gombra, és WorkManagerrel 30 percenként, ha van hálózat. Ha a PC nem elérhető, csendben kihagyja.
* `GET /api/health`: „él a szerver” ellenőrzés.

Hálózat

* A két eszköz Tailscale-en látja egymást (otthonról és házon kívülről is).
* Sima HTTP a Tailscale-en belül. Androidon `network_security_config` engedje a cleartext forgalmat a beállított szervercímre. Opcionálisan `tailscale serve` HTTPS.
* A Flask `0.0.0.0:5000`-en figyeljen, és token nélkül minden `/api` hívást utasítson el.

Kezdő személyes adatok (seed / első beállítás)

* Férfi, 22 év, 183 cm, 90 kg. Cél: fogyás izommegtartással. 2100–2300 kcal, 175 g fehérje. Becsült maxpulzus 198, Z2 = 125–145.
* Eszközök: 12 kg kézisúlyzó, húzódzkodó, tolódzkodó, sárga gumiszalag, saját testsúly.
* Kész sablonok a jelenlegi tervből:
   * A edzés: goblet guggolás 3×15–20; húzódzkodás 3× max−2; fekvőtámasz 3× max−2; egykezes evezés 2×12–15/kar; egylábas román felhúzás 2×10/láb; egykezes vállból nyomás 2×10–12/kar; gumiszalagos széthúzás 2×15–20; plank 2×40–60 mp.
   * B edzés: bolgár guggolás 3×10–12/láb; tolódzkodás 3× max−2; fordított fogású húzódzkodás 3× max−2; egylábas csípőemelés 3×12/láb; csúsztatott combhajlítás 2×8–10; egykezes oldalemelés 2×10–12/kar; face pull gumiszalaggal 2×15–20; függő térdemelés 2×10–15.
* Étkezés-sablonok: R1 (3 tojás, 2 pirítós, zöldség), R2 (2 tojásos rántotta tortillában + 150 g görög joghurt), T (250 g Skyr + banán), E1 (200 g csirkemell, 80 g rizs, zöldség, 1 ek. olaj), E2 (200 g csirkemell, 350 g burgonya, zöldség, 1 ek. olaj), U (tonhalas tortilla zöldséggel), V1 (150 g csirkemell, 300 g burgonya, saláta), V2 (250 g zsírszegény túró, banán, 1 pirítós), V3 (tonhal, 70 g rizs, zöldség, 1 tk. olaj).

GitHub Actions (`.github/workflows/android.yml`)

* Minden `main` push-ra: Gradle build, unit tesztek, a debug APK feltöltése artifactként.
* Külön workflow (`desktop.yml`): Windows runneren PyInstaller + Inno Setup, a telepítő `.exe` artifactként, `v*` tag esetén a Release-hez csatolva.
* `v*` tag esetén: aláírt release APK GitHub Release-hez csatolva. Keystore a repo Secrets-ben (`KEYSTORE_BASE64`, `KEYSTORE_PASSWORD`, `KEY_ALIAS`, `KEY_PASSWORD`). A README írja le a beállítást.

Mérföldkövek (ebben a sorrendben, mindegyik után működő, buildelhető állapot)

1. Repo-váz, `/shared/seed` (gyakorlatok és ételek JSON), szinkronszerver (Flask + SQLite) a `/desktop` alatt, `/api/health` és `/api/sync`, pytest.
2. Android: dizájnrendszer (Material 3 téma, alap komponensek), első indítási varázsló (profil, mód, célok), Room. GitHub Actions APK-build.
3. Gyakorlatkönyvtár képekkel és interaktív izomtérképpel, edzéssablon-szerkesztő, edzés naplózása pihenőidő-számlálóval.
4. Szinkronizálás (WorkManager + Beállítások).
5. Futásrögzítés a telefon GPS-ével (foreground service, élő térkép, km-bemondás, automatikus szünet), futáslista, futás részletei interaktív térképpel és szinkronizált grafikonokkal.
6. Pulzus- és kadenciapárosítás a Health Connectből, Health Connect-import, GPX-import és -export.
7. Performance Coach: futás- és edzésjelentések, szabályalapú tanácsok, összehasonlítás a korábbiakkal, rekordok, közös tesztadatkészlet.
8. Program-generátor és célonkénti fülek (állóképesség, gyorsaság, erő, fogyás), heti alkalmazkodás, mód-váltás.
9. Étrend: ételadatbázis, napló, receptek, étkezés-sablonok, célok; vonalkód + Open Food Facts, étrendgenerátor, bevásárlólista.
10. Windows-app: Fluent/Mica felület, tálcán futó szerver, csempés kezdőképernyő, térképek és összehasonlítások, Coach-jelentések, szerkesztők; `.exe` build GitHub Actionsből.
11. Heti/havi Coach-jelentés, terhelési arány, opcionális AI-magyarázat saját API-kulccsal, „Ma” kezdőképernyő véglegesítése.

Minden mérföldkő után frissüljön a README, és legyenek egységtesztek az elemző logikára (hatékonyság, drift, rekordok, kalória- és makrószámítás).
