# Startscherm op basis van kijkgedrag Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: superpowers:executing-plans. Uitvoering: native, in deze sessie.

**Goal:** Live en on demand kijkgedrag onthouden en het startscherm daarop bouwen.
**Architecture:** Plugins leveren `tvGuide()`; de app bewaart live kijken in Room, koppelt dat aan de catalogus en rekent
voorstellen lokaal uit in pure, geteste Kotlin.
**Tech Stack:** Kotlin, Compose for TV, Media3, Room. Geen nieuwe dependencies.
**Spec:** `docs/superpowers/specs/2026-12-26-kijkgedrag-startscherm-design.md`

## Review Focus
- Geen gids (offline, Focus/WTV): startscherm en Live tv blijven werken met zenderkaarten → test `LiveRankingTest`.
- Zelfde titel als film en reeks: niet koppelen → `LiveMatcherTest`.
- Lege geschiedenis: 3 standaardcategorieën, geen "Voor jou" → `RecommenderTest`.
- Zappen: twee keer 3 min zelfde programma telt samen; 3 + 3 min verschillende niet → id-test in `LiveHistoryTest`.
- Rij verandert terwijl de focus erop staat: geen crash → op de emulator.

## Taken
- [x] 1. `provider-api`: `LiveProgram`, `StreamingProvider.tvGuide()`, versie 6. VRT, Play, VTM GO + unit tests op JSON.
- [x] 2. `data/LiveGuide.kt` (gids in geheugen, 60 s), `data/LiveMatcher.kt`, `watch_history` (Room 4→5) + tests.
- [x] 3. `data/LiveHistory.kt`: tellen vanuit `PlayerActivity`, volgende aflevering zoeken + tests; hint op de detailpagina.
- [x] 4. `data/Recommender.kt`: smaak, top 3 categorieën, voorstellen met reden, live-volgorde + tests.
- [x] 5. `player/StreamPlayback.kt` (gedeelde Media3-opbouw) en `ui/components/LivePreview.kt`.
- [x] 5b. `player/LiveGuideOverlay.kt`: gids over de livestream, zappen.
- [x] 6. Startscherm, Live tv, Instellingen.
- [x] 7. Emulator: alle rijen, livebeeld, 5 min live kijken → Verder kijken, wissen, terug/focus. Docs en screenshots.
