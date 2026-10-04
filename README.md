# LiDio

Deine Musik von deinem eigenen Server – mit dem Bedienkomfort von Apple Music, aber ohne Abo.
LiDio verbindet sich mit **Emby**, **Jellyfin** und **Navidrome**, gestaltet nach Apples Human Interface Guidelines –
und hat einen Winamp-Modus mit echten Winamp-2-Skins.

## Werte

- Keine Werbung, keine Käufe, keine Abos, keine Tracker.
- LiDio spricht nur mit deinem Server (und – nur wenn du es öffnest – mit dem Skin-Museum oder der Playlist-Suche).
- Zugangsdaten verschlüsselt auf dem Gerät (Android-Keystore).

## Lizenz

Freie Software unter der GNU General Public License, Version 3 (`LICENSE`). Schrift: Inter (SIL Open Font License 1.1).
Wiedergabe mit AndroidX Media3 (Apache 2.0).

Copyright (C) 2026 LiSoftware

## Bauen

    cd android && ./gradlew assembleRelease     # Tests: ./gradlew testDebugUnitTest
