# Zapper – technische documentatie

Voor wie aan Zapper ontwikkelt of de build- en publicatiestraat beheert.
De gebruikershandleiding staat in de [README](../README.md).

## Architectuur

```
┌──────────────────── Android TV ─────────────────────┐
│  UI (Compose for TV)  ◄── Room-index ◄── Sync-worker │
│        │                                   │          │
│        ▼                                   ▼          │
│  Player (Media3 + Widevine)        PluginManager      │
│        ▲                          (DEX, signatuur,    │
│        └── manifest + licentie ──  self-test, rollback)
└───────────────────────────────────────▲───────────────┘
                                        │ index.json (+ .sig), plugin-jars
┌────────────── GitHub ─────────────────┴───────────────┐
│ ci.yml             tests + debug-APK bij elke push     │
│ plugins.yml        bouwt, dext, signeert, publiceert   │
│ app-release.yml    release-APK + app.json (tag v*)     │
│ nightly-health.yml contracttest op runner thuis        │
│                    ↳ faalt? HAR-opname + fix-agent → PR│
│ upstream-watch.yml Kodi-add-on gewijzigd? agent → PR   │
└────────────────────────────────────────────────────────┘
```

De UI leest uitsluitend uit de lokale Room-index, zodat het startscherm meteen opent, ook als
een platform even plat ligt. Een periodieke worker synchroniseert de catalogus per zender.

## Modules

| Module | Rol |
|---|---|
| `provider-api/` | Het contract tussen app en plugins (`StreamingProvider`, `HostServices`, modellen) plus gedeelde helpers (cookie-jar, redirects, `ProviderSelfTest`). Geen dependencies. |
| `plugins/<id>/` | Eén platform per module: `vrtmax`, `play`, `focuswtv`. Pure JVM-Kotlin, `compileOnly` op provider-api. CI zet de jar om naar DEX. |
| `plugin-testkit/` | JVM-host en `ContractTest` om plugins zonder Android live te testen. |
| `app/` | Host: plugin-loader (DexClassLoader + handtekening + rollback), Room-index, categorie-mapping, UI, player, self-update. |

## Het plugin-contract (provider-api)

Plugins leveren enkel logica: inloggen, catalogus, details, stream resolven. Netwerk (altijd via
`host.http`, met een cookie-jar per provider), opslag, DRM-afspelen en UI zitten in de host.
Fouten gaan via `ProviderException` met een `ErrorKind`; `API_CHANGED` betekent dat het platform
gewijzigd is en is het signaal voor de health-check.

Elke breaking change verhoogt `PROVIDER_API_VERSION` (nu **6**) en vraagt een app-release; de app
laadt enkel plugins met exact dezelfde versie.

**Compatibiliteit app ↔ plugins.** De workflows lezen `PROVIDER_API_VERSION` uit provider-api (geen tweede
kopie). `plugins/index.json` bevat per zender de laatste build *per plugin-API* (laatste 3 API's) en bovenaan
`apiVersion`; jars waar de index naar verwijst worden nooit opgeruimd. Zo houdt een oudere app zijn laatste
passende build. De app beoordeelt de index bij elke update-check (`PluginCompat.evaluate`, bewaard in de
prefs): vraagt de nieuwste build van een zender een hogere plugin-API, dan is een **app-update verplicht**
(gele melding op het startscherm, uitleg + installeerknop bovenaan Instellingen). `app/app.json` heeft
`providerApiVersion`, zodat de app weet of de gepubliceerde APK die API al heeft. Een zender zonder build
voor deze app (app nieuwer dan de plugins) staat als "nog geen plugin" in Instellingen. Geïnstalleerde
builds onthouden hun plugin-API (`api.<id>.<build>`); een build voor een andere API wordt niet geladen
(builds van vóór dit bijhouden gelden als ≤ 4), en dan doet de onderhoudsjob meteen een update-check.

Optionele mogelijkheden staan als vlag in `ProviderInfo`:

| Vlag | Methodes | VRT MAX | Play | Focus & WTV |
|---|---|---|---|---|
| `syncsProgress` | `continueWatching()`, `reportProgress()`, `Episode.progress` | ✓ | ✓ | – |
| `supportsMyList` | `myList()`, `setInMyList()` | ✓ | ✓ | – |
| `supportsContinueRemoval` | `removeFromContinueWatching()` | ✓ | ✓ | – |
| `requiresLogin` | `login()`, `isLoggedIn()` | ✓ | ✓ | – (geen login) |
| `loginMethod = DEVICE_CODE` | `startDeviceLogin()`, `pollDeviceLogin()` | – | – | – (enkel VTM GO) |

VTM GO staat niet in de tabel: `requiresLogin`, `syncsProgress`, `supportsMyList`, `supportsContinueRemoval`
en `loginMethod = DEVICE_CODE`.

`tvGuide()` (v6, geen vlag; standaard leeg) geeft per live-zender het lopende en de volgende programma's
(`LiveProgram`), met waar mogelijk seizoen, aflevering, beeld en programma-id:

| | Bron | Bijzonderheden |
|---|---|---|
| VRT MAX | GraphQL `ElectronicProgramGuidePage` (`current`, `next`) op `/vrtmax/tv-gids/<zender>/` | uren als tekst; beeld = schermafdruk van de livestream (max. 2 min oud); niet voor Sporza en VRT NWS |
| VTM GO | `broadcasts` in `/live` | volledige dag, met "S4 A42" en beeld |
| Play | `epgPrograms` in `/tv/v1/liveStreams` | enkel nu + volgende; soms met programma-id |
| Focus & WTV | – | geen gids gevonden |

DRM wordt nooit omzeild: plugins leveren een manifest en een Widevine-licentie-URL met headers,
de app speelt af via de Widevine-CDM van het toestel.

### Per platform

- **VRT MAX** – OIDC-login, GraphQL-catalogus per genre, "Programma's verder kijken",
  resumepunten (`ddt.profiel.vrt.be`), favorieten (`setFavorite`), live-zenders met logo's uit
  `brandLogos`. Afgeleid van [add-ons/plugin.video.vrt.nu](https://github.com/add-ons/plugin.video.vrt.nu).
- **Play** (vroeger GoPlay) – AWS Cognito-login (USER_SRP_AUTH, `CognitoSrp.kt`, bit voor bit getest
  tegen de Python-code van de add-on), A–Z-catalogus zonder Play Kinepolis (huren/kopen), "Kijk verder",
  Mijn lijst, Widevine via KeyOS. Afgeleid van [add-ons/plugin.video.play](https://github.com/add-ons/plugin.video.play).
- **VTM GO** – login met code (OAuth device flow op login.vtm.be, client `vtm-go-androidtv`), daarna enkel het
  refresh token (roteert bij elke vernieuwing). Catalogus: geen A–Z of genres meer, enkel thematische rijen per
  storefront (`main`, `series`, `films`, `docu`, `kids`); de plugin leidt `thema-*` af uit de rijtitel voor de
  mapping in categories.json. Details via `detail3` (seizoenen met `selectedSeasonIndex`), streams via
  `play-config` (DASH, Widevine via DRMtoday met JSON-licentie, dus `acquireLicense`).
  Enkel gratis aanbod: tegels en details met `premiumProductLogo` (VTM GO+, Streamz, Cinema) en afleveringen met
  een `UPSELL`-badge vallen weg; `details()` haalt daarom elk seizoen op (2 min gecachet) en laat lege seizoenen weg.
  Mijn lijst komt uit de rij `MY_LIST` van de homepage (/my-list heeft geen `premiumProductLogo`).
  Kijk verder: rij `CONTINUE_WATCHING` (enkel een percentage; duur en titel uit het seizoen), hervatten via
  `playerPositionSeconds` van `/play/{id}`, voortgang `PUT /userData/playerPosition/{id}` met `{position, duration}`
  en verwijderen `DELETE` op hetzelfde pad (zoals vtmgo.be, de Kodi-add-on doet dit niet). De API weigert oude
  app-versies (HTTP 426): `x-app-version`/User-Agent in `VtmGoAuth.API_HEADERS` bijwerken. Afgeleid van de fork
  [frankdpGH/plugin.video.vtm.go](https://github.com/frankdpGH/plugin.video.vtm.go) (het origineel staat stil).
- **Focus & WTV** – enkel de twee livestreams, zonder login: de HLS-URL komt uit de embed-speler
  van focus-wtv.be/focus-live en /wtv-live, met een vaste URL als terugval.

## Login en sessies

- **Op het toestel**: gebruikersnaam en wachtwoord staan versleuteld in `SecureStore("credentials")`, de tokens
  per zender in `SecureStore("tokens")` (AES-GCM, sleutel in de Android Keystore). Enkel "Uitloggen" wist ze.
- **Volgorde** bij een verlopen token: refresh token (VRT `sso/refresh`, Play Cognito `REFRESH_TOKEN`) →
  stil opnieuw inloggen met de bewaarde credentials. De app roept zelf nooit `login()` aan buiten Instellingen;
  `isLoggedIn()` doet het vernieuwen.
- **Tijdelijke fouten** (geen netwerk, 5xx, 429/TooManyRequests) laten het refresh token staan; `isLoggedIn()`
  gooit dan `ProviderException(NETWORK)` en Instellingen toont "Tijdelijk niet bereikbaar". Enkel een
  geweigerd refresh token wordt gewist.
- **`LoginGuard`** (`plugin-shared/`, als bron in elke plugin gecompileerd met een eigen package) beschermt het
  account: na throttling of een onverwacht antwoord een oplopende pauze (15 min → 1 u → 4 u); geweigerde
  credentials worden niet automatisch opnieuw geprobeerd tot je in Instellingen opnieuw inlogt.
  Netwerkfouten tellen niet mee. Gedeelde plugin-code gaat bewust niet in provider-api: dat zou
  `PROVIDER_API_VERSION` en een app-release vragen.

## Categorieën en volgorde

`app/src/main/assets/categories.json` deelt alles in categorieën in (startscherm en Zoeken):

1. `titles` – vaste titels (bv. Thuis → Fictie), wint altijd;
2. `providers.<id>` – native categorie van de zender → eigen categorieën;
3. `keywords` – trefwoorden in titel en omschrijving (aanvullend);
4. `rules` – opkuis (true crime niet ook in crime-fictie, kids niet in volwassen rijen, …);
5. niets gevonden → "Meer om te ontdekken".

`liveOrder` bepaalt de volgorde op de pagina Live tv (op zendernaam, populairste eerst; onbekende
zenders achteraan). Dezelfde titel bij twee zenders wordt samengevoegd; op het detailscherm kies je
waar je kijkt.

## Kijkvoortgang

Voor platformen met `syncsProgress` is het platform de bron van waarheid ("Verder kijken", bekeken
afleveringen). Lokale voortgang die recenter is dan 6 uur gaat voor, zodat wat je net in Zapper keek
meteen klopt, ook als het platform nog achterloopt. Zie `app/.../data/ProgressSync.kt`.

De volgende aflevering op de detailpagina komt uit `pickNextUp()` (`ui/detail/DetailViewModel.kt`,
getest in `NextUpTest`): recente lokale voortgang → hint uit "Verder kijken" van het platform, maar enkel
als die niet vóór de verst bekeken aflevering ligt → hervatten of de aflevering na de verst bekeken →
`FINISHED` als alles bekeken is. Bij `FINISHED` start "Opnieuw bekijken" bij aflevering 1 en gaat de focus
naar de laatst bekeken aflevering in plaats van naar de afspeelknop.

## Kijkgedrag en voorstellen

Alles gebeurt lokaal, zonder AI of externe dienst. Wissen: Instellingen → Kijkgeschiedenis wissen.

- **Live onthouden** – `PlayerActivity.recordLive()` telt elke 10 s dat het beeld loopt op bij het programma uit
  `LiveGuide` (bij uitgesteld kijken: het programma dat je dan ziet) in de tabel `live_watch`. Telt mee vanaf 5 min per uitzending, zapbeurten
  opgeteld; korter kijken wordt na een dag gewist, de rest na 180 dagen. Miniaturen tellen niet.
- **Koppelen** – `LiveMatcher`: programma-id, anders exact dezelfde genormaliseerde titel; bij twijfel niets.
- **Wat staat klaar** – `LiveHistory.refreshFollowUps()` zoekt de uitgezonden aflevering (nummer, anders titel).
  Uitgekeken (gestopt in de laatste 10 % en minstens de helft gezien) → volgende, anders dezelfde. De uitgekeken
  aflevering krijgt lokaal "bekeken" (niet bij het platform), zodat de programmapagina meteen juist staat. Elke 3 u
  opnieuw, want een aflevering komt vaak later online. Nieuws komt niet in Verder kijken.
- **Voorstellen** – `Recommender`: smaak = live + on demand + de lijsten van de platformen, met een halfwaardetijd van
  30 dagen. Score op categorie, zeldzame woorden in titel/omschrijving en zender; afgewisseld per categorie en reden.
- **Onlangs op tv** – `AiredLog` onthoudt uit de tv-gids wat tussen 18 en 23 u begint (tabel `aired`, 30 dagen) en
  `Recommender` geeft dat een klein duwtje dat per week halveert, enkel binnen je smaak; nieuws en weer niet. De gidsen
  kijken maar enkele uren vooruit: `MaintenanceWorker` haalt ze daarom ook om de 3 u op.
- **Volgorde van Mijn lijst** – `MyListStatus` kijkt per titel om de 6 u (of na het kijken) de afleveringen na (tabel
  `list_status`): recentste van nieuwe aflevering, toegevoegd of bekeken eerst; uitgekeken (`pickNextUp` = `FINISHED`)
  achteraan en niet op het startscherm, tot er iets nieuws is. De datum komt uit `Episode.publishedAtMillis`: Play
  `dates.publishDate`, VRT het artikel-id in `trackingData` (aanmaakmoment in ms). VTM GO geeft niets: daar telt een
  andere laatste aflevering dan vorige keer als nieuw; tot dan geldt de titel als 180 dagen oud.
- **Startscherm** (`HomeViewModel`): uitgelicht voorstel → Verder kijken → Nu live voor jou → Voor jou → Mijn lijst →
  Moet je nu zien → 3 meest bekeken categorieën. Het uitgelichte voorstel ligt 5 s na het openen vast, zodat het
  niet wisselt terwijl je op OK drukt.

**Livebeeld op kaarten** (`ui/components/LivePreview.kt`): één ExoPlayer, enkel op de kaart met de focus, na 1 s, zonder
geluid, max. 540p en 2 min; losgelaten zodra het scherm niet meer vooraan staat. SurfaceView, omdat beveiligde streams
niet in een TextureView mogen. Niet op tablets (geen focus). De speler en dit beeld delen `StreamPlayback`.

**Tv-gids tijdens live** (`player/LiveGuideOverlay.kt`): Compose over de speler; zolang `guideOpen` gaan de toetsen naar
de gids. Zappen start een nieuwe `PlayerActivity`. Live start op de live-rand (`C.TIME_UNSET`); positie 0 is het begin
van de terugkijkbuffer.

## Aanraking (tablet)

tv-material 1.0.0 (`Card`, `Surface`, `Button`) reageert enkel op de OK-toets, niet op aanraking.
`ui/components/Touch.kt` voegt `Modifier.touchClickable` toe (tik + lang indrukken) en eigen `Button`/
`OutlinedButton`-wrappers met dezelfde naam: gebruik in schermen altijd die uit `ui.components`, niet
`androidx.tv.material3.Button`. Nieuwe klikbare tv-material-elementen krijgen `touchClickable` mee.
`isTouchDevice()` (FEATURE_TOUCHSCREEN en geen leanback: ook de TV-emulator en sommige boxen melden een touchscreen) wisselt hints ("☰ menu" i.p.v. "◀ menu").
`IdleController.handleTouch` laat aanraking meetellen als activiteit en sluit de screensaver met een tik.
Enkel op touch-toestellen: `TouchBackButton` linksboven op elk scherm behalve home (in `AppNav`, niet focusbaar);
het hoofdbeeld van het startscherm is het eerste lijstitem en scrolt mee weg; de player krijgt een balk met ← en
titel (zichtbaar met de bediening), ⟲10/10⟳-knoppen en grotere middenknoppen. Loginvelden: Enter/IME-actie
Next → wachtwoord, Done → inloggen (ook via een fysiek toetsenbord).

Edge-to-edge (verplicht vanaf targetSdk 35/36): beide activities roepen `enableEdgeToEdge()` aan (transparante balken,
lichte iconen). `MainActivity` legt `WindowInsets.safeDrawing` als padding rond de hele UI, zodat niets onder de
statusbalk of de Samsung-taakbalk valt. `PlayerActivity` verbergt de systeembalken met `WindowInsetsControllerCompat`
(`BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE`; opnieuw in `onResume`/`onWindowFocusChanged`) en houdt enkel een
camera-uitsparing vrij. `windowFullscreen` in het thema is weg (verouderd, verbergt de navigatiebalk niet).

## Veiligheid

- `plugins/index.json` is ECDSA-P256-gesigneerd; elke plugin-jar heeft een sha256 in die index.
- De app controleert de handtekening met de publieke sleutel uit de build (`PLUGIN_PUBLIC_KEY`).
- Een plugin-update die de self-test niet haalt, wordt automatisch teruggedraaid.
- Tokens en credentials worden nooit gelogd; credentials staan versleuteld op het toestel.

## Distributie

- Dist-site: branch `gh-pages` van dit repo via GitHub Pages, <https://verdonck-it.github.io/zapper/>
  (standaardwaarde van `zapperUpdateBaseUrl`).
  - `plugins/index.json`, `plugins/index.json.sig`, `plugins/<id>/<id>-<build>.jar`
  - `app/app.json`, `app/zapper-<versionCode>.apk`
- Paden in `index.json` en `app.json` zijn relatief aan de root van de site.
- Een release-APK staat ook als bijlage bij de GitHub-release (voor de eerste installatie).

## CI/CD

| Workflow | Wanneer | Wat |
|---|---|---|
| `ci.yml` | push naar `main`, pull requests | unit tests + debug-APK |
| `plugins.yml` | wijziging in `plugins/`, `provider-api/`, `tools/publish/` of handmatig | bouwen, testen, DEX (d8), signeren, publiceren naar `gh-pages` |
| `app-release.yml` | tag `v*` of handmatig | release-APK signeren, publiceren voor auto-update, GitHub-release |
| `nightly-health.yml` | elke nacht, enkel met `HEALTH_RUNNER=true` | contracttests op een runner thuis; faalt er één, dan HAR-opname + fix-agent |
| `upstream-watch.yml` | dagelijks | nieuwe commits in de Kodi-add-ons → agent beoordeelt en port (met `ANTHROPIC_API_KEY`) |

Zonder de nodige secrets falen de workflows niet: ze bouwen en testen, en melden wat ontbreekt.

### Eenmalige setup

1. **Signeersleutel voor plugins**
   ```bash
   pip install cryptography
   python tools/signing/keygen.py
   ```
   - inhoud van `plugin-signing-key.pem` → secret `PLUGIN_SIGNING_KEY` (daarna veilig bewaren, niet in de repo laten staan);
   - publieke sleutel → variable of secret `ZAPPER_PLUGIN_PUBLIC_KEY`, en lokaal in `~/.gradle/gradle.properties` als `zapperPluginPublicKey=…`.

2. **App-signeersleutel** (altijd dezelfde, anders weigert Android updates)
   ```bash
   keytool -genkeypair -v -keystore zapper.jks -alias zapper -keyalg RSA -keysize 4096 -validity 10000
   ```
   Secrets zetten vanuit een bestaande Android `key.properties`:
   ```bash
   bash tools/signing/set-release-secrets.sh /pad/naar/key.properties
   ```
   Dat zet `ZAPPER_KEYSTORE_B64`, `ZAPPER_KEYSTORE_PASSWORD`, `ZAPPER_KEY_ALIAS` en `ZAPPER_KEY_PASSWORD`
   (via stdin, niets in de commandoregel of op schijf). Een release start met een tag:
   `git tag -a v0.2.0 -m "…" && git push origin v0.2.0`.

3. **Andere dist-host** (optioneel): variables `DIST_REPO`, `ZAPPER_UPDATE_BASE_URL` en secret
   `DIST_TOKEN` (fine-grained PAT met *Contents: write*).

4. **Self-hosted runner thuis** (optioneel, voor de nachtelijke check; Belgisch IP, geen datacenter-IP)
   - Repo → Settings → Actions → Runners → *New self-hosted runner*, label `zapper-be`.
   - Variable `HEALTH_RUNNER=true`.
   - Java 17 en Node 22; optioneel Google Chrome + variable `CHROME_CHANNEL=chrome`.
   - Secrets: `VRTMAX_USERNAME`, `VRTMAX_PASSWORD`, `PLAY_USERNAME`, `PLAY_PASSWORD`, `ANTHROPIC_API_KEY`.
   - De fix-agent kan op die runner de zender-credentials zien (nodig om de test te draaien).

## Ontwikkelen

- Open de map in Android Studio en draai de `debug`-variant op een TV of TV-emulator. In debug
  worden alle plugins rechtstreeks van het classpath geladen (`DEV_PLUGINS` in `app/build.gradle.kts`),
  zonder DEX of download.
- `local.properties` met `sdk.dir` is nodig (niet in git). Gradle haalt zelf een JDK 17 binnen
  (foojay-resolver) als er lokaal geen is.

### Testen

```bash
./gradlew test                       # unit tests; contracttests zonder credentials worden overgeslagen
./gradlew :app:assembleDebug         # debug-APK

# Live tegen een platform (rapport in plugins/<id>/build/health/<id>.json):
VRTMAX_USERNAME=… VRTMAX_PASSWORD=… ./gradlew :plugins:vrtmax:test
PLAY_USERNAME=… PLAY_PASSWORD=… ./gradlew :plugins:play:test
./gradlew :plugins:focuswtv:test     # geen login nodig; in CI enkel met LIVE_TESTS=1
```

Contracttests loggen in zoals de app, zodat herhaald testen het account niet blokkeert:

- Credentials uit de env-variabelen, of anders uit `~/.zapper/testkit/credentials.properties`
  (`VRTMAX_USERNAME=…`, `VRTMAX_PASSWORD=…`, `PLAY_USERNAME=…`, …). Staat dat bestand er, dan draaien
  de contracttests ook mee met `./gradlew test`.
- Tokens en login-pauze per zender in `~/.zapper/testkit/<zender>.properties`: meestal volstaat het
  refresh token, enkel als dat niet meer werkt logt de plugin met het wachtwoord in. Ander pad via
  `ZAPPER_TESTKIT_DIR`. Beide bestanden staan buiten de repo; nooit committen of delen.
- De test roept nooit zelf `login()` aan. Is inloggen tijdelijk onmogelijk (netwerk, throttling, pauze),
  dan wordt hij overgeslagen zonder rapport. Werd de login geweigerd, dan start de nachtelijke check
  geen HAR-opname of fix-agent (die zouden opnieuw inloggen).

Login met code (VTM GO) heeft geen credentials: log eenmalig in met
`ZAPPER_DEVICE_LOGIN=1 ./gradlew :plugins:vtmgo:test --tests '*ContractTest*'`. De test toont de code in de console;
bevestig ze op login.vtm.be/androidtv. Daarna staan de tokens in `~/.zapper/testkit/vtmgo.properties`. Zolang dat nooit
gebeurde, wordt de test overgeslagen; is de sessie later kwijt, dan faalt hij met "niet ingelogd" (zonder fix-agent).
Voor de nachtelijke check: één keer zo inloggen op de runner thuis.

## Een zender toevoegen

1. `plugins/<id>/` kopiëren van een bestaande plugin, `zapper-plugin.properties` aanpassen.
2. `include(":plugins:<id>")` in `settings.gradle.kts`, `debugImplementation` en de entry class in `DEV_PLUGINS` (`app/build.gradle.kts`).
3. Native categorieën mappen in `categories.json` onder `providers.<id>`; live-zenders in `liveOrder`.
4. Regel in de matrix van `nightly-health.yml`, secrets `<ID>_USERNAME/_PASSWORD`, een flow in
   `tools/har-capture/capture.mjs` en de upstream-repo in `.github/agent/upstream.json`.
5. Eigen licentieformaat? `DrmInfo(handledByProvider = true)` en `acquireLicense()` implementeren.
6. Kijkvoortgang, Mijn lijst of verwijderen uit "Verder kijken"? De vlaggen in `ProviderInfo` zetten
   en de bijbehorende methodes implementeren.
7. Live-zenders met een gids? `tvGuide()` implementeren, met `channelItemId` = het id van de zender in de catalogus.

## Bekende beperkingen

- Het Widevine-niveau van de TV (L1/L3) bepaalt de maximale kwaliteit.
- Nog niet gebouwd: programma's op aanvraag en tv-gids van Focus & WTV,
  automatisch de volgende aflevering na het einde.
- De Play-plugin is enkel voor de publieke delen live getest; login, streams en voortgang
  vragen een account.
