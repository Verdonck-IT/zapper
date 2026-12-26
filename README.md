# Zapper

Eén Android TV-app voor de Vlaamse streamingplatformen, met een Netflix-achtige interface.
VRT MAX, VTM GO, Play en de live-zenders van Focus en WTV staan samen in één app: door elkaar in gedeelde rijen
(Fictie, Crime & thriller, Humor, Docu, …), met één "Verder kijken" en één "Mijn lijst" voor alle zenders.

![Startscherm](docs/screenshots/startscherm.jpg)

> Persoonlijk project, niet gelinkt aan VRT, DPG Media, Play Media of Focus & WTV. Je kijkt met je eigen
> (gratis) accounts; DRM wordt niet omzeild.

## Wat kan Zapper?

- **Een startscherm dat jou volgt** – bovenaan een voorstel met de reden erbij, daaronder wat je aan het kijken
  bent, wat er nu live is, en programma's die lijken op wat je keek. Enkel de drie categorieën die je het meest
  kijkt krijgen een eigen rij; de rest vind je via "Alle categorieën".
- **Van live naar on demand** – kijk je minstens 5 minuten live naar een programma, dan onthoudt Zapper dat en
  staat de volgende aflevering klaar in Verder kijken (of dezelfde, als je vroeger stopte). Die geschiedenis
  blijft op je toestel; wissen kan in Instellingen.
- **Verder kijken zoals op de website** – Zapper volgt wat VRT MAX en Play zelf bijhouden en meldt
  je voortgang terug. Begin je op je gsm, dan kijk je verder op de TV, en omgekeerd.
- **De volgende aflevering staat klaar** – open een reeks en Zapper selecteert het juiste seizoen en
  de aflevering waar je zat. Bekeken afleveringen en seizoenen zijn gemarkeerd. Een oude, half bekeken
  aflevering haalt je niet terug als je al verder bent; heb je alles gezien, dan staat er "Alles bekeken"
  en begint Zapper niet per ongeluk opnieuw bij aflevering 1.
- **Mijn lijst** – bewaar programma's; de lijst is dezelfde als in de app of op de website van de zender. Wat iets
  nieuws heeft staat vooraan, lang afgelopen reeksen verder naar achter en wat je uitgekeken hebt helemaal achteraan.
- **Live tv** – alle live-zenders op één pagina, de populairste eerst, met wat er nu speelt, bewegend beeld op
  de kaart waar je op staat, een tv-gids tijdens het kijken en een knop "Naar live" als je achterloopt.
- **Zoeken en bladeren** – door de volledige catalogus A–Z of per categorie.
- **Gemaakt voor de afstandsbediening** – spoelen met de pijltjes, ondertitels met één knop.
- **Ook op een tablet** – alles is aan te tikken; ☰ rechtsboven opent het menu.
- **Werkt zichzelf bij** – de app en de zenders worden automatisch bijgewerkt.

## Zenders

| Zender | Inhoud | Account |
|---|---|---|
| VRT MAX | programma's, films, live: VRT 1, VRT Canvas, Ketnet, Sporza, VRT NWS | gratis VRT-profiel |
| VTM GO | programma's, films, live: VTM, VTM 2, VTM 3, VTM 4, VTM GOLD, … | gratis VTM GO-account (login met code) |
| Play | programma's, films, live: Play, Play Fictie, Play Crime, Play Reality, Play Actie, Nostalgie | gratis Play-account |
| Focus & WTV | live: Focus, WTV | geen login nodig |

Play Kinepolis (huur- en koopfilms) zit er niet in. Van VTM GO toont Zapper enkel het gratis aanbod:
programma's, seizoenen en afleveringen van VTM GO+, Streamz en VTM GO Cinema (huren) zie je niet.
"Kijk verder" en je kijkpositie lopen gelijk met de VTM GO-app en vtmgo.be.

## In beeld

| | |
|---|---|
| ![Programma](docs/screenshots/programma.jpg) **Programma** – verder kijken waar je zat, bekeken seizoenen en afleveringen. | ![Afleveringen](docs/screenshots/afleveringen.jpg) **Afleveringen** – "Volgende" en "✓ Bekeken" in één oogopslag. |
| ![Aflevering](docs/screenshots/aflevering.jpg) **Aflevering** – eerst info, dan afspelen. | ![Menu](docs/screenshots/menu.jpg) **Menu** – Home, Zoeken, Mijn lijst, Live tv en Instellingen. |
| ![Zoeken](docs/screenshots/zoeken.jpg) **Zoeken** – alles A–Z, of filter op categorie. | ![Live tv](docs/screenshots/live-tv.jpg) **Live tv** – alle zenders, populairste eerst. |
| ![Live kijken](docs/screenshots/player-live.jpg) **Live kijken** – "● LIVE", of "Naar live" als je achterloopt. | ![Tv-gids](docs/screenshots/gids.jpg) **Tv-gids** – ▲ tijdens live kijken; OK zapt. |
| ![Nu live](docs/screenshots/nu-live.jpg) **Nu live voor jou** – bewegend beeld op de kaart waar je op staat. | |

## Installeren op je TV

Zapper staat niet in de Play Store; je installeert de app één keer zelf ("sideloaden").

**Met de app Downloader** (makkelijkst):

1. Installeer *Downloader* (AFTVnews) uit de Play Store op je TV.
2. Sta in de TV-instellingen *Apps van onbekende bronnen* toe voor Downloader.
3. Open in Downloader de link naar `app-release.apk` van de
   [laatste release](https://github.com/Verdonck-IT/zapper/releases/latest) en installeer.

**Met een computer** (adb):

```bash
adb connect <ip-van-je-tv>:5555
adb install app-release.apk
```

Sta daarna *onbekende bronnen* toe voor Zapper zelf; zo kan de app zichzelf bijwerken.

Zenders worden apart van de app bijgewerkt. Vraagt een nieuwe versie van een zender een nieuwere app,
dan staat er bovenaan het startscherm **App-update verplicht**; in Instellingen zie je welke zenders
het vragen en installeer je de nieuwe versie met één knop. Tot dan blijven die zenders op hun laatste
werkende versie.

### Eerste keer

1. Open Zapper, druk ◀ en kies **Instellingen**.
2. Log in bij VRT MAX en Play met je eigen account. Focus & WTV heeft geen login nodig.
   VTM GO werkt met een code, zoals de eigen TV-app: kies **Inloggen met code**, ga op je gsm of computer
   naar **login.vtm.be/androidtv** en geef de code in die op de TV staat.
3. Kies **Catalogus nu syncen**, of wacht even: de catalogus wordt automatisch opgebouwd.

## Bediening

| Waar | Toets | Wat |
|---|---|---|
| Startscherm | ◀ op de linkerrand, of **terug** bovenaan | menu openen |
| Startscherm, zoeken, lijsten | **terug** | eerst naar boven, dan terug; de app sluit nooit vanzelf |
| Programma, aflevering | **terug** | meteen terug naar het vorige scherm |
| Verder kijken | **OK ingedrukt houden** | naar het programma, of verwijderen uit Verder kijken |
| Live kijken | ▲ | tv-gids: per zender nu, straks en daarna; **OK** zapt, **terug** sluit |
| Player | ◀ / ▶ | 10 seconden spoelen; ingedrukt houden gaat sneller (30 s, 60 s) |
| Player | **OK** | pauze / verder |
| Player | ▼ | naar de ondertitelknop (CC); ◀ daarnaast: **Naar live** |
| Player | **CC-toets** | ondertitels aan/uit (wordt onthouden) |

Op een tablet tik je gewoon, zoals in de Netflix-app: **☰ menu** rechtsboven opent het menu (tik ernaast om het
te sluiten), elk ander scherm heeft linksboven een **←**, en lang indrukken op een kaart in Verder kijken opent de opties.
Video speelt volledig scherm (veeg vanaf de rand om de Android-balken even te tonen); een tik toont de bediening: **←**, de titel en bij live de knop **Gids** bovenaan, **⟲10 ▶ 10⟳** in het midden.
In het loginformulier gaat **Enter** naar het volgende veld en logt Enter in het wachtwoordveld in.

Gebruik je Zapper een tijdje niet, dan verschijnt een donkere, OLED-veilige screensaver
(na 5 minuten, of na 3 minuten met een gepauzeerde video). Daarna neemt de slaapstand van je TV het over.
Tijdens het afspelen gebeurt dat nooit.

## Goed om te weten

- De beeldkwaliteit hangt af van je TV (Widevine L1 of L3).
- Sommige inhoud is enkel beschikbaar in België.
- Problemen of ideeën? Maak een [issue](https://github.com/Verdonck-IT/zapper/issues).

## Voor ontwikkelaars

Architectuur, plugins, de build- en publicatiestraat en hoe je een zender toevoegt:
zie [docs/TECHNISCH.md](docs/TECHNISCH.md).
