# Testscript Knooppunten Fietsen

Volledige handmatige test van de app, uit te voeren op elk ondersteund API-level
(minSdk 26 t/m targetSdk 37). Elke test heeft een nummer; noteer per API-level
**OK**, **FOUT** (met wat je zag) of **n.v.t.** in de resultatentabel onderaan.

De stappen zijn zo geschreven dat ze met de hand én via adb te volgen zijn.
`tools/ui.py` tikt op elementen op basis van hun tekst (zie `--help`).

---

## 0. Voorbereiding

### 0.1 Emulators

Eén AVD per API-level, x86_64, 1080×2400, 420 dpi, 2 GB RAM. Gebruik het
`google_apis`-image; API 27 heeft voor x86_64 alleen `default`.

```sh
for API in 26 28 29 30 31 32 33 34 35 36; do
  sdkmanager "system-images;android-$API;google_apis;x86_64"
done
sdkmanager "system-images;android-27;default;x86_64"   # 37: android-37.0;google_apis

echo no | avdmanager create avd -n test-$API -k "system-images;android-$API;google_apis;x86_64" -d pixel_6
emulator -avd test-$API -no-window -no-audio -no-snapshot -no-boot-anim -wipe-data -port 5560 &
export ANDROID_SERIAL=emulator-5560
adb wait-for-device; until [ "$(adb shell getprop sys.boot_completed)" = 1 ]; do sleep 2; done
for k in window_animation_scale transition_animation_scale animator_duration_scale; do
  adb shell settings put global $k 0
done
```

Schone start: verse AVD of `-wipe-data`. De emulator met de eigen testroutes
(`headless`, `emulator-5554`) niet gebruiken voor deze ronde.

Let op bij de emulator:

- **Geen `-gpu swiftshader_indirect`.** Die oude renderer (GLES 3.0) tekent in MapLibre geen
  iconen en tekst: geen positiepijl, geen plaatsnamen, oranje blokjes op de knooppunten. De
  standaard (ANGLE over SwiftShader-Vulkan, GLES 3.1) werkt goed. Controleer met
  `adb shell dumpsys SurfaceFlinger | grep ^GLES` dat er `ANGLE` staat.
- **Geheugen:** de container heeft 16 GB. Een emulator neemt 3–5 GB; meer dan twee
  tegelijk (naast Gradle) laat de OOM-killer emulators afschieten.
- **Verse emulator, eerste locatie:** de "laatst bekende locatie" is na het opstarten nog
  even de standaardplek in Californië. Tik je dan op de locatieknop, dan meldt de app "Er
  zijn geen knooppunten in de buurt van je locatie". Stuur eerst een paar `geo fix`-en en
  tik opnieuw.
- **Snelheid in `geo fix`:** het vijfde getal is de snelheid in knopen; de API 26-emulator
  leest het als m/s (60 km/u wordt 117 km/u). Alleen een emulator-effect.
- **uiautomator op API 28** kan het scherm niet lezen zolang een tekstveld focus heeft
  ("could not get idle state"); kijk die stappen na op de schermafbeelding.
- Doe geen handmatige `uiautomator dump` op een emulator waar een automatische doorloop
  draait: twee tegelijk laten uiautomator crashen.

### 0.1b Automatische doorloop

`tools/emulator_test.py` doet het grootste deel van dit script zelf (T01–T87 behalve wat
alleen met de hand kan: draaien met twee vingers, spraak beluisteren, back-up). Per test
OK/FOUT/NVT in `build/emulator-test/apiNN/log.txt`, met schermafbeeldingen ernaast.

```sh
python3 tools/emulator_test.py 34 emulator-5560
```

Kijk de schermafbeeldingen altijd zelf na (kaart getekend, niets onder de systeembalken,
donkere modus en grote letters leesbaar): de controles zijn op tekst.

### 0.2 App installeren

```sh
./gradlew assembleDebug testDebugUnitTest      # unit tests moeten slagen
adb install -r app/build/outputs/apk/debug/app-debug.apk
adb emu geo fix 5.1763 52.2236 0 8 0           # Hilversum (lon lat hoogte sats snelheid-in-knopen)
adb logcat -c
```

Na elke testgroep: `adb logcat -d -b crash` moet leeg zijn, en
`adb logcat -d | grep -E "FATAL|ANR in io.github.wolfraam.knooppunten"` niets geven.

### 0.3 Verschillen per API-level om op te letten

| API | Wat is anders |
|-----|---------------|
| 26–28 | Geen systeembrede donkere modus; geen gebaren-navigatie. Locatievraag zonder "Alleen deze keer". |
| 29 | Eerste API met donkere modus (`cmd uimode night yes`); voorgrondservice heeft `foregroundServiceType` nodig. |
| 30 | Locatievraag met "Alleen deze keer"; `<queries>` nodig om de spraakmachine te vinden. |
| 31–32 | Keuze "Precies/Bij benadering" bij locatie; splash-scherm van het systeem; meldingen van voorgrondservices kunnen 10 s vertraagd zijn. |
| 33 | Eerste API met toestemming voor meldingen (`POST_NOTIFICATIONS`). |
| 34 | `FOREGROUND_SERVICE_LOCATION` verplicht; service start alleen met locatietoestemming. |
| 35 | Edge-to-edge afgedwongen: niets mag onder status- of navigatiebalk vallen. |
| 36–37 | Voorspellend terug-gebaar; 16 KB-pagina's (MapLibre-native libs moeten laden). |

---

## 1. Eerste keer starten

| # | Stap | Verwacht |
|---|------|----------|
| T01 | Start de app (`adb shell am start -n io.github.wolfraam.knooppunten/.MainActivity`). | Scherm **Mijn routes** met de uitleg in drie stappen: "Kies je start en je bestemming", "Start de navigatie", "Volg de bordjes", en knop **Maak je eerste route**. Geen crash, geen lege kaart. |
| T02 | Bekijk boven- en onderrand. | Titel staat onder de statusbalk, knop niet onder de navigatiebalk (vooral API 35+). |
| T03 | Draai het scherm (`adb shell settings put system user_rotation 1` met auto-rotate uit). Terug naar staand. | Layout past zich aan, geen crash, inhoud blijft. |

## 2. Nieuwe route maken (bewerkscherm)

| # | Stap | Verwacht |
|---|------|----------|
| T10 | Tik **Maak je eerste route**. | Bewerkscherm. Zonder locatietoestemming en zonder eerdere kijkplek: zoekscherm **"Waar wil je fietsen?"** met zoekveld en "Begin bij waar je nu bent". |
| T11 | Typ `Hilv` in het zoekveld. | Suggesties met **Hilversum** (offline, zonder internet). |
| T11a | Typ `Amsterdam Zuid`. | Bovenaan **Zuid** (Wijk in Amsterdam), daarna Zuidas, Zuidoost, Oud-Zuid. |
| T12 | Typ `xyzxyz`. | "Geen plaats gevonden voor “xyzxyz”". Wis met het kruisje (Zoekterm wissen). |
| T13 | Zoek `Hilversum` en kies het resultaat. | Kaart opent op Hilversum met de PDOK-achtergrond (Zonlicht-kleuren, straatnamen), knooppunten als groene bolletjes met nummers en de netwerklijnen. Speld op de gekozen plaats. |
| T14 | Tik **Naar mijn locatie** (locatieknop). | Uitleg/vraag om locatietoestemming. Sta toe (op 31+: "Precies", op 30+: "Bij gebruik van de app"). Kaart springt naar de emulatorpositie en zoomt zo ver uit dat een knooppunt in beeld is. |
| T15 | Tik een knooppunt op de kaart. | Het wordt **Start** in de lijst onderin; tekst "Tik nu je bestemming…". |
| T16 | Tik een knooppunt een paar km verderop. | De app vult de tussenpunten in ("Tussenpunt"), de route verschijnt als lijn over de fietspaden. Bovenin "Opgeslagen · <naam>". |
| T17 | Tik een derde knooppunt. | Komt achteraan, wordt het nieuwe **Einde**. |
| T18 | Tik bij een rij **Hierna invoegen** / Tussenvoegen, dan een knooppunt op de kaart. | Oranje invoegplek in lijst en oranje stippellijn op de kaart; knooppunt komt op die plek. Daarna springt invoegen terug naar het einde. **Annuleren** haalt de invoegplek weg. |
| T19 | **Invoegen vóór de start**, tik een knooppunt. | Wordt de nieuwe start. |
| T20 | Tik een knooppunt dat al direct voor/na de plek staat. | Melding "Knooppunt NN staat al direct voor of na deze plek". |
| T21 | Bij een tussenpunt: **Vermijden**. | Route loopt er omheen (of melding "Geen verbinding over het netwerk naar …"). |
| T22 | Verwijder een knooppunt met de prullenbak. Dan **Ongedaan maken** (rechtsboven). | Knooppunt weg, route herberekend; ongedaan maken zet hem terug. |
| T23 | Tik een rij in de lijst (Toon op kaart). | Kaart schuift naar dat knooppunt. |
| T24 | Sleep de greep tussen kaart en lijst omhoog en omlaag; tik de greep. | Verdeling verandert; tikken wisselt kaart groter / lijst groter. Na terug en opnieuw openen blijft de keuze. |
| T25 | Legenda: tonen en inklappen. | Legenda legt bolletjes en ringen uit; inklappen werkt. |
| T26 | Kompas: draai de kaart (twee vingers) en tik het kompas. | Kaart weer noord boven. (Via adb niet te draaien → n.v.t. als niet handmatig.) |
| T27 | Tik **Klaar**. | Routescherm van de nieuwe route. |
| T28 | Maak een tweede nieuwe route en ga direct terug zonder knooppunten. | Lege route wordt weggegooid; terug in Mijn routes zonder lege route. |

## 3. Routescherm

| # | Stap | Verwacht |
|---|------|----------|
| T30 | Bekijk het routescherm. | Kaart (300 dp) over de volle breedte, ook onder de statusbalk; zwevende terugknop en "Route bewerken"; paneel met naam, km, aantal knooppunten, offline-chip ("Niet offline") en **Navigeren**. |
| T31 | Knooppunten uitklappen en weer inklappen. | Ingeklapt: start › +n › eind. Uitgeklapt: tijdlijn met km vanaf de start. |
| T32 | Naam: tik potlood, wis de naam. | "Vul een naam in", opslaan niet mogelijk. Typ "Testroute", opslaan. Naam blijft na wijzigen van de route ("Een eigen naam blijft staan"). |
| T33 | Tik de bronvermelding op de kaart. | Dialoog **Bronnen** met OSM (ODbL) en BRT-Achtergrondkaart (CC BY 4.0), links, **Sluiten**. |
| T34 | Offline kaart uitklappen → **Kaart downloaden**. | Voortgang "Downloaden… nn%", daarna "Op je telefoon · x MB" en chip **Offline**. |
| T35 | Wijzig de route (Route bewerken, voeg een knooppunt toe, Klaar). | "Kaart verouderd" / "Route gewijzigd, bijwerken aanbevolen" met **Bijwerken**. Bijwerken werkt. |
| T36 | GPX uitklappen → **Opslaan**. | Systeem-bestandskiezer (SAF). Opslaan in Downloads → "GPX-bestand opgeslagen". Annuleren in de kiezer geeft geen foutmelding. |
| T37 | GPX → **Delen**. | Deelmenu van Android met een .gpx-bestand ("Route delen als GPX"). |
| T38 | Controleer het GPX-bestand (`adb shell cat /sdcard/Download/*.gpx | head`). | Geldige GPX met `<trk>` en `<wpt>` per knooppunt. |
| T39 | **Route verwijderen** → **Annuleren**, daarna opnieuw → **Verwijderen**. | Eerst blijft de route; daarna terug in Mijn routes zonder die route, offline kaart ook weg. |

## 4. Mijn routes

| # | Stap | Verwacht |
|---|------|----------|
| T40 | Maak twee routes. Bekijk de lijst. | Kaart per route met mini-kaartje (traject op PDOK), km, aantal knooppunten. |
| T41 | ⋮-menu van een route. | Navigeren, GPX, verwijderen e.d. werken als op het routescherm. |
| T42 | Tik **Nieuwe route** in de lijst. | Bewerkscherm; lege route begint nu op de eigen locatie (toestemming is er). |

## 5. Instellingen en Over

| # | Stap | Verwacht |
|---|------|----------|
| T50 | Tandwiel **Instellingen** in Mijn routes. | Navigeren: Op het scherm / Scherm en spraak / Alleen spraak. Gesproken meldingen per soort, vooraankondiging (meerdere afstanden), resterende afstand per 1–10 km, herhalen naast de route (Niet/15 s/…/2 min), offline kaart "Vragen voor het navigeren". |
| T51 | Kies **Scherm en spraak**. | Zonder Nederlandse stem: melding "Er is geen Nederlandse stem geïnstalleerd…" met **Nederlandse stem installeren**; zonder spraakmachine: "Deze telefoon heeft geen spraakfunctie…". Met stem: **Stem testen** spreekt "Over 300 meter knooppunt 42, daar rechtsaf naar 17." |
| T52 | Zet alle vooraankondigingsafstanden uit. | De laatste blijft aan (minstens één). |
| T53 | Wijzig instellingen, sluit de app geheel (`am force-stop`), open opnieuw. | Instellingen zijn bewaard. |
| T54 | **Over de app**. | Versie 0.1, bronnen, privacy, links. |
| T55 | **Opensourcelicenties**. | Lijst met bibliotheken; tik één → licentietekst; "MapLibre Native: meegeleverde onderdelen" opent de notice. **Terug** werkt. |

## 6. Navigeren

Gebruik een route bij Hilversum (bijv. knooppunten 55 → 31). Zet eerst de
emulator op het begin van de route.

| # | Stap | Verwacht |
|---|------|----------|
| T60 | Route zonder offline kaart → **Navigeren**. | Dialoog **Kaart voor onderweg?** met Downloaden / **Zonder kaart** / Niet meer vragen. Kies Zonder kaart. |
| T61 | Eerste keer navigeren. | Uitleg **Je locatie gebruiken** vóór de systeemvraag; op API 33+ ook **Meldingen tonen**. "Niet nu" → "Voor navigeren is je locatie nodig." met Toestemming geven. |
| T62 | Geef toestemming. | Navigatiescherm: bovenaan volgend knooppunt + afstand en het knooppunt daarna; onderaan knooppunten/afstand te gaan, Afgelegd/Snelheid/Gemiddeld, pauzeknop. Volgend knooppunt paars. Onderpaneel uitgeklapt, ook als het de vorige rit ingeklapt was. |
| T63 | Meldingenlade (`adb shell cmd statusbar expand-notifications`), meteen na het starten, nog stilstaand. | Melding "Naar NN · x m" met knop **Stoppen**, ook op API 33+ direct na **Toestaan** van meldingen (zonder eerst te rijden). |
| T64 | Rit: `python3 tools/simulate_route.py 55 31` (sneller: `--snelheid 60`). Gemiddeld verschijnt pas na 30 s rijden. | Afstand naar volgend knooppunt loopt af (ook als de emulator eerst ver weg stond: Afgelegd telt die sprong niet); na passeren wordt het volgende knooppunt actief ("gehad"); Afgelegd en Snelheid lopen op; kaart volgt en draait mee. |
| T65 | Tijdens de rit: home-knop, 20 s wachten, terug naar de app. | Navigatie liep door (voorgrondservice), melding werd bijgewerkt. |
| T66 | Scherm uit (`adb shell input keyevent 26`), 20 s, scherm aan. | Navigatie liep door; positie klopt. |
| T67 | Afwijken: `python3 tools/simulate_detour.py 55 31`. | Bovenpaneel oranje, pijl en "… m terug naar de route, dan naar NN", oranje stippellijn, kaart zoomt uit. Terug op de route: weer normaal. In logcat (tag `Spraak`) één keer "Je bent van de route af". |
| T68 | Verkeerde kant op rijden (rit in omgekeerde volgorde: `simulate_route.py 31 55` nadat 55 gepasseerd is). | "Keer om" / "Je fietst de verkeerde kant op". |
| T69 | Kompas / Volg mijn positie: schuif de kaart, tik locatieknop. | Kaart volgt weer; kompas wisselt "Kaart in rijrichting" / "Kaart met noord boven". |
| T70 | Spraak-knop onder het kompas: uit en aan. | Wisselt; weer aan = vorige spraakstand. |
| T71 | Instellingen-knop tijdens navigeren, terug. | Navigatie loopt door. |
| T72 | **Route aanpassen** tijdens navigeren. | Bewerkscherm in navigeerstand: gefietste punten grijs en vast, "Je bent hier" met Hier invoegen, "Navigatie loopt door". Voeg een knooppunt toe, **Klaar** → navigatie neemt de route over met behoud van rit. |
| T73 | Rij de route uit. | **Je bent er!** / "Route voltooid" met gefietste afstand. |
| T74 | **Stoppen** (op het scherm en via de melding). | Navigatie stopt, melding verdwijnt, service weg (`adb shell dumpsys activity services io.github.wolfraam.knooppunten` toont geen NavigationService). |
| T75 | Navigeren met locatie uit (`adb shell cmd location set-location-enabled false`, API 30+; ouder: `settings put secure location_mode 0`). | "Zet locatie aan om te navigeren." Locatie weer aan → navigatie pakt het op. |
| T76 | Route met < 2 knooppunten → Navigeren. | "Voeg minstens twee knooppunten toe om te kunnen navigeren." (knop uit). |
| T77 | Instellingen: Alleen spraak, navigeren. | Scherm mag uit (geen keep-screen-on); melding en navigatie lopen door. |

## 7. Offline en robuustheid

| # | Stap | Verwacht |
|---|------|----------|
| T80 | Vliegtuigstand/geen netwerk (`adb shell svc wifi disable; adb shell svc data disable`). Open route met offline kaart. | Kaart langs de route zichtbaar; knooppunten en plaatsen zoeken werken (meegeleverd). |
| T81 | Zonder netwerk: route zonder offline kaart, in een gebied dat nog niet in de cache zit (anders is de download meteen klaar). Werkt `svc wifi disable` niet (zo op API 26), doe eerst `adb root` (en daarna `adb unroot`). | Geen crash; achtergrond leeg of uit cache, knooppunten en lijn zichtbaar. Downloaden toont "Wacht op internet…" (chip: "Wacht op internet"). Netwerk weer aan: download loopt af. |
| T82 | Proces doden in het bewerkscherm (`adb shell am kill io.github.wolfraam.knooppunten` na home), terug naar de app. | App herstelt; route is bewaard. |
| T83 | Donkere modus (API 29+: `adb shell cmd uimode night yes`). | App leesbaar (eigen thema), geen onleesbare tekst. Daarna `night no`. |
| T84 | Grote letters (`adb shell settings put system font_scale 1.3`). | Teksten passen, knoppen bereikbaar. Daarna terug naar 1.0. |
| T85 | Terug-knop/gebaar op elk scherm. | Logische terugweg; vanaf Mijn routes sluit de app. |
| T86 | Back-up: `adb shell bmgr backupnow io.github.wolfraam.knooppunten` (alleen als transport aanwezig). | Geen fout; alleen database en instellingen. |
| T87 | logcat na alle tests. | Geen FATAL EXCEPTION, geen ANR, geen `StrictMode`-crashes. |

---

## Resultaten

Vul per API in: OK / FOUT / n.v.t. Een FOUT krijgt een regel onder "Bevindingen".

| Test | 26 | 27 | 28 | 29 | 30 | 31 | 32 | 33 | 34 | 35 | 36 | 37 |
|------|----|----|----|----|----|----|----|----|----|----|----|----|
| T01–T03 Eerste start | | | | | | | | | | | | |
| T10–T28 Bewerken | | | | | | | | | | | | |
| T30–T39 Routescherm | | | | | | | | | | | | |
| T40–T42 Mijn routes | | | | | | | | | | | | |
| T50–T55 Instellingen/Over | | | | | | | | | | | | |
| T60–T77 Navigeren | | | | | | | | | | | | |
| T80–T87 Robuustheid | | | | | | | | | | | | |

### Bevindingen

| API | Test | Wat er gebeurde | Status |
|-----|------|-----------------|--------|
