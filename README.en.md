[![Latest Version](https://img.shields.io/github/v/release/bronenosez1337/echo-yandex-music-extension?color=fed42b)](https://github.com/bronenosez1337/echo-yandex-music-extension/releases/latest)
# Yandex Music for Echo

[Русский](README.md) · **English**

An unofficial extension for [Echo](https://github.com/brahmkshatriya/echo) and [Gladix](https://github.com/rschwertley/gladix): music, My Wave, recommendations, and your Yandex Music library.

## Install and sign in

1. Enter `ymext` in the extension installer's link field. Or download the `.eapk` from [Releases](https://github.com/bronenosez1337/echo-yandex-music-extension/releases) and choose **Install from file**.
2. Open the Yandex Music extension and sign in through the built-in login window (WebView) or paste an [OAuth token](https://ym.marshal.dev/token/).

You can update the extension directly from the app.

## Where to find things

- **Home:** start **My Wave** or pick a station under **Suggested waves**. Use **Wave settings** to choose a mood, activity, language, and track variety. You can also start a Wave from the menu of a track, album, artist, or playlist. If a Wave session expires, the extension tries to continue it automatically. Tracks may repeat.
- **Search:** before searching, browse picks in **Explore** or open **Podcasts** or **Music Videos**.
- **Library:** likes, saved albums and playlists, and followed artists sync with Yandex Music. To download all liked tracks, open **My Playlists → Liked Tracks** and choose **Download** from the playlist menu (requires echoDown).

You can like tracks and view **Liked Tracks** after signing in without Yandex Plus. Yandex Music determines playback, FLAC, and lyrics availability.

## Extension settings

- **Appearance:** **Shelf type** switches between a grid and a horizontal list on Home, in Wave settings, and in Search Explore. Refresh the screen after changing it. This section also lets you disable background video shots.
- **FckCensor:** **FckCensor alternative audio** adds an alternate playback source, while **Download via FckCensor** prefers it for downloads. Both options are off by default.

## Acknowledgments

[MarshalX / yandex-music-api](https://github.com/MarshalX/yandex-music-api) for the API documentation, and [Hazzz895 / FckCensorData](https://github.com/Hazzz895/FckCensorData) for the alternative audio catalog.
