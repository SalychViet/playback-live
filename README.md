# Playback Live

Android app for live performance with backing tracks (stems) through a USB audio interface:
scenes and tracks like Ableton Session View, a stage screen with a waveform, bar-quantized jumps,
locators and pause, a metronome with count-in, CUE to headphones, tempo/pitch warping and Ableton Link.

Android-приложение для живых выступлений под фонограмму (стемы) через USB-звуковую карту:
сцены и треки как в Ableton Session View, экран STAGE с волной, переходы и пауза по тактам,
локаторы, метроном с отсчётом, CUE в наушники, варпинг темпа и тональности, Ableton Link.

© 2026 Salavat (SALYCH MUSIC). License: GPL-3.0-or-later (see `LICENSE`, `THIRD_PARTY_NOTICES.md`).

## Build / Сборка

```
./gradlew assembleFullDebug    # Playback Live
./gradlew assembleTrialDebug   # Playback Live TRY (up to 5 songs)
```

Requires Android SDK 35 and NDK 28.2. Android 10+ (minSdk 29).

## Tested hardware / Проверенные карты

- Native Instruments Traktor Audio 2 MK2 — mode «Прямой USB» (direct USB): master 1-2, headphones 3-4
  (Cue Mix knob fully back).

Async USB cards with a feedback endpoint (Focusrite, Behringer UMC, MOTU, Audient) are not yet supported
in direct USB mode; use the normal Android mode. The «Отчёт о карте» (card report) button in Settings
collects everything needed to add support for a card.
