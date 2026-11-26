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

## Techniek

- Kotlin, Jetpack Compose (Material 3), minSdk 26
- Room voor de opslag van routes
- osmdroid voor de kaart, met de PDOK BRT-Achtergrondkaart (variant pastel) van het Kadaster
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
Zie het script voor het bestandsformaat.

Data © OpenStreetMap-bijdragers, beschikbaar onder de
[ODbL](https://www.openstreetmap.org/copyright). Achtergrondkaart: Kaartgegevens © Kadaster.

## Aandachtspunten

- De lijnen van de route lopen recht van knooppunt naar knooppunt, nog niet
  over de echte fietspaden.
- De PDOK-kaart dekt alleen Nederland: buiten de grens is de achtergrond leeg
  (de knooppunten en de route worden wel getekend).
