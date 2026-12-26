# Startscherm op basis van kijkgedrag – ontwerp

Goedgekeurd door de gebruiker op 26/12/2026 (aanpak + "categorieën op basis van kijkgedrag").

## Waarom
Live en on demand kijken samen onthouden, zodat de app volgende afleveringen en voorstellen toont en de stap van
lineair naar on demand vanzelf kleiner wordt. Het startscherm draait daarrond, met minder categorieën.

## Wat
Volgorde startscherm: uitgelicht voorstel met reden → Verder kijken (+ live geziene programma's) → Nu live voor jou →
Voor jou → Mijn lijst → Moet je nu zien → 3 meest bekeken categorieën → "Alle categorieën" (opent Zoeken).

- Live telt vanaf 5 min hetzelfde programma (som, ook na zappen). Miniaturen tellen nooit.
- Live → on demand: programma-id van het platform, anders exacte (genormaliseerde) titel. Eigen zender eerst; op een
  andere zender enkel één reeks met die titel. Meerdere kandidaten = niet koppelen.
- Live uitgekeken (gestopt in de laatste 10 % of erna, en minstens de helft gezien) → volgende aflevering; vroeger gestopt → dezelfde aflevering, als
  die on demand staat. Aflevering onbekend → het programma. Geen volgende aflevering → niets tonen, later opnieuw zoeken.
- Nieuws komt niet in Verder kijken.
- Nu live voor jou: wat je volgt, dan zenders die je vaak kijkt, dan populariteit.
- Voor jou: categorie + woorden uit titel/omschrijving + zender, gewogen naar recentheid. Zonder wat je al keek of in
  Mijn lijst staat. Kids enkel als je kids kijkt.
- Livebeeld op de kaart met focus: na 1 s, zonder geluid, max. 2 min, enkel op toestellen zonder touchscreen. Mislukt →
  foto blijft staan. Uit te zetten in Instellingen.
- Tv-gids tijdens live kijken (gevraagd op 26/12/2026): ▲ (tablet: knop "Gids") toont over het doorlopende beeld per
  zender nu, straks en daarna. OK zapt, terug (of OK op de zender waar je al naar kijkt) sluit. Zenders zonder gids staan erbij zonder programma.
- Geschiedenis enkel op het toestel, te wissen in Instellingen. Eén geschiedenis per toestel, geen profielen.

## Aanpakken
1. **Plugins leveren de tv-gids (`tvGuide()`, provider-api v6), app doet de rest – gekozen.** Gebruikt de bestaande
   sessie van elke zender; vraagt één app-release samen met alle plugins.
2. Externe tv-gids in de app: één bron, maar titels wijken af en een extra afhankelijkheid.
3. "Nu: …" uit de omschrijving van de catalogus lezen: geen API-wijziging, maar 12 u oud en zonder uren.

## Bronnen (26/12/2026 gecontroleerd)
- VRT: GraphQL `ElectronicProgramGuidePage.current.tile` op `/vrtmax/tv-gids/{vrt1,vrt-canvas,ketnet}/`; schermafdruk van
  de livestream op screenshots.vrt.be (max. 2 min oud), ook voor Sporza.
- Play: `epgPrograms` in `/tv/v1/liveStreams`. VTM GO: `broadcasts` in `/live`. Focus/WTV: geen gids.
