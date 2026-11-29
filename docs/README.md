# Knooppunten Fietsen

Android-app om fietsroutes samen te stellen uit Nederlandse fietsknooppunten.

## Functies

- Meerdere routes maken, openen en verwijderen. Zonder routes legt de lijst in
  drie stappen uit hoe de app werkt.
- **Nieuwe route** opent meteen het kiezen van knooppunten; **Klaar** brengt je
  naar het routescherm (kaartje van de route, Navigeren bovenaan). Een nieuwe
  route die leeg blijft wordt weer weggegooid.
- De naam volgt de route ("Hilversum – Baarn", "Rondje Hilversum") tot je hem
  zelf wijzigt (dialoog op het routescherm).
- De knooppunten van een route bewerken (apart scherm): een kaart met alle
  knooppunten boven, de route als tijdlijn onder. De greep ertussen versleept
  de verdeling (tikken: grote kaart); de keuze wordt onthouden.
  - Een lege route begint op je eigen locatie, anders waar je de vorige keer
    keek; de allereerste keer vraagt het zoekscherm "Waar wil je fietsen?".
    Wijken zijn te vinden met de stad ervoor of erachter ("Amsterdam Zuid",
    "Zuid Amsterdam"), ook met de woorden door elkaar.
  - Tik je start en je bestemming: de knooppunten ertussen vult de app zelf in
    (tussenpunten). **Vermijden** bij een tussenpunt laat de route eromheen lopen.
  - Tik op **Hierna invoegen** om ergens tussen te voegen. De oranje
    stippellijn op de kaart laat zien waar het volgende punt komt.
  - De legenda (in te klappen) legt de bolletjes en ringen uit.
  - Verwijderen met de prullenbak, ongedaan maken via de knop rechtsboven.
    Alles wordt meteen bewaard.
  - Tik op een punt in de lijst om het op de kaart te tonen.
- Een route navigeren (knop **Navigeren** op het routescherm of in de
  routelijst). Staat de kaart van de route nog niet op de telefoon, dan vraagt
  de app eerst of die gedownload moet worden (uit te zetten in de
  instellingen). Voor de toestemming voor locatie en meldingen legt een
  dialoog eerst uit waarvoor die nodig is.
  - Bovenaan het volgende knooppunt met de afstand erheen (langs de route) en
    het knooppunt daarna; onderaan het aantal knooppunten en de afstand die nog
    te gaan zijn.
  - De navigatie begint bij het punt van de route dat het dichtst bij je is;
    ben je nog op weg naar het begin, dan is het eerste knooppunt het volgende.
    Ben je bij het einde (de laatste ~100 m) en heb je de route nog niet
    gereden, dan stuurt hij je eerst naar het begin; aangekomen ben je pas
    na het rijden van de route.
  - Meer dan ~50 m van de route: het bovenpaneel wordt oranje en wijst je terug
    naar de route, met een pijl en de afstand hemelsbreed tot het
    terugkeerpunt, en welk knooppunt daarna komt. Op de kaart loopt een
    oranje stippellijn naar dat punt en zoomt de kaart zo ver uit dat het in
    beeld is. Het terugkeerpunt is het dichtstbijzijnde punt van de route
    vanaf waar je eraf ging; een stuk verderop dat maar iets dichterbij ligt
    wint niet (overgeslagen route telt mee). Er is geen wegennet aan boord,
    dus de stippellijn is hemelsbreed, niet over de weg.
  - De kaart volgt je en draait mee met de rijrichting; het kompas zet hem
    noord boven. Na verschuiven brengt de locatieknop je terug.
  - Het volgende knooppunt is paars, op de kaart en in de rij onderin; oranje
    blijft voor waarschuwingen (van de route af, verkeerde kant op).
  - Gesproken meldingen: voor elk knooppunt welke kant je daar op gaat ("Over
    300 meter knooppunt 20, daar linksaf naar 30", vlak ervoor nog eens "Bij
    knooppunt 20 linksaf"), en één keer "Je bent van de route af" als je van
    de route raakt (fiets je langs de rand en ben je net terug, dan niet
    opnieuw). Terug op de route geldt pas binnen ~30 m, zodat het niet heen en
    weer springt.
  - Het onderpaneel is in te klappen; elke navigatie begint uitgeklapt.
  - Onder het kompas zet een knop de spraak aan of uit (uit = op het scherm;
    weer aan = de spraakstand van daarvoor) en opent een tweede de
    instellingen; de navigatie loopt intussen door.
  - De bronvermelding op de kaart is hier, en bij route wijzigen, niet aan te
    tikken (te vaak per ongeluk); de bronnen staan bij Over en op de routekaart.
  - Het scherm blijft aan; met het scherm uit of in een andere app loopt de
    navigatie niet door, maar pakt hij je positie weer op als je terugkomt.

## Techniek

- Kotlin, Jetpack Compose (Material 3), minSdk 26
- Room voor de opslag van routes
- Alle kaarten (bewerkscherm, navigatie, routekaartjes): MapLibre met de vectortegels van de
  BRT-Achtergrondkaart van het Kadaster (via PDOK), zodat straatnamen rechtop blijven als de kaart
  meedraait. De stijl (`app/src/main/assets/pdok-pastel.json`) is de PDOK-stijl "standaard" met
  eigen palet "Zonlicht": getinte grond, donkerder gebouwen, witte straten met een donkere rand, en
  ook stoepen/pleinen/bospaden en sloten; opnieuw maken met `python3 tools/make_pastel_style.py`
- Knooppuntdata meegeleverd in `app/src/main/assets/knooppunten.csv`

## Bouwen

```sh
./gradlew assembleDebug          # APK in app/build/outputs/apk/debug/
./gradlew testDebugUnitTest      # unit tests
./gradlew installDebug           # installeren op een aangesloten toestel
```

## Publiceren

Release-builds worden met R8 verkleind en worden ondertekend met de uploadsleutel.
Die staat niet in git; zet hem in `keystore.properties` in de projectmap:

```properties
storeFile=/pad/naar/upload.jks
storePassword=...
keyAlias=upload
keyPassword=...
```

(of via de omgevingsvariabelen `KNOOPPUNTEN_KEYSTORE`, `KNOOPPUNTEN_KEYSTORE_PASSWORD`,
`KNOOPPUNTEN_KEY_ALIAS` en `KNOOPPUNTEN_KEY_PASSWORD`). Een nieuwe sleutel maken:

```sh
keytool -genkeypair -keystore upload.jks -alias upload -keyalg RSA -keysize 4096 -validity 10000
./gradlew bundleRelease          # app/build/outputs/bundle/release/app-release.aab voor de Play Store
```

### Release via GitHub Actions

De workflow `.github/workflows/release.yml` bouwt een ondertekende bundle zodra je een versietag
pusht:

```sh
git tag v0.2 && git push origin v0.2
```

De `versionName` komt uit de tag (`0.2`), de `versionCode` wordt `major*10000 + minor*100 + patch`
(`v0.2` → 200, `v1.0.3` → 10003), dus tags moeten steeds hoger worden. De `.aab` en `mapping.txt`
staan daarna onder *Artifacts* bij de workflow-run (30 dagen); upload de bundle met de hand in de
Play Console en voeg `mapping.txt` toe voor leesbare crashrapporten.

Eenmalig de secrets instellen (Settings › Secrets and variables › Actions):

| Secret | Inhoud |
|---|---|
| `KEYSTORE_BASE64` | uitvoer van `base64 -w0 upload.jks` |
| `KNOOPPUNTEN_KEYSTORE_PASSWORD` | wachtwoord van de keystore |
| `KNOOPPUNTEN_KEY_ALIAS` | alias, bijv. `upload` |
| `KNOOPPUNTEN_KEY_PASSWORD` | wachtwoord van de sleutel |

Lokaal bouwen zonder tag geeft `versionCode` 1 en `versionName` 0.1; geef ze anders mee met
`./gradlew bundleRelease -PversionCode=200 -PversionName=0.2`.

Wat de app zelf regelt:

- **Over de app** (Instellingen › Over de app): versie, bronnen met hun licenties, privacy en de
  opensourcelicenties. De lijst met bibliotheken maakt de AboutLibraries-plugin bij het bouwen
  (heeft internet nodig voor de licentieteksten). De notice van de native kaartmotor staat in
  `app/src/main/assets/licenties/maplibre-native-android.md` (uit `platform/android/LICENSE.md`
  van maplibre-native); vervang die bij een nieuwe MapLibre-versie.
- **Bronvermelding** op elke kaart; tikken toont de bronnen met links naar de licenties.
- **Back-up**: alleen routes en instellingen; de offline kaarten niet (die zijn groot en kunnen
  opnieuw gedownload worden).

Nodig in de Play Console (niet in de code):

- Privacyverklaring: [PRIVACY.md](PRIVACY.md), bijvoorbeeld als link naar dit bestand op GitHub
  (de repository moet dan openbaar zijn) of via GitHub Pages.
- Gegevensveiligheid: geen gegevens verzameld of gedeeld (locatie wordt alleen op het toestel
  gebruikt).
- Verklaring voor de voorgrondservice met type `location` (navigatie met het scherm uit), met een
  korte video van de navigatie.
- Inhoudsclassificatie, doelgroep, winkelvermelding met schermafbeeldingen, pictogram van
  512×512 en een feature graphic van 1024×500.

## Navigatie testen in de emulator

Beide scripts sturen nep-GPS naar de emulator (`adb emu geo fix`); `--droog`
toont alleen de posities, `--help` geeft alle opties.

```sh
python3 tools/simulate_route.py 55 31          # rit langs knooppunt 55 en 31 (Hilversum)
python3 tools/simulate_detour.py 55 31         # rit, 250 m van de route af, terug en verder
python3 tools/simulate_detour.py 55 31 --kant links --uit 400 --parallel 600
```

`simulate_detour.py` volgt op de terugweg het terugkeerpunt zoals de app het
berekent, en toont per positie wat de app hoort te laten zien
("230 m terug naar de route, dan naar 31").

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

## Licentie

De code valt onder de [Apache License 2.0](../LICENSE).

Dat geldt niet voor de meegeleverde data:

- `app/src/main/assets/knooppunten.csv` en `app/src/main/assets/plaatsen.tsv` zijn afgeleid
  van OpenStreetMap: © OpenStreetMap-bijdragers, onder de
  [ODbL](https://opendatacommons.org/licenses/odbl/1-0/).
- `app/src/main/assets/pdok-pastel.json` is een bewerking van de PDOK-stijl "standaard" van de
  BRT-Achtergrondkaart: © Kadaster, onder [CC BY 4.0](https://creativecommons.org/licenses/by/4.0/deed.nl).
- `app/src/main/assets/licenties/maplibre-native-android.md`: zie de licenties in dat bestand.
