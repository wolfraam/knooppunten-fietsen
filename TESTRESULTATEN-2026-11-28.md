# Testronde 2026-11-28

Volgens [TESTSCRIPT.md](TESTSCRIPT.md), debug-build van commit `7686d07`, op schone emulators
(x86_64, 1080×2400, 420 dpi, `-wipe-data`) voor API 26 t/m 37. Uitgevoerd met
`tools/emulator_test.py` (42 controles per API) en nagekeken op de schermafbeeldingen.
Unit tests (`./gradlew testDebugUnitTest`) slagen.

## Uitkomst per API-level

| Test | 26 | 27 | 28 | 29 | 30 | 31 | 32 | 33 | 34 | 35 | 36 | 37 |
|------|----|----|----|----|----|----|----|----|----|----|----|----|
| T01–T03 Eerste start | OK | OK | OK | OK | OK | OK | OK | OK | OK | OK | OK | OK |
| T10–T28 Bewerken | OK | OK | OK¹ | OK | OK | OK | OK | OK | OK | OK | OK | OK |
| T30–T39 Routescherm | OK | OK² | OK¹ | OK | OK | OK | OK | OK | OK | OK | OK | OK |
| T40–T42 Mijn routes | OK | OK | OK | OK | OK | OK | OK | OK | OK | OK | OK | OK |
| T50–T55 Instellingen/Over | OK | OK | OK | OK | OK | OK | OK | OK | OK | OK | OK | OK |
| T60–T77 Navigeren | OK | OK | OK | OK | OK | OK | OK | **B1** | **B1** | **B1** | **B1** | **B1** |
| T80–T87 Robuustheid | OK | OK | OK | OK | OK³ | OK | OK | OK | OK | OK | OK | OK |

¹ API 28: uiautomator kan het scherm niet lezen zolang een tekstveld focus heeft; zoeken en
naam wijzigen zijn op de schermafbeeldingen nagekeken.
² API 27 (kaal image): bij Delen zegt Android "No apps can perform this action": er is geen
app om mee te delen. De app doet het juiste.
³ API 30: de gemelde crash was uiautomator zelf (twee dumps tegelijk), niet de app.

Geen enkele crash of ANR van de app op welk API-level dan ook. Alle vier bevindingen zijn
dezelfde dag opgelost en nagetest (zie hieronder).

## Bevindingen

| # | API | Test | Wat er gebeurde | Ernst |
|---|-----|------|-----------------|-------|
| B1 | 33–37 | T63 | **Navigatiemelding ontbreekt na "Toestaan".** Als locatie al toegestaan was (vanuit de bewerkkaart), start `NavigationService` al bij het openen van het navigatiescherm, vóór de vraag om meldingen. Android 13+ verbergt de voorgrondmelding dan. Na **Toestaan** wordt hij niet opnieuw geplaatst: `updateNotification` doet alleen iets als de tekst verandert en `onStartCommand` slaat het plaatsen over als de service al op de voorgrond staat. Gereproduceerd op API 36: 60 s stilstaan, ook na home en terug, geen melding. Zodra je rijdt verschijnt hij wel. Mogelijke oplossing: in `onStartCommand` bij `foreground == true` `lastNotification = null` zetten en `updateNotification(ui)` aanroepen (`onResume` start de service na de toestemmingsvraag toch opnieuw). | middel |
| B2 | 29+ | T83 | Donkere modus, routescherm: witte klok en statusiconen op de lichte kaart, slecht leesbaar. Het navigatiescherm zet donkere iconen (`DarkStatusBarIcons()`), het routescherm niet. | klein |
| B3 | alle | T14 | Is de laatst bekende locatie (< 5 min oud) buiten het netwerk, dan meldt de locatieknop "Er zijn geen knooppunten in de buurt van je locatie" en wacht hij niet op een verse fix. Gezien op elke verse emulator (opstartlocatie Californië); op een echte telefoon zeldzaam (net terug van over de grens). | klein |
| B4 | alle | T81 | Downloaden zonder internet blijft "Downloaden… 0%" tonen; "Wacht op internet…" verschijnt nooit. MapLibre pauzeert dan stil (`ConnectivityReceiver: connected - false`) en roept `onError` niet aan, en alleen daarop zette de app `waiting`. Met netwerk terug gaat de download wel vanzelf verder. | klein |

## Opgelost (zelfde dag)

| # | Wijziging | Nagetest |
|---|-----------|----------|
| B1 | `NavigationService.onStartCommand`: staat de service al op de voorgrond, dan de melding opnieuw plaatsen (ook bij gelijke tekst). Het navigatiescherm start de service bij elke `ON_RESUME`, dus ook na de vraag om meldingen. | Volledige doorloop API 33 en 37: 42/42, T63 OK. |
| B2 | `DarkStatusBarIcons` naar `ui/map/StatusBarIcons.kt`, met `enabled`; het routescherm zet donkere iconen zolang de kaart achter de statusbalk zit. | API 37 donker: donkere iconen op de kaart, lichte iconen als het paneel onder de statusbalk geschoven is. |
| B3 | Locatieknop: een opgeslagen positie buiten het netwerk telt niet. Bij een positie buiten het netwerk de melding tonen, maar tot de time-out (30 s) blijven luisteren en alsnog verspringen naar een goede positie. | Verse API 26: eerste fix Californië → melding → volgende fix Hilversum → kaart springt erheen. |
| B4 | `OfflineMaps` volgt het standaardnetwerk (`registerDefaultNetworkCallback`); zonder netwerk is een onvoltooide download "wachtend". Chip op het routescherm: "Wacht op internet". | API 26 (netwerk uit via root): "Wacht op internet… 74%", na netwerk aan "Op je telefoon · 2 MB". |

## Emulator-effecten (geen app-fouten)

- Met `-gpu swiftshader_indirect` (oude GLES 3.0-renderer) tekent MapLibre geen iconen of
  tekst: geen positiepijl, geen plaatsnamen, oranje blokjes op knooppunten. Met de standaard
  (ANGLE) is alles goed.
- API 26-emulator leest de snelheid van `geo fix` als m/s in plaats van knopen (60 → 117 km/u).
- Eén keer viel bij `adb shell input text` de laatste letter weg (API 36, koude emulator);
  20 herhalingen gingen goed, dus niet als fout aangemerkt.

## Met de hand (alleen API 37)

- T76 route met één knooppunt: Navigeren uitgeschakeld met "Voeg minstens twee knooppunten
  toe…". OK.
- T80 offline kaart zonder netwerk, na herstart van de app: kaart langs de route zichtbaar,
  gelijk aan online. OK.
- T81 zonder netwerk: plaats zoeken, knooppunten en netwerklijnen werken, geen crash. Downloaden: zie B4.
- T28 nieuwe route zonder knooppunten → Klaar: route weggegooid, terug in de lijst. OK.

## Niet getest

Draaien met twee vingers (T26), spraak echt beluisteren (T51), verkeerde kant op (T68),
locatie uit tijdens navigeren (T75), alleen-spraak met scherm uit (T77), terug-gebaar op elk
scherm (T85) en back-up (T86).
