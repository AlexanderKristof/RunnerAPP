# Edzés- és futóalkalmazás Performance Coach-csal – specifikáció (Claude Code-nak)
Alapelvek (az EGÉSZ alkalmazásra, minden modulra és mérföldkőre)

A rugalmasság és a reszponzivitás nem csak a Performance Coachra vonatkozik.

1. Semmi ne legyen beégetve: gyakorlatok, ételek, sablonok, célok, zónák, küszöbök, étkezési helyek, napok száma, mértékegységek – minden szerkeszthető adat vagy konfiguráció legyen, ne kód.
2. Személyre szabás mindenhol: a profil, a célok, a mód (futás / edzés / mindkettő), az eszközök és a korábbi adatok alapján igazodjon a gyakorlatválasztás, a program-generátor, az étrend és a coach is.
3. Bármilyen adatra működjön: üres, hiányos vagy szokatlan adatnál (pl. nincs pulzus, nincs súlyadat, első használat, kimaradt hét) se legyen hiba vagy üres képernyő; ilyenkor mutassa meg, mi hiányzik, és mit tud enélkül.
4. Mindenről tudjon mondani valamit: minden modul (edzés, futás, étrend, napi adatok, heti/havi összkép) kapjon összegzést és rangsorolt, „Miért?”-tel alátámasztott megállapításokat a közös, bővíthető szabályrendszerből.
5. Bővíthetőség: új gyakorlat, étel, szabály, grafikon, célnézet vagy edzéstípus hozzáadása ne igényelje a meglévő részek átírását (regiszterek, közös komponensek).
6. Reszponzív felület mindenhol: minden képernyő telefonon (álló/fekvő), tableten, összecsukhatón és tetszőleges méretű Windows-ablakban is jól használható; az elrendezés átrendeződik, a grafikonok és térképek minden méretben interaktívak.
7. Szerkeszthetőség: amit az app generál (terv, edzés, menü, tanács alapján módosított hét), azt a felhasználó mindig felülírhatja, és a rendszer ezt figyelembe veszi.

Minden mérföldkőnél ellenőrizni kell ezeket az elveket, tesztekkel is (üres/hiányos adat, különböző képernyőméretek).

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
Adatokból összegzés és konkrét, számokkal alátámasztott tanácsok. Szabályalapú, determinisztikus, offline; fizetős vagy AI-rész nincs benne. A lenti szabályok és az arany teszteset példák, nem a teljes kör.

A futáselemző 11 alapszabálya (mindegyik külön, tesztelt függvény Kotlinban és Pythonban, azonos eredménnyel):

1. Terv kontra valóság: a tervezett futástípust (pl. könnyű, 6:30–6:50/km, ≤145 bpm) összeveti a ténylegessel, és kimondja, ha más lett (pl. „Könnyűnek tervezted, de tempófutás lett.”).
2. Futástípus felismerése a zónaeloszlásból (könnyű / tempó / intervall / hosszú).
3. Zónaeloszlás: idő és % zónánként, a célzónában töltött arány.
4. Tempóbeosztás: pozitív/negatív split, leggyorsabb/leglassabb km, túl gyors kezdés (az első 2 km bármelyike >15 mp/km-rel gyorsabb az utolsónál, magas pulzussal).
5. Fáradás: km-enként tempó/pulzus arány; ha a tempó lassul, de a pulzus nem csökken → fáradás, nem kondícióhiány.
6. Összevetés az előző futásokkal: aerob hatékonyság, tempó, pulzus, kadencia változása.
7. Bemelegítő/levezető séta felismerése (a futás előtti/utáni külön séta-edzés is).
8. Megállások felismerése és kiszűrése az átlagokból (mozgási idő).
9. Hatás a heti tervre: ha keményebb lett a tervezettnél, javasolja a terv módosítását (pl. a következő kemény futás cseréje könnyűre), egy gombbal alkalmazható.
10. Étrendjavaslat az elégetett kalória alapján, a napi célhoz kötve.
11. Egy konkrét tipp a következő futásra.

A jelentés formája: rövid cím, majd pontok: Számok · Ami jól ment · Amin javíts · Hatás a hétre · Evés · Következő futás. Minden állítás mellett a számok; rákoppintva a grafikon/térkép a releváns szakaszra ugrik.

Arany teszteset: `/shared/testdata/run_2026-12-22.json`, tesztekkel mindkét nyelven.

* Előtte séta: 2,01 km, 20:33, átlagpulzus 117, kadencia 115.
* Futás: 5,07 km, 28:41, átlag 5:39/km, átlagpulzus 157, kadencia 154, 344 kcal, 4424 lépés.
* Részidők: 1. km 5:25 @140, 2. km 5:09 @165, 3. km 5:44 @160, 4. km 5:56 @158, 5. km 6:01 @164, maradék 0,07 km 0:26 @159.
* Maxpulzus 198; zónák: Z1 99–118, Z2 119–138, Z3 139–158, Z4 159–178, Z5 179–198.
* Tervezett: könnyű, 6:30–6:50/km, ≤145 bpm. Előző futás: 4,32 km, 6:28/km, 137 bpm, kadencia 146.
* Elvárt megállapítások: tempófutás lett könnyű helyett; túl gyors kezdés (2. km); pozitív split és fáradás; a kondíció jobb a vártnál (kb. 50 mp/km-rel gyorsabb, 20 bpm-mel magasabb pulzuson, 5 km-en át); kadencia 146 → 154; a séta jó bemelegítés volt; a hét kemény futásaként számít; a holnapi futás legyen laza vagy séta; kb. +450 kcal mozgás → étrendjavaslat; tipp: lassabb első 2 km.

Elemzés – rugalmasság

* Ne legyenek beégetett számok. Minden küszöb a felhasználó saját zónáiból, profiljából és korábbi adataiból számolódjon (pl. „túl gyors kezdés” = a saját átlagos beosztásához képest), és a küszöbök egy konfigurációs fájlban (JSON) legyenek, felülírhatóan.
* Személyes alapszint (baseline): minden mutatóhoz az utolsó 4–8 hét hasonló típusú futásaiból/edzéseiből számolt átlag és szórás. A coach ehhez képest mond jót vagy rosszat, nem általános normákhoz.
* Bármilyen futásra működjön: bármilyen táv és időtartam, könnyű, tempó, intervall (szakaszok automatikus felismerése), hosszú, emelkedős, futópados (GPS nélkül), séta-futás váltakozás, félbehagyott futás.
* Hiányos adat kezelése: ha nincs pulzus, GPS, kadencia vagy terv, a coach azt elemzi, ami van, és megmondja, mi hiányzik és mit tudna még mondani vele. Soha ne dobjon hibát.
* Minden elérhető adatról tudjon mondani valamit: tempó, pulzus, zónák, kadencia, lépéshossz, szintkülönbség, részidők, megállások, kalória, napszak, időjárás (ha van), előző napok terhelése, alvás és nyugalmi pulzus (ha van), testsúly, étrend, edzésvolumen, közérzet/puffadás pontszám.
* Bővíthető szabályrendszer: minden szabály egy önálló modul (azonosító, bemenő adatok, feltétel, súlyosság, szövegsablon), egy regiszterben. Új szabály hozzáadása ne igényelje a többi módosítását.
* Prioritás: a coach az összes talált megállapítást fontosság szerint rangsorolja, és alapból a 3–6 legfontosabbat mutatja („Több megállapítás” gombbal a többit is).
* Szöveg: magyar sablonok változatos megfogalmazással, hogy ne legyen mindig ugyanaz a mondat. Minden megállapításnál ott van a „Miért?” rész: mely adat, mihez viszonyítva.
* Ugyanez a rugalmasság érvényes az edzés-, étrend-, heti és havi elemzésre is.
* Tesztek: az arany teszteseten túl generált tesztkészlet (különböző típusú, hosszúságú és hiányos adatú futások és edzések), és mindegyikre ellenőrizni, hogy a coach értelmes, ellentmondásmentes jelentést ad.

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
Reszponzív felület

* Android: minden képernyő alkalmazkodjon a mérethez és az elforgatáshoz (Compose WindowSizeClass): telefon álló/fekvő, összecsukható, tablet. Nagyobb kijelzőn többoszlopos elrendezés (pl. térkép és grafikon egymás mellett).
* Windows: az ablak szabadon méretezhető; a csempék és panelek átrendeződnek (keskeny ablakban egy oszlop, szélesben több), a navigációs sáv keskeny módban összecsukódik. Nagy felbontáson és skálázáson (125–200%) is éles legyen.
* A grafikonok és térképek minden méretben interaktívak (zoom, húzás, koppintás/rámutatás).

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
11. Heti/havi Coach-jelentés, terhelési arány, „Ma” kezdőképernyő véglegesítése.

Minden mérföldkő után frissüljön a README, és legyenek egységtesztek az elemző logikára (hatékonyság, drift, rekordok, kalória- és makrószámítás).

---

# 1.1.0 – elfogadott lista (a felhasználó jóváhagyta)

Mindegyik pont telefonon és PC-n is érvényes, ahol értelmes.

1. **Havi (vagy heti) tervkérdés** értesítéssel: „marad az előző terv, vagy változtatsz?” Változtatásnál végigvezet az újratervezésen.
2. **Szabadság, ünnep**: tól–ig időszak lazább / sűrűbb / szünet módban; a magyar munkaszüneti napokat magától ismeri.
3. **Napi kérdés: „Ma futsz?”** Igen → felugró ablak és felolvasás: mai időjárás, öltözködési tanács a korábbi futások hőmérsékletéhez és a „melegem volt / jó volt / fáztam” válaszokhoz képest („tegnap 5 fok volt, ma 9: egy réteggel kevesebb”). Net nélkül kimarad.
4. **Étrend-dobókocka**: teljes nap a kalóriacélhoz igazítva, étkezésenként is; értelmes, összeállított ételek (étkezésenként kb. 10), nem véletlen alapanyagok. Csak ötlet, külön gombbal naplózható.
5. **Ma oldal**: legfelül összesítő 7 / 30 nap választóval (statisztikánál is); a PC-n adat nélkül is legyen tartalma.
6. **Kinézet**: alapból sötét, kék és lila (eltérő árnyalatok), fehér szöveg; állítható színek. Kijelölések egyértelműek. Elsődleges cél kék, másodlagos lila.
7. **Profil** összecsukható részekkel.
8. Telefonon a visszalépésnél ne zsugorodjon össze a képernyő.
9. Futásnál térkép (OpenStreetMap) és a korábban küldött Samsung Health-képeken látott adatok.
10. **QR-kódos párosítás**: a PC minden címét és a tokent tartalmazza; a telefon az elsőt használja, amelyik válaszol.
11. **Törlés**: csak a részletes adat (útvonal, másodpercenkénti minták) törlődik; az összesítések, jelentések maradnak. Soha / 90 / 60 / 30 / 15 / 7 nap, alap: 30. **Mentés**: a PC naponta biztonsági mentést tesz egy választott mappába (lehet a Google Drive mappája).
12. „Melegem volt / jó volt / fáztam” futás után.
13. Kihagyott edzésnél **rákérdez**, hogy átrendezze-e a hetet.
14. Hosszabb kihagyás után **rákérdez** (betegség vagy szünet), és hogy könnyebb legyen-e a visszatérés.
15. Vasárnapi összegzés értesítésben.
16. Egyéni rekordok; cipőkövetés **dicséretként** és statisztikaként („ebben a cipőben már 300 km”), nem figyelmeztetésként.
17. Összevetés másokkal: a felhasználó még gondolkodik rajta. Csak bátorító hangnemben, személyes adat küldése nélkül.

### 1.1.0 kiegészítés
18. A program logója is a kék–lila színvilágban, átrendezett rajzolattal.
19. Excel-terv beolvasása (PC és telefon): napi terv, edzések, étkezéskódok és a kitöltött oszlopok átvétele a naptárba, az étrendbe és a naplóba. Beolvasás előtt összegzést mutat, és csak jóváhagyásra ment.
