# Fietsknooppunt

Android-app om fietsroutes samen te stellen uit Nederlandse fietsknooppunten.

## Functies

- Meerdere routes maken, openen en verwijderen.
- De naam van een route wijzigen (apart scherm).
- De knooppunten van een route bewerken (apart scherm): een kaart met alle
  knooppunten boven, de route als tijdlijn onder.
  - Tik op een knooppunt op de kaart om het toe te voegen.
  - Tik op **+** tussen twee punten in de lijst om daar in te voegen. De
    oranje stippellijn op de kaart laat zien waar het volgende punt komt.
  - Knooppunten die verbonden zijn met het vorige punt krijgen een groene ring.
  - Verwijderen met de prullenbak, ongedaan maken via de knop rechtsboven.
  - Tik op een punt in de lijst om het op de kaart te tonen.
- Een route navigeren (knop **Navigeren** op het routescherm, of het
  navigatie-icoon in de routelijst):
  - Bovenaan het volgende knooppunt met de afstand erheen (langs de route) en
    het knooppunt daarna; onderaan het aantal knooppunten en de afstand die nog
    te gaan zijn.
  - De navigatie begint bij het punt van de route dat het dichtst bij je is;
    ben je nog op weg naar het begin, dan is het eerste knooppunt het volgende.
  - Meer dan ~50 m van de route: een melding met de afstand tot de route. De
    route zelf verandert niet.
  - De kaart volgt je en draait mee met de rijrichting; het kompas zet hem
    noord boven. Na verschuiven brengt de locatieknop je terug.
  - Het scherm blijft aan; met het scherm uit of in een andere app loopt de
    navigatie niet door, maar pakt hij je positie weer op als je terugkomt.

## Techniek

- Kotlin, Jetpack Compose (Material 3), minSdk 26
- Room voor de opslag van routes
- Bewerkscherm: osmdroid met de PDOK BRT-Achtergrondkaart (rastertegels, variant pastel) van het Kadaster
- Navigatiescherm: MapLibre met de vectortegels van dezelfde BRT-Achtergrondkaart, zodat straatnamen
  rechtop blijven als de kaart meedraait. De stijl (`app/src/main/assets/pdok-pastel.json`) is de
  PDOK-stijl "standaard" met zachtere kleuren; opnieuw maken met `python3 tools/make_pastel_style.py`
- Knooppuntdata meegeleverd in `app/src/main/assets/knooppunten.csv`

## Bouwen

```sh
./gradlew assembleDebug          # APK in app/build/outputs/apk/debug/
./gradlew testDebugUnitTest      # unit tests
./gradlew installDebug           # installeren op een aangesloten toestel
```

## Knooppuntdata bijwerken

De data komt uit OpenStreetMap (via de Overpass API) en wordt gegenereerd met:

```sh
python3 tools/generate_knooppunten.py
```

Het script haalt Nederland in vakken op, voegt de OSM-nodes die bij hetzelfde
knooppunt horen samen en leidt de verbindingen af uit de fietsnetwerk-relaties.
Per verbinding bewaart het ook het pad over de weg (kortste weg over de wegen
van de relatie, vereenvoudigd tot op ~4 m), zodat de kaart de lijnen over de
fietspaden tekent. Zie het script voor het bestandsformaat.

Overpass is vaak overbelast. Het script probeert het daarom opnieuw, splitst een
vak dat blijft mislukken in kleinere vakken en bewaart elk opgehaald vak in
`build/overpass-cache`, zodat een afgebroken download bij een herstart verder
gaat. Leeg die map voor verse data.

Met `KNOOPPUNTEN_DUMP=dump.json` bewaart het script de opgehaalde OSM-data; met
`python3 tools/generate_knooppunten.py dump.json` kun je daarna opnieuw
genereren zonder te downloaden. `KNOOPPUNTEN_OUT=pad.csv` schrijft naar een
ander bestand dan de asset.

Data © OpenStreetMap-bijdragers, beschikbaar onder de
[ODbL](https://www.openstreetmap.org/copyright). Achtergrondkaart: Kaartgegevens © Kadaster.

## Aandachtspunten

- Verbindingen volgen de fietspaden uit OSM. Is een netwerk-relatie in OSM
  onvolledig, of zitten in de route twee knooppunten na elkaar die niet
  rechtstreeks verbonden zijn, dan is de lijn recht.
- De PDOK-kaart dekt alleen Nederland: buiten de grens is de achtergrond leeg
  (de knooppunten en de route worden wel getekend).
