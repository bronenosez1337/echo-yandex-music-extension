[![Latest Version](https://img.shields.io/github/v/release/bronenosez1337/echo-yandex-music-extension?color=fed42b)](https://github.com/bronenosez1337/echo-yandex-music-extension/releases/latest)
# Yandex Music for Echo

[Русский](README.md) · **English**

An unofficial extension for [Echo](https://github.com/brahmkshatriya/echo) with music search, personalized picks, charts, and playback.

## Getting started

1. Download the extension's `.eapk` from [Releases](https://github.com/bronenosez1337/echo-yandex-music-extension/releases) and install it using the **Install from file** option in Echo or Gladix.
2. Open Yandex Music in Echo's extension list and sign in to your Yandex account using one of these methods:
   - **Manual sign-in with an OAuth token** — [How to get a token](https://ym.marshal.dev/token/).
   - **WebView** — sign in through the built-in login window.
   - ~~**WebView (Device Flow)** — sign in using a browser on another device and enter the code shown by the app to obtain a token. **Removed because it was less convenient.**~~
3. You can update the extension directly from the app.

After sign-in, Echo shows your Yandex ID profile photo if you have one and your token grants access to it. Missing photos do not prevent sign-in.

## FckCensor alternative audio

Enable **FckCensor alternative audio** under **FckCensor** in the extension settings (off by default) to add a separate GitHub audio server for tracks listed in [FckCensorData](https://github.com/Hazzz895/FckCensorData). Track metadata and original Yandex Music servers are unchanged. Echo picks FckCensor in Highest quality mode when available; in other modes you can select it manually. The setting takes effect the next time a track is loaded and does not affect downloads. If GitHub returns an empty file or fails the pre-playback check, the extension falls back to an original Yandex Music stream. If playback fails after it starts, select an original server manually.

In the same category, the separate **Download via FckCensor** setting is off by default. When enabled, downloads use FckCensor if it has accessible audio for the track. If no alternative is listed or the availability check fails, the selected original Yandex Music stream is downloaded instead. This setting does not affect playback or add a server to the list. The extension does not switch sources mid-file if the transfer fails after the check.

My Playlists also includes Liked Tracks. This is a local view of your current likes, not a new playlist in Yandex Music. When Yandex Music provides cover art, Echo loads it over the network; the playlist remains available without it. To download the entire list, choose Download from the playlist menu in Echo (requires echoDown).

## My Wave

In the **For You** tab, tap **My Wave** to start the default station. Switch to the **Wave settings** tab on Home, where you can choose an activity, mood, language, and track variety, or open a recommended station. Check marks show the current selections, and you can reset them. Changes apply the next time you start My Wave without affecting the current queue. When you start My Wave again, the extension tries to begin with a track that has not played recently in that Wave. If all tracks in the first batch are familiar, it keeps the original order. During radio playback, the extension sends playback events to Yandex Music to improve recommendations. When available, **Suggested waves** on Home shows personalized stations with cover art. Tap one to start it. Under **Appearance → Shelf type** in the extension settings, choose a grid (the default) or a horizontal list. This applies to card sections on Home, in Wave settings, and when browsing Search. Refresh the page after changing the setting. If personalized playlists are available, they appear below My Wave in the **Playlists for You** section.

## Search

The extension UI (tabs, cards, settings, and the sign-in form) follows the active app locale: Russian for Russian locales, English for all others. Requests built by the shared API request builder send `Accept-Language` and ask for content in the same language where Yandex Music supports it. The extension does not translate track or album titles returned by the service.

Artist pages show an inline clips shelf below albums when Yandex Music provides clips. The Clips tab shows matching clips when Yandex Music returns them. Clip playback is experimental and depends on stream availability from the Yandex video player. Playback requires signing in to Yandex Music. Previews are not used in place of full clips.

Before you enter a query, the **Search** tab offers **Explore**, with picks from Yandex Music, **Podcasts**, and **Music Videos** («Клипы») with recommendations from Yandex Music. Explore includes genre radio stations and tag-based collections of playlists, albums, and artists. New releases, genre radio, and tag groups are shown as horizontal shelves with up to six cards; tap the arrow to open the full section. Smart playlists are on the home screen in the **For You** tab. While Home refreshes, the previous cards stay on screen until the new list arrives. If this section fails to refresh, the extension keeps the last loaded list for the current account and language. If the server returns an empty list, the section is hidden.

The Library includes a Liked Clips tab. It loads liked clips through Yandex Music collection sync and fetches missing clip details in batches, preserving the original list order. Liked Tracks appears as a list directly in the library. The extension loads metadata in batches of 50 and gives Echo the full queue for Play and Shuffle. Opening or refreshing the list fetches its current tracks and order, while recently loaded metadata is reused. Large collections may take longer to open the first time.

Use the Echo menu to save or remove albums and playlists owned by others. Your own playlists are already in My Playlists and do not need to be saved again. You can also follow and unfollow artists in Echo; followed artists appear in the Artists tab. Changes sync with Yandex Music.

When provided by Yandex Music, album details include the release date or year, labels, and description. The extension also passes track ISRCs to Echo.

Artist pages show popular tracks and albums. The section arrows open the full lists. The album list has a sort button and defaults to newest release year first, with albums of unknown year at the end.

Use **Share** in the menu of a track, album, artist, or shareable playlist to send a Yandex Music link.

Start a Wave based on a track, artist, album, or playlist from its menu.

## Availability

You only need to sign in to like tracks and view **Liked Tracks**; the extension does not require Yandex Plus for these features. Yandex Music determines which content is available and can be played. FLAC is shown only when the service provides a compatible stream for the track.

Lyrics are available in the Echo player after you sign in, if Yandex Music provides them for the track and your account.

If Yandex Music provides a video shot for a track, Echo can display it as a muted background. To hide these videos, turn on **Disable video shots** under **Appearance** in the extension settings (off by default). The change takes effect the next time a track or its background is loaded; a background that is already playing may remain until you switch tracks. This setting does not affect audio or standalone music videos.

## Acknowledgments

- Thanks to [MarshalX](https://github.com/MarshalX) and the [yandex-music-api](https://github.com/MarshalX/yandex-music-api) contributors for documenting the Yandex Music API and providing usage examples.
- Thanks to [Hazzz895](https://github.com/Hazzz895) and the [FckCensor](https://github.com/Hazzz895/FckCensor) contributors for the [FckCensorData](https://github.com/Hazzz895/FckCensorData) catalog.
