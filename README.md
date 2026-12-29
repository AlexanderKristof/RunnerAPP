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
| Alvás: szakaszok, minőség, kéthetes áttekintés | ✓ | ✓ |
| Étrendnapló, ételek, receptek, menü, bevásárlólista | ✓ | ✓ |
| Vonalkód-olvasás | ✓ | kézzel beírva |
| Kezdőlap heti / 30 napos összegzéssel, rekordokkal, cipőkkel | ✓ | ✓ |
| „Ma futsz?”: időjárás és öltözési tanács, felolvasva | ✓ | ✓ |
| Szünetek, ünnepek, tervkérdések | ✓ | ✓ |
| Értesítések (napi kérdés, terv, vasárnapi összegzés) | ✓ | |
| Ételötletek kockával | ✓ | ✓ |
| Kész edzés- és étrendterv beolvasása Excelből | ✓ | ✓ |
| Választható színvilág, sötét és világos mód | ✓ | ✓ |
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
4. Az alvás az **Alvás** oldalon látszik (telefonon a **Ma** képernyőről nyílik, PC-n a bal oldali menüben van): lefekvés, ébredés, ébren töltött, REM, könnyű és mély szakaszok, és egy 100-as pontszám a hosszból, a nyugalomból és a mély szakaszokból. Ez a program saját pontja, nem a Samsung Healthé. Ha hiányzik egy éjszaka, az oldal alján látod, hol akadt el.

### 3. Windows-app

1. A GitHubon a **[Releases](https://github.com/AlexanderKristof/RunnerAPP/releases/latest)** alól töltsd le és futtasd a `RunnerAPP-Setup-….exe` fájlt. Rendszergazdai jog nem kell.
2. A telepítő nincs aláírva, ezért a SmartScreen figyelmeztethet: **További információ → Futtatás mindenképpen**.
3. Az első indításkor a Windows tűzfal rákérdez a hálózati hozzáférésre. Engedélyezd, különben a telefon nem éri el a gépet.
4. Az ablak bezárása után a program a tálcán fut tovább, hogy a telefon szinkronizálni tudjon. Kilépni a tálcaikon jobb gombos menüjéből lehet. A **Beállításokban** bekapcsolható, hogy a Windows-zal együtt induljon.

### 4. Tailscale, hogy útközben is menjen a szinkron

1. Telepítsd a [Tailscale-t](https://tailscale.com/download) a PC-re és a telefonra is, és lépj be mindkettőn ugyanazzal a fiókkal.
2. A PC-n a RunnerAPP **Beállítások** oldala kiírja a gép címeit. A 100-zal kezdődő a Tailscale-cím.
3. A PC-n a **Beállításokban** nyisd meg a **QR-kódot**, a telefonon pedig a **Beállítások → Szinkronizálás a PC-vel → QR-kód beolvasása** gombot. A cím és a token magától kitöltődik, és indul a szinkron. Kézzel is beírható (pl. `http://100.101.102.103:5000`; a PC-n: **Token másolása**).

A QR-kód a tokent is tartalmazza, ezért jelszóként kezeld: ne küldd el, és ne tedd ki sehova.

Párosítani elég egyszer: a telefon a PC összes címét megjegyzi (otthoni és Tailscale), és mindig azt használja, amelyik él. A **Ma** oldal tetején a **PC szinkron** jelzés zöld pipája mutatja, hogy minden rendben; megérintve azonnal szinkronizál.

### Kapcsolat AI-asszisztenssel (pl. Muse)

A PC-s program egy külön, **csak olvasható** kaput tud nyitni, amelyen át egy AI-asszisztens lekérheti az adataidat. Alapból ki van kapcsolva.

1. A PC-n: **Beállítások → Kapcsolat AI-asszisztenssel**. Kapcsold be a kaput, és pipáld be, mit olvashat (futások, edzések, alvás, testsúly, étrend).
2. Nyomd meg a **Funnel bekapcsolása** gombot. Ez a Tailscale-t futtatja rendszergazdaként (`tailscale funnel --bg 5001`). Elsőre egy linket ír ki, azon hagyd jóvá, aztán **Állapot frissítése**.
3. A **Leírás másolása** szövegét illeszd be az asszisztens csevegésébe. A **Kulcs másolása** tartalmát csak a biztonságos kulcsmezőjébe írd be, a csevegésbe soha.

Amit az asszisztens lekér, az a szolgáltatójához kerül. Útvonalat, megjegyzést, sérülést és személyes adatot a kapu nem ad ki, és írni nem lehet rajta. A PC-nek és a programnak futnia kell. Az **Új kulcs** azonnal érvényteleníti a régit; a kapu kikapcsolása minden kérést elutasít. Az internetes megosztást végleg a `tailscale funnel reset` zárja le. **A Funnelt soha ne az 5000-es portra állítsd**: az az írható szinkron.

Az MCP-szerver címe `https://<gép>.ts.net/mcp` (Streamable HTTP), sima JSON-ként pedig `/api` és `/api/<rész>?days=30`, mindkettő `Authorization: Bearer <kulcs>` fejléccel.

### Értesítések és emlékeztetők

A telefonon a **Beállítások → Értesítések** alatt állíthatsz be emlékeztetőket: mai edzés, étkezések naplózása, reggeli súly vagy bármilyen saját szöveg, időponttal és napokkal. Alapból **csak az óra rezeg**: a telefon nem szól és nem rezeg. Kérheted, hogy a telefon is rezegjen, vagy hangot is adjon. A **Próba** gomb 10 másodperc múlva küld egyet; közben zárd le a telefont. Ha az óra nem jelez, a Galaxy Wearable appban engedélyezd a RunnerAPP értesítéseit.

A szinkron ezután magától fut. Ha a PC ki van kapcsolva, a telefon összegyűjti a változásokat, és később küldi el. Ha ugyanazt mindkét helyen módosítottad, a későbbi módosítás marad meg.

A szerver a gép összes hálózatán figyel az 5000-es porton, de token nélkül minden `/api` hívást elutasít. A kapcsolat sima HTTP, a titkosítást a Tailscale adja: **a portot ne nyisd ki az internet felé a routeren**, és idegen Wi-Fin csak a Tailscale-címet használd.

### Asszisztens a telefonon

A **Ma** oldal mikrofonjával (vagy az app megnyitása nélkül, lásd lentebb) mondd vagy írd be, mit szeretnél, például: „Holnap délután ötkor emlékeztess, hogy vigyem el az autót”, „Hétköznap ébressz fél hétkor”, „Pénteken nem fogok edzeni”, „Mi a mai edzés?”, „Mutasd a legutóbbi futásomat”.

- Visszamondja, amit értett. Szóban vagy kézzel javíthatod („legyen csengős”, „inkább hatkor”), és csak **kétszeri jóváhagyás** után menti el.
- Lehet **értesítés** vagy **csengő ébresztő** (az ébresztő hangerejével, némított telefonon is), és kérésre a **Google Naptárba** is bekerül. Az egyszeri emlékeztetőt ki lehet pipálni vagy 10 perccel elhalasztani.
- Fülhallgatón beszél, saját hangerővel és tempóval. Hangszórón csak akkor, ha megengedted; a szöveg mindig látszik.
- **Imre hangján** beszél, ahogy a futás közbeni bemondások és az öltözési tanács is. A hang Wi-Fin magától letöltődik (67 MB, egyszer), utána internet nélkül is szól; addig a telefon saját hangja beszél. A PC-n az első felolvasáskor töltődik le.
- **Reggeli köszöntés:** ébredés után, az app megnyitása nélkül jó reggelt kíván, és elmondja a napot: mennyit aludtál, milyen idő lesz, mi a mai edzés, milyen emlékeztetők és (ha a naptárat már engedélyezted) naptárbejegyzések várnak. Az ébredést az óra alvásadatából, a leállított ébresztőből vagy a telefon használatából tudja, 6 és 11 óra között, naponta egyszer. Az ébresztő hangerején, némított telefonon is szól; Ne zavarjanak módban és hívás közben megvárja a végét. **Beállítások → Asszisztens** alatt átállítható, kikapcsolható és kipróbálható. A **Csak otthon szólaljon meg** kapcsolót otthon kapcsold be: megjegyzi a helyet, és máshol csak értesítést küld. Ehhez a helynél a „Mindig engedélyezem” kell. Az otthonod helye csak a telefonon van meg.
- **Indítás megnyitás nélkül:** Beállítások → Asszisztens: gomb a gyorsbeállítások közé, vagy a RunnerAPP kiválasztása digitális asszisztensnek. A telefont előbb fel kell oldani.
- **Edzés és étkezés hanggal:** „Megvolt az edzés”, „fekvőtámasz háromszor tizenkettő”, „két tojást ettem reggelire”. Visszamondja, amit értett, és egy „igen” után beírja. A csend nem számít igennek. Edzést a PC-n is be tudsz mondani, étkezést egyelőre csak a telefonon.
- **Futás közben:** rögzítés alatt zárolt telefonon is hallja a „figyelsz” szót, és hangosan felel: „hol tartok?”, „állj”, „folytatom”. A futás képernyőjén látszik, hogy hall-e.
- **Időigény:** a mai edzés mellett ott van, mennyi időt vesz el öltözéssel együtt. A készülődés és az átöltözés perceit a Testreszabásban állíthatod. Két saját, mért edzés után már a te időddel számol.
- **„Figyelsz” a PC-n:** a menü alján kapcsolod be, és ott látszik, hogy figyel-e. Hangtól a képernyő sarkában kis ablak nyílik. A hang nem hagyja el a gépet.
- **Indítás szóval:** ha bekapcsolod (Beállítások → Asszisztens → *Mondd, hogy „figyelsz”*; egyszeri 33 MB letöltés), bezárt appnál is meghallja a „figyelsz” szót. Alapból ki van kapcsolva. Amíg figyel, állandó értesítés és a telefon zöld mikrofonjele látszik, és gyorsabban merül az akku. A szót a telefon maga ismeri fel: a hang nem megy ki az internetre, és nem kerül mentésre. Az utána mondott mondatot már a telefon beszédfelismerője írja le. A telefon újraindítása vagy az app frissítése után egyszer meg kell nyitni az appot. Ha nem hallja meg elég jól, a *Megtanítom a hangomra* gombbal tanítható.
- **Kérdések a Coachhoz:** „Mit javasolsz?”, „Mennyi fehérje van hátra?”, „Milyen idő lesz?”, „Mennyit aludtam?”, „Hogy sikerült a futásom?”, „Mennyit futottam a héten?”, „Mi a mai programom?”. Mindig a saját adataidból válaszol. A mikrofon a Coach oldalon is ott van.

### Futópad, kerékpár, úszás és a legnagyobb sebesség

- **Legnagyobb sebesség:** minden GPS-szel rögzített mozgásnál látszik. A Futás és a Trendek oldalon típusonként (könnyű, tempó, hosszú, séta, kerékpár…) külön grafikonja van, alatta a mindenkori csúcsokkal. Csak a legalább 5 másodpercig tartott sebesség számít, az indulás vagy szünet utáni első 15 másodperc nem, mert ott a GPS még pontatlan.
- **Hihetetlenül gyors mérés:** ha futásként indítottad, de biciklin vagy kocsiban ültél, a mérés nem kerül a rekordok és az átlagok közé. Egy gombbal átírhatod kerékpárra. A határok a Testreszabásban állíthatók.
- **Futópad:** Futás → *Mozgás indítása* → **Futópad**. Megkérdezi, mekkora km/órára állítod, és az időből kiszámolja a távot; menet közben átállíthatod vagy szüneteltetheted. Utólag is felvihető, telefonon és PC-n is. Beltérben nincs GPS, ezért legnagyobb sebességet itt nem mér.
- **Igazolt futás:** pipát kap a futás, ha az útvonal és a lépések végig összeillenek, és a pulzus (ha van) sem mond ellent. A lépéseket a telefon maga is számolja, ehhez indításkor egyszer engedélyt kér. Futópadon a lépések és a pulzus alapján legfeljebb „Valószínű futás” lehet. Kézzel felvitt és GPX-ből betöltött futás nem kap jelzést. Ha valami hiányzik, a futás oldala megmondja, mi. A jelzés nem hamisíthatatlan bizonyíték: az adatok összhangját nézi.
- **Emelkedés:** ha a telefonban van légnyomásmérő, a rögzítés azzal méri a szintkülönbséget. Ha nincs, a GPS magasságát használja, és ha az túl sokat ugrál, inkább nem mutat emelkedőt.
- **Kerékpár:** GPS-szel rögzíthető, tempó helyett km/h-t mutat. **Úszás:** az óráról jön át, vagy kézzel viheted fel.
- A kerékpár és az úszás beszámít a terhelésbe és a heti összesítőbe, de a futásaid átlagait, rekordjait és tervét nem módosítja.

### Étkezés bemondása

**Étrend → Elmondom, mit ettem.** Mondd egyben, akár több étellel: „Reggelire két tojást és két szelet kenyeret ettem, meg egy kávét tejjel.” Működik a „20 deka túró”, a „két és fél deci tej”, a „tegnap vacsorára…” és „a szokásos reggelim” is.

- Az app soronként megmutatja az ételeket, a mennyiséget és a tápértékeket. Minden sor átírható, cserélhető és törölhető, a leirat is javítható. **Csak a Mentés gombra kerül a naplóba.**
- Amit csak közelít (szokásos adag, hasonló vagy ismeretlen étel), az *Becslés* jelzést kap. Amit nem ért, azt külön kiemeli.
- Ha kicserélsz egy ételt, legközelebb arra a névre már azt adja. Új ételt a tápértékeivel együtt elmenthetsz a sajátjaid közé.
- Ha a telefon beszédfelismerője internet nélkül nem megy, letölthető egy a telefonon futó felismerő (466 MB, kb. 1,3 GB szabad hely kell hozzá). Magyarul többet téveszt.
- A beszédet a telefon beszédfelismerője írja le (ez a Google szolgáltatása is lehet), a mondat értelmezése a telefonon, szabályok alapján történik. Az emlékeztetők ezen a telefonon maradnak, a PC-re nem szinkronizálódnak.

### Helyi modell és tanítás

Szabad kérdésre („miért fontos a könnyű futás?”, „fáradt vagyok, menjek ma edzeni?”) egy nyelvi modell válaszol, ami **a saját PC-den fut**.

1. PC: Beállítások → Az asszisztens helyi modellje → kapcsold be, majd **Letöltés**. A program megnézi a videokártyát és a memóriát, és ajánl egy modellt (5,2 vagy 7 GB).
2. Telefonon vagy PC-n: Coach → **Tanítás**. Nyomd meg a mikrofont, mondj egy kérdést (vagy írd be), és visszakérdez: „Jól értettem?” Ha nem, kijavítod. Utána megmutatja a válaszát, te pedig értékeled: **Hasznos**, **Hasznos, de több kellene** vagy **Nem hasznos**.

- **Mikrofon a PC-n:** az első „Beszélek” gombnál egyszer letölti a felismerőt (487 MB). Ezen a gépen fut, a hangot nem menti és nem küldi sehová. A Windows alapértelmezett mikrofonját használja; ha a sáv nem mozog beszéd közben, nézd meg a Gépház → Rendszer → Hang → Bemenet részt. Emlékeztetőt felvenni továbbra is csak a telefonon lehet.
- **Mit tanul?** A pontosan ugyanúgy félreértett mondatot legközelebb magától javítja. A modell minden kérdésnél megkapja a hasonló értékelt válaszaidat mintának. Maga a modell nem változik, ezért a tanítás bármikor törölhető, és modellcsere után is megmarad.
- **Mit lát?** Összesített adatokat: edzésterv, futások távja, ideje és pulzusa, erősítő edzések, alvás, étrend, testsúly, a Coach tanácsai. GPS-útvonalat, megjegyzést, sérülést, nevet, e-mail-címet és szinkronkulcsot nem kap.
- **Mit nem tehet?** Nem ment, nem töröl és nem állít be semmit, csak szöveget ad. Az emlékeztetők továbbra is a kétlépéses megerősítéssel készülnek.
- **Tévedhet.** Ha olyan szám van a válaszban, ami nincs az adataidban, a program újrakérdezi; ha akkor is marad, kiírja, hogy ellenőrizd.
- **Mikor működik?** Ha a PC be van kapcsolva, fut rajta a RunnerAPP, és a telefon eléri (otthon vagy Tailscale-en). Enélkül a beépített válaszok és az emlékeztetők ugyanúgy mennek. Az első válasz lassabb, amíg a modell betöltődik; 10 perc tétlenség után elengedi a memóriát, így játék közben nem foglalja a videokártyát.

### 5. Frissítés

1. Először a PC-t frissítsd: **Beállítások → Verzió és frissítés**. A program naponta kétszer magától is megnézi a GitHubon, van-e új kiadás (kikapcsolható), és gombnyomásra letölti, ellenőrzi és telepíti a mostani mappájába. A régi PC-program nem ismeri a testreszabás adatait, azzal az új telefonos app szinkronja hibát ad.
2. A telefonos app is magától frissül: Wi-Fin letölti az új kiadást, és akkor telepíti, amikor nem használod (futás és edzés közben soha; kézzel egy nyitva maradt edzés mellett is indítható). Az első alkalommal az Android engedélyt kér rá. Kézzel: **Beállítások → Verzió és frissítés**.
3. Az **Actions** alól letöltött próba-APK más aláírású és nem frissül magától. Ha ilyenről váltasz a kiadott appra, előbb szinkronizálj a PC-vel, és csak utána távolítsd el; az első képernyőn a **Már használtam: visszaállítás a PC-ről** mindent visszatölt.

A régi futásjelentések az első indításkor újraszámolódnak.

## Hétköznapi segítségek

- **Ma futsz?** Igen válaszra az app lekéri a mai időjárást, és megmondja, hány réteg kell, meddig melegszik az idő, délelőtt, délután és este várható-e eső, és mikor érdemes még szárazon futni. Futás után a „Melegem volt / Jó volt / Fáztam” válaszból tanulja meg, mi való neked. Internet nélkül kimarad. Az időjárás-szolgáltatás csak egy kb. 10 km-re kerekített helyet kap.
- **Szünetek és ünnepek.** Megadhatsz időszakot pihenővel, könnyebb vagy több edzéssel; a magyar ünnepeket magától ismeri, és előttük rákérdez.
- **Kérdések.** Havonta (vagy hetente) megkérdezi, marad-e a terv. Kimaradt edzésnél és hosszabb kihagyás után is csak kérdez, magától nem rendez át semmit.
- **Kocka.** Egész napra vagy egy étkezéshez dob ötletet a kalóriacélodhoz igazítva. Csak akkor kerül a naplóba, ha te naplózod.
- **Cipők és rekordok.** Statisztika és mérföldkövek, figyelmeztetés nélkül.

### Terv Excelből

A **Heti terv** naptárában csak a lényeg látszik, a mai nap mindig ki van jelölve. Egy napra kattintva jönnek a részletek, a **Módosítás** gombbal pedig a táv, a tempó, a pulzus, a megjegyzés és a futás melletti edzés is átírható. A sablonok közül elöl vannak azok, amelyek a heti tervedben szerepelnek.

A **Heti terv** oldalon (PC-n az **Excel-terv** gomb, telefonon a feltöltés ikon) `.xlsx` fájl olvasható be. Mentés előtt látod, mit talált. Felismeri a napokra bontott futásokat és edzéseket, az edzések gyakorlatait, a kódolt étkezéseket kalóriával és fehérjével, valamint a napi lépést, súlyt és megjegyzést. A már elvégzett napokat és a rögzített adataidat nem írja felül. Az elmúlt, késznek nem jelölt napokat kihagyja. Ha egy napon futás és edzés is van (például „Futás 4 km … Otthoni edzés: A, 2 sorozat”), mindkettő bekerül. Ahol nincs megadva tempó, ott a terv többi hasonló futásáé érvényes. A beolvasott napok később is átírhatók.

## Performance Coach

Minden jelentés ugyanúgy épül fel: **Számok · Ami jól ment · Amin javíts · Hatás a hétre · Evés · Következő futás**. A legfontosabb 3–6 megállapítás látszik, a többi a **Több megállapítás** gombbal nyílik. A **Miért?** megmutatja, miből következik, a **Mutasd** kijelöli a szakaszt a térképen és a grafikonokon. Ha a heti terven is változtatni érdemes, egy gomb átírja.

A Coach a saját zónáidhoz, tervedhez és az utóbbi 8 heted átlagához mér. Ha valamilyen adat hiányzik, a többiből akkor is készül jelentés, és kiírja, mi hiányzott.

A **Testreszabás** oldalon (telefonon a Beállításokból, PC-n a bal oldali menüből) minden határérték és lista átírható, és szinkronizálódik.

## Adatok és mentés

- PC: `%APPDATA%\RunnerAPP` (`runnerapp.db` az adatbázis, `config.json` a token és a beállítások). A **Beállításokban** választható egy mappa (akár a Google Drive mappája), ahova naponta mentést készít; ugyanott vissza is állítható.
- Telefon: az app saját tárhelyén. Eltávolításkor törlődik, ezért előtte szinkronizálj.
- **Részletes adatok törlése:** az útvonal és a másodperces adat alapból 30 nap után törlődik, a telefonon és a PC-n külön állítható (soha, 90, 60, 30, 15 vagy 7 nap). A távok, idők, részidők, rekordok és elemzések mindig megmaradnak. Ha van PC, a telefon csak a már feltöltött adatot törli.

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
- Hang: [Piper](https://github.com/OHF-Voice/piper1-gpl) „imre” (magyar; a hangfelvételei CC0 licencűek). Lejátszó: [sherpa-onnx](https://github.com/k2-fsa/sherpa-onnx) (Apache-2.0). Internet nélküli beszédfelismerés: [NVIDIA Parakeet TDT 0.6B v3](https://huggingface.co/nvidia/parakeet-tdt-0.6b-v3) (CC BY 4.0). A „figyelsz” figyelése: a sherpa-onnx zh-en 3M jelszófigyelő modellje. Ezeket a telefon csak kérésre tölti le. A PC-s mikrofon ugyanezt a Parakeet felismerőt használja; a felvétel: [python-sounddevice](https://github.com/spatialaudio/python-sounddevice) és PortAudio (MIT). Tömörítés: Apache Commons Compress (Apache-2.0).
- Helyi modell: [llama.cpp](https://github.com/ggml-org/llama.cpp) (MIT) és a Google [Gemma 4 E4B](https://huggingface.co/google/gemma-4-E4B-it-qat-q4_0-gguf) vagy [12B](https://huggingface.co/google/gemma-4-12B-it-qat-q4_0-gguf) modellje (Apache-2.0). A PC csak kérésre tölti le, ellenőrző összeggel.
- Térkép: © OpenStreetMap közreműködői (ODbL). Bolti termékek: [Open Food Facts](https://world.openfoodfacts.org) (ODbL). Időjárás: [Open-Meteo](https://open-meteo.com) (CC BY 4.0).
- segno (BSD-3) a QR-kódhoz.
- A gyakorlatok leírása és animációja saját készítésű. A beépített ételek tápértékei közelítő értékek, az Ételek között átírhatók.
