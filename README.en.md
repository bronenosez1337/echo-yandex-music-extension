# Yandex Music for Echo

[Русский](README.md) · **English**

An unofficial extension for [Echo](https://github.com/brahmkshatriya/echo) with music search, personalized mixes, charts, and playback.

## Getting started

1. Download the extension APK from [Releases](https://github.com/bronenosez1337/echo-yandex-music-extension/releases) and install it on Android.
2. Open Yandex Music in Echo’s extension list and sign in with your account’s OAuth token. Do not share your token.

## What depends on Yandex Plus

- **With Plus**, you can like tracks and browse the **Liked Tracks** tab.
- **Without Plus**, the like button is hidden, and **Liked Tracks** explains that a subscription is required. If your subscription status is unknown, the extension does not hide these features in advance.
- The extension does not gate search, charts, mixes, artist pages, albums, playlists, or the other library tabs on Plus. Yandex Music determines content and playback availability. FLAC appears in the quality selector only when the service returns a compatible stream for that track.

A failed like-status check does not prevent the track from loading.

## Acknowledgments

Thanks to [yandex-music-api contributors](https://github.com/MarshalX/yandex-music-api) for documenting the Yandex Music API and providing usage examples.
