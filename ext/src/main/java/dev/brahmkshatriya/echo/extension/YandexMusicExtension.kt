package dev.brahmkshatriya.echo.extension

import dev.brahmkshatriya.echo.common.clients.AlbumClient
import dev.brahmkshatriya.echo.common.clients.ArtistClient
import dev.brahmkshatriya.echo.common.clients.ExtensionClient
import dev.brahmkshatriya.echo.common.clients.HomeFeedClient
import dev.brahmkshatriya.echo.common.clients.LibraryFeedClient
import dev.brahmkshatriya.echo.common.clients.LikeClient
import dev.brahmkshatriya.echo.common.clients.LoginClient
import dev.brahmkshatriya.echo.common.clients.PlaylistClient
import dev.brahmkshatriya.echo.common.clients.QuickSearchClient
import dev.brahmkshatriya.echo.common.clients.RadioClient
import dev.brahmkshatriya.echo.common.clients.TrackClient
import dev.brahmkshatriya.echo.common.helpers.ContinuationCallback.Companion.await
import dev.brahmkshatriya.echo.common.helpers.Page
import dev.brahmkshatriya.echo.common.helpers.PagedData
import dev.brahmkshatriya.echo.common.models.Album
import dev.brahmkshatriya.echo.common.models.Artist
import dev.brahmkshatriya.echo.common.models.Playlist
import dev.brahmkshatriya.echo.common.models.Tab
import dev.brahmkshatriya.echo.common.models.EchoMediaItem
import dev.brahmkshatriya.echo.common.models.Feed
import dev.brahmkshatriya.echo.common.models.Feed.Companion.toFeed
import dev.brahmkshatriya.echo.common.models.ImageHolder.Companion.toImageHolder
import dev.brahmkshatriya.echo.common.models.Track
import dev.brahmkshatriya.echo.common.models.Radio
import dev.brahmkshatriya.echo.common.models.QuickSearchItem
import dev.brahmkshatriya.echo.common.models.Shelf
import dev.brahmkshatriya.echo.common.models.Streamable
import dev.brahmkshatriya.echo.common.models.User
import dev.brahmkshatriya.echo.common.settings.Setting
import dev.brahmkshatriya.echo.common.settings.Settings
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.FormBody
import okhttp3.OkHttpClient
import okhttp3.Request

class YandexMusicExtension : ExtensionClient, LoginClient.CustomInput, QuickSearchClient,
    TrackClient, HomeFeedClient, PlaylistClient, AlbumClient, ArtistClient, LibraryFeedClient, LikeClient, RadioClient {

///region LikeClient
    override suspend fun likeItem(item: EchoMediaItem, shouldLike: Boolean) {
        require(item is Track) { "Only tracks can be liked" }
        val action = if (shouldLike) "add-multiple" else "remove"
        val body = FormBody.Builder().add("track-ids", item.id).build()
        val request = likedTracksRequest(action).post(body).build()
        http.newCall(request).await().use { response ->
            check(response.isSuccessful) { "Yandex Music could not update liked tracks (HTTP ${response.code})" }
        }
    }

    override suspend fun isItemLiked(item: EchoMediaItem): Boolean {
        if (item !is Track || !item.isLikeable) return false
        val user = currentUser ?: return false
        if (hasPlus(user) == false) return false
        // Echo can query this while loading media. A failed read must not block playback.
        val rows = try {
            likedTrackRows(likedTracksRequest().build())
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (_: java.io.IOException) {
            return false
        } catch (_: kotlinx.serialization.SerializationException) {
            return false
        } catch (_: IllegalStateException) {
            return false
        }
        val trackId = item.id.substringBefore(':')
        return rows.any { row ->
            val entry = row as? JsonObject
            val id = entry?.text("id") ?: entry?.obj("track")?.text("id")
            id?.substringBefore(':') == trackId
        }
    }

    private fun likedTracksRequest(action: String? = null): Request.Builder {
        val user = currentUser ?: error("Sign in to Yandex Music to manage liked tracks")
        val token = user.extras[TOKEN]?.takeIf { it.isNotBlank() }
            ?: error("Sign in to Yandex Music to manage liked tracks")
        val url = "https://api.music.yandex.net/".toHttpUrl().newBuilder()
            .addPathSegment("users").addPathSegment(user.id).addPathSegments("likes/tracks")
        if (action != null) url.addPathSegment(action)
        return Request.Builder().url(url.build()).header("Authorization", "OAuth $token")
    }

    private suspend fun likedTrackRows(request: Request): JsonArray {
        val result = libraryResult(request) as? JsonObject ?: error("Invalid liked tracks response")
        return result["tracks"] as? JsonArray ?: error("Missing liked tracks list")
    }
///endregion

///region LibraryFeedClient
    private enum class LibraryTab(val title: String, val path: String) {
        TRACKS("Любимые треки", "likes/tracks"),
        PLAYLISTS("Мои плейлисты", "playlists/list"),
        LIKED_PLAYLISTS("Любимые плейлисты", "likes/playlists"),
        ALBUMS("Альбомы", "likes/albums"),
        ARTISTS("Исполнители", "likes/artists"),
    }

    override suspend fun loadLibraryFeed(): Feed<Shelf> = Feed(
        LibraryTab.entries.map { Tab(it.name, it.title) },
    ) { tab ->
        val type = LibraryTab.entries.firstOrNull { it.name == tab?.id } ?: LibraryTab.TRACKS
        val user = currentUser ?: error("Sign in to Yandex Music to open the library")
        val token = user.extras[TOKEN]?.takeIf { it.isNotBlank() }
            ?: error("Sign in to Yandex Music to open the library")
        val url = "https://api.music.yandex.net/".toHttpUrl().newBuilder()
            .addPathSegment("users").addPathSegment(user.id).addPathSegments(type.path).build()
        val request = Request.Builder().url(url).header("Authorization", "OAuth $token").build()
        if (type == LibraryTab.TRACKS) {
            if (hasPlus(user) == false) return@Feed Feed.Data(
                PagedData.Single<Shelf> { listOf(Shelf.Category("no-plus", "Нужен Яндекс Плюс")) },
                Feed.Buttons.EMPTY,
            )
            val rows = likedTrackRows(request)
            Feed.Data(PagedData.Continuous<Shelf> { continuation ->
                val start = continuation?.toInt() ?: 0
                val end = minOf(start + 50, rows.size)
                val items = libraryTracks(rows.subList(start, end), token).map { Shelf.Item(it) }
                Page(items, end.toString().takeIf { end < rows.size })
            }, queueButtons)
        } else {
            Feed.Data(PagedData.Single<Shelf> {
                val rows = libraryResult(request) as? JsonArray ?: error("Invalid Yandex Music library list")
                rows.mapNotNull { row ->
                    val item = row as? JsonObject ?: return@mapNotNull null
                    val media = when (type) {
                        LibraryTab.PLAYLISTS -> item.toSearchPlaylist(user.id)
                        LibraryTab.LIKED_PLAYLISTS -> item.obj("playlist")?.toSearchPlaylist()
                        LibraryTab.ALBUMS -> item.obj("album")?.toSearchAlbum()
                        LibraryTab.ARTISTS -> item.obj("artist")?.toSearchArtist()
                        LibraryTab.TRACKS -> null
                    }
                    media?.let { Shelf.Item(it) }
                }
            }, Feed.Buttons.EMPTY)
        }
    }

    private suspend fun libraryTracks(rows: List<kotlinx.serialization.json.JsonElement>, token: String): List<Track> {
        val entries = rows.mapNotNull { row ->
            val item = row as? JsonObject ?: return@mapNotNull null
            val embedded = item.obj("track")?.toSearchTrack()
            (item.text("id") ?: embedded?.id ?: return@mapNotNull null) to embedded
        }
        val missing = entries.filter { it.second == null }.map { it.first }.distinct()
        val resolved = if (missing.isEmpty()) emptyMap() else {
            val body = FormBody.Builder().add("track-ids", missing.joinToString(",")).build()
            val request = Request.Builder().url("https://api.music.yandex.net/tracks")
                .header("Authorization", "OAuth $token").post(body).build()
            val result = libraryResult(request) as? JsonArray ?: error("Invalid track details response")
            result.mapNotNull { (it as? JsonObject)?.toSearchTrack() }.associateBy { it.id }
        }
        return entries.mapNotNull { (id, track) -> track ?: resolved[id] }
    }

    private suspend fun libraryResult(request: Request) = http.newCall(request).await().use { response ->
        check(response.isSuccessful) { "Yandex Music library failed (HTTP ${response.code})" }
        (Json.parseToJsonElement(response.body.string()) as? JsonObject)?.get("result")
            ?: error("Yandex Music returned no library result")
    }
///endregion

///region ArtistClient
    override suspend fun loadArtist(artist: Artist): Artist {
        val data = artistBriefInfo(artist.id).obj("artist")
            ?: error("Yandex Music returned no artist details")
        val loaded = data.toSearchArtist() ?: artist
        return loaded.copy(
            id = artist.id,
            cover = loaded.cover ?: artist.cover,
            background = loaded.background ?: artist.background,
            bio = data.obj("description")?.text("text") ?: artist.bio,
            extras = artist.extras,
        )
    }

    override suspend fun loadFeed(artist: Artist): Feed<Shelf> {
        val data = artistBriefInfo(artist.id)
        val tracks = (data["popularTracks"] as? JsonArray).orEmpty()
            .mapNotNull { (it as? JsonObject)?.toSearchTrack() }
        val albums = (data["albums"] as? JsonArray).orEmpty()
            .mapNotNull { (it as? JsonObject)?.toSearchAlbum() }
        return Feed(listOf(Tab("popular", "Популярные треки"), Tab("albums", "Альбомы"))) { tab ->
            val showAlbums = tab?.id == "albums"
            Feed.Data(PagedData.Single<Shelf> {
                if (showAlbums) albums.map { Shelf.Item(it) } else tracks.map { Shelf.Item(it) }
            }, if (!showAlbums && tracks.isNotEmpty()) queueButtons else Feed.Buttons.EMPTY)
        }
    }

    private suspend fun artistBriefInfo(id: String): JsonObject {
        val token = currentUser?.extras?.get(TOKEN)?.takeIf { it.isNotBlank() }
            ?: error("Sign in to Yandex Music to open artists")
        val url = "https://api.music.yandex.net/".toHttpUrl().newBuilder()
            .addPathSegment("artists").addPathSegment(id).addPathSegment("brief-info").build()
        val request = Request.Builder().url(url).header("Authorization", "OAuth $token").build()
        return http.newCall(request).await().use { response ->
            check(response.isSuccessful) { "Yandex Music artist failed (HTTP ${response.code})" }
            (Json.parseToJsonElement(response.body.string()) as? JsonObject)?.obj("result")
                ?: error("Yandex Music returned no artist result")
        }
    }
///endregion

///region AlbumClient
    override suspend fun loadAlbum(album: Album): Album {
        val data = albumData(album.id)
        val loaded = data.toSearchAlbum() ?: album
        return loaded.copy(
            id = album.id,
            cover = loaded.cover ?: album.cover,
            background = loaded.background ?: album.background,
            artists = loaded.artists.ifEmpty { album.artists },
            trackCount = loaded.trackCount ?: album.trackCount,
            description = data.text("description") ?: album.description,
            extras = album.extras,
        )
    }

    override suspend fun loadTracks(album: Album): Feed<Track> = PagedData.Single {
        val volumes = albumData(album.id)["volumes"] as? JsonArray
            ?: error("Yandex Music returned no album track list")
        volumes.flatMap { disc ->
            (disc as? JsonArray).orEmpty().mapNotNull { (it as? JsonObject)?.toSearchTrack() }
        }
    }.toFeed(queueButtons)

    override suspend fun loadFeed(album: Album): Feed<Shelf>? = null

    private suspend fun albumData(id: String): JsonObject {
        val token = currentUser?.extras?.get(TOKEN)?.takeIf { it.isNotBlank() }
            ?: error("Sign in to Yandex Music to open albums")
        val url = "https://api.music.yandex.net/".toHttpUrl().newBuilder()
            .addPathSegment("albums").addPathSegment(id).addPathSegment("with-tracks").build()
        val request = Request.Builder().url(url).header("Authorization", "OAuth $token").build()
        return http.newCall(request).await().use { response ->
            check(response.isSuccessful) { "Yandex Music album failed (HTTP ${response.code})" }
            (Json.parseToJsonElement(response.body.string()) as? JsonObject)?.obj("result")
                ?: error("Yandex Music returned no album")
        }
    }
///endregion

///region PlaylistClient
    override suspend fun loadPlaylist(playlist: Playlist): Playlist {
        val data = playlistData(playlist)
        val loaded = data.toSearchPlaylist()
        return (loaded ?: playlist).copy(
            id = playlist.id,
            cover = loaded?.cover ?: playlist.cover,
            description = data.text("description") ?: playlist.description,
            duration = data.text("durationMs")?.toLongOrNull() ?: playlist.duration,
            extras = playlist.extras,
        )
    }

    override suspend fun loadTracks(playlist: Playlist): Feed<Track> =
        PagedData.Single { playlistData(playlist).homeTracks() }.toFeed(queueButtons)

    override suspend fun loadFeed(playlist: Playlist): Feed<Shelf>? = null

    private suspend fun playlistData(playlist: Playlist): JsonObject {
        val (uid, kind) = playlist.id.split(':', limit = 2).also {
            require(it.size == 2 && it.all { part -> part.isNotBlank() }) { "Invalid Yandex Music playlist ID" }
        }
        val user = currentUser ?: error("Sign in to Yandex Music to open playlists")
        val token = user.extras[TOKEN]?.takeIf { it.isNotBlank() }
            ?: error("Sign in to Yandex Music to open playlists")
        if (playlist.extras["generated"] == "true") {
            val generated = (homeResult("feed")["generatedPlaylists"] as? JsonArray).orEmpty()
            generated.firstNotNullOfOrNull { row ->
                (row as? JsonObject)?.obj("data")?.takeIf {
                    it.toSearchPlaylist(user.id)?.id == playlist.id
                }
            }?.let { data ->
                logPlaylistShape("feed", data)
                if (data.homeTracks().isNotEmpty()) return data
            }
        }
        val url = "https://api.music.yandex.net/".toHttpUrl().newBuilder()
            .addPathSegment("users").addPathSegment(uid)
            .addPathSegment("playlists").addPathSegment(kind).build()
        val request = Request.Builder().url(url).header("Authorization", "OAuth $token").build()
        return http.newCall(request).await().use { response ->
            check(response.isSuccessful) { "Yandex Music playlist failed (HTTP ${response.code})" }
            (Json.parseToJsonElement(response.body.string()) as? JsonObject)?.obj("result")
                ?.also { logPlaylistShape("playlist detail", it) }
                ?: error("Yandex Music returned no playlist")
        }
    }

    private suspend fun logPlaylistShape(source: String, data: JsonObject) {
        val rows = data["tracks"] as? JsonArray
        java.util.logging.Logger.getLogger("YandexMusicPlaylist").info(
            "Playlist API ($source): trackCount=${data.text("trackCount")?.toLongOrNull()}, " +
                "rows=${rows?.size ?: "missing"}, nestedTracks=" +
                "${rows?.count { (it as? JsonObject)?.obj("track") != null } ?: 0}, " +
                "parsedTracks=${data.homeTracks().size}",
        )
    }
///endregion

///region RadioClient
    private val myWave = Radio(id = "user:onyourwave", title = "Моя волна", isShareable = false)

    override suspend fun radio(item: EchoMediaItem, context: EchoMediaItem?): Radio {
        require(item is Track) { "Only tracks support starting a station" }
        return Radio(
            id = "track:${item.id}", title = "Радио: ${item.title}", cover = item.cover,
            isShareable = false,
        )
    }

    override suspend fun loadRadio(radio: Radio): Radio = radio

    override suspend fun loadTracks(radio: Radio): Feed<Track> = PagedData.Continuous<Track> { queue ->
        val token = playbackToken()
        val url = "https://api.music.yandex.net".toHttpUrl().newBuilder()
            .addPathSegments("rotor/station").addPathSegment(radio.id).addPathSegment("tracks")
            .apply { if (queue != null) addQueryParameter("queue", queue) }
            .build()
        val request = Request.Builder().url(url).header("Authorization", "OAuth $token").build()
        val result = http.newCall(request).await().use { response ->
            check(response.isSuccessful) { "Yandex Music radio failed (HTTP ${response.code})" }
            (Json.parseToJsonElement(response.body.string()) as? JsonObject)?.obj("result")
                ?: error("Yandex Music returned no radio result")
        }
        val seed = radio.id.takeIf { it.startsWith("track:") }?.removePrefix("track:")
        val tracks = (result["sequence"] as? JsonArray).orEmpty()
            .mapNotNull { (it as? JsonObject)?.obj("track") }
            .filter { it.text("available") != "false" }
            .mapNotNull { it.toSearchTrack() }
            .filter { it.id != seed && it.id != queue }
            .distinctBy { it.id }
        Page(tracks, tracks.lastOrNull()?.id)
    }.toFeed()
///endregion

///region HomeFeedClient
    override suspend fun loadHomeFeed(): Feed<Shelf> = Feed(
        listOf(Tab("for-you", "Для вас"), Tab("chart", "Чарт")),
    ) { tab ->
        Feed.Data(PagedData.Single {
            if (tab?.id == "chart") {
                val result = homeResult("landing3/chart")
                val chart = result.obj("chart")
                val tracks = chart?.homeTracks().orEmpty()
                tracks.map { Shelf.Item(it) }
            } else {
                val result = homeResult("feed")
                val playlists = (result["generatedPlaylists"] as? JsonArray).orEmpty().mapNotNull { row ->
                    val playlist = (row as? JsonObject)?.obj("data") ?: return@mapNotNull null
                    val tracks = playlist.homeTracks()
                    val media = playlist.toSearchPlaylist(currentUser?.id)
                    if (media != null) return@mapNotNull Shelf.Item(media.copy(extras = mapOf("generated" to "true")))
                    if (tracks.isEmpty()) null
                    else Shelf.Lists.Items(
                        id = playlist.text("title") ?: tracks.first().id,
                        title = playlist.text("title") ?: "Подборка",
                        list = tracks,
                    )
                }
                listOf(Shelf.Item(myWave)) + playlists
            }
        }, if (tab?.id == "chart") queueButtons else Feed.Buttons.EMPTY)
    }

    // Echo uses this flag to enqueue adjacent loaded tracks when a track is tapped.
    private val queueButtons = Feed.Buttons.EMPTY.copy(showPlayAndShuffle = true)

    private suspend fun homeResult(path: String): JsonObject {
        val token = currentUser?.extras?.get(TOKEN)?.takeIf { it.isNotBlank() }
            ?: error("Sign in to Yandex Music to load the home feed")
        val request = Request.Builder().url("https://api.music.yandex.net/$path")
            .header("Authorization", "OAuth $token").build()
        return http.newCall(request).await().use { response ->
            check(response.isSuccessful) { "Yandex Music home feed failed (HTTP ${response.code})" }
            (Json.parseToJsonElement(response.body.string()) as? JsonObject)?.obj("result")
                ?: error("Yandex Music returned no home feed result")
        }
    }

    private suspend fun JsonObject.homeTracks(): List<Track> = (get("tracks") as? JsonArray).orEmpty()
        .mapNotNull { row -> (row as? JsonObject)?.obj("track")?.toSearchTrack() }
///endregion

///region TrackClient
    private val playback by lazy { YandexMusicPlayback(http) }

    override suspend fun loadTrack(track: Track, isDownload: Boolean): Track {
        val streams = playback.qualities(playbackToken(), track.id)
        check(streams.isNotEmpty()) { "No full-length streams available for this track" }
        return track.copy(isPlayable = Track.Playable.Yes, streamables = streams,
            isLikeable = currentUser?.let { hasPlus(it) != false } ?: false)
    }

    override suspend fun loadStreamableMedia(
        streamable: Streamable,
        isDownload: Boolean,
    ): Streamable.Media = playback.resolve(playbackToken(), streamable)

    override suspend fun loadFeed(track: Track): Feed<Shelf>? = null

    private fun playbackToken(): String = currentUser?.extras?.get(TOKEN)?.takeIf { it.isNotBlank() }
        ?: error("Sign in to Yandex Music to play tracks")
///endregion

///region QuickSearchClient
    override suspend fun quickSearch(query: String): List<QuickSearchItem> {
        val part = query.trim()
        if (part.isEmpty()) return emptyList()
        val token = currentUser?.extras?.get(TOKEN)?.takeIf { it.isNotBlank() } ?: return emptyList()
        val url = "https://api.music.yandex.net/search/suggest".toHttpUrl().newBuilder()
            .addQueryParameter("part", part)
            .build()
        val request = Request.Builder().url(url).header("Authorization", "OAuth $token").build()
        return try {
            http.newCall(request).await().use { response ->
                if (!response.isSuccessful) return emptyList()
                val result = (Json.parseToJsonElement(response.body.string()) as? JsonObject)?.obj("result")
                (result?.get("suggestions") as? JsonArray).orEmpty()
                    .mapNotNull { (it as? JsonPrimitive)?.takeIf { value -> value.isString }?.contentOrNull?.trim() }
                    .filter { it.isNotEmpty() }
                    .distinct()
                    .map { QuickSearchItem.Query(it, false) }
            }
        } catch (_: java.io.IOException) {
            emptyList()
        } catch (_: kotlinx.serialization.SerializationException) {
            emptyList()
        }
    }

    override suspend fun deleteQuickSearch(item: QuickSearchItem) = Unit

    private fun JsonObject.text(key: String) = (get(key) as? JsonPrimitive)?.contentOrNull
    override suspend fun loadSearchFeed(query: String): Feed<Shelf> {
        val text = query.trim()
        if (text.isEmpty()) return emptyList<Shelf>().toFeed(Feed.Buttons.EMPTY)

        return Feed(SearchType.entries.map { Tab(it.apiType, it.label) }) { tab ->
            val type = SearchType.entries.firstOrNull { it.apiType == tab?.id } ?: SearchType.TRACK
            Feed.Data(searchPages(text, type), if (type == SearchType.TRACK) queueButtons else Feed.Buttons.EMPTY)
        }
    }

    private fun searchPages(text: String, type: SearchType) =
        PagedData.Continuous<Shelf> { continuation ->
            val page = continuation?.toInt() ?: 0
            val token = currentUser?.extras?.get(TOKEN)?.takeIf { it.isNotBlank() }
                ?: error("Sign in to Yandex Music to search")
            val url = "https://api.music.yandex.net/search".toHttpUrl().newBuilder()
                .addQueryParameter("text", text)
                .addQueryParameter("type", type.apiType)
                .addQueryParameter("page", page.toString())
                .build()
            val request = Request.Builder().url(url).header("Authorization", "OAuth $token").build()
            val result = http.newCall(request).await().use { response ->
                check(response.isSuccessful) { "Yandex Music search failed (HTTP ${response.code})" }
                (Json.parseToJsonElement(response.body.string()) as? JsonObject)?.obj("result")
                    ?: error("Yandex Music returned no search result")
            }
            val section = result.obj(type.section)
            val rows = (section?.get("results") as? JsonArray).orEmpty()
            val items = rows.mapNotNull { row ->
                val item = row as? JsonObject ?: return@mapNotNull null
                val media = when (type) {
                    SearchType.TRACK -> item.toSearchTrack()
                    SearchType.ARTIST -> item.toSearchArtist()
                    SearchType.ALBUM -> item.toSearchAlbum()
                    SearchType.PLAYLIST -> item.toSearchPlaylist()
                }
                media?.let { Shelf.Item(it) }
            }
            val pager = section?.obj("pager")
            val total = section?.text("total")?.toLongOrNull() ?: pager?.text("total")?.toLongOrNull() ?: 0
            val perPage = (section?.text("perPage")?.toLongOrNull()
                ?: pager?.text("perPage")?.toLongOrNull()
                ?: result.text("perPage")?.toLongOrNull())?.takeIf { it > 0 } ?: rows.size.toLong()
            val next = if (rows.isNotEmpty() && (page + 1L) * perPage < total) {
                (page + 1).toString()
            } else null
            Page(items, next)
        }

    private enum class SearchType(val apiType: String, val section: String, val label: String) {
        TRACK("track", "tracks", "Tracks"),
        ARTIST("artist", "artists", "Artists"),
        ALBUM("album", "albums", "Albums"),
        PLAYLIST("playlist", "playlists", "Playlists"),
    }

    private fun JsonObject.toSearchArtist(): Artist? {
        val id = text("id") ?: return null
        val name = text("name") ?: return null
        return Artist(id, name, cover = image(obj("cover")?.text("uri")),
            isRadioSupported = false, isFollowable = false, isShareable = false)
    }

    private fun JsonObject.toSearchAlbum(): Album? {
        val id = text("id") ?: return null
        val title = text("title") ?: return null
        return Album(id, title, cover = image(text("coverUri")), artists = searchArtists(),
            trackCount = text("trackCount")?.toLongOrNull(), isRadioSupported = false,
            isSaveable = false, isShareable = false)
    }

    private fun JsonObject.toSearchPlaylist(fallbackUid: String? = null): Playlist? {
        val uid = text("uid") ?: obj("owner")?.text("uid") ?: fallbackUid ?: return null
        val kind = text("kind") ?: return null
        val title = text("title") ?: return null
        return Playlist("$uid:$kind", title, isEditable = false, cover = image(obj("cover")?.text("uri") ?: text("ogImage")),
            trackCount = text("trackCount")?.toLongOrNull(), isRadioSupported = false,
            isSaveable = false, isShareable = false)
    }

    private fun JsonObject.searchArtists() = (get("artists") as? JsonArray).orEmpty()
        .mapNotNull { (it as? JsonObject)?.toSearchArtist() }

    private fun image(uri: String?) = uri?.takeIf { it.isNotBlank() }?.replace("%%", "400x400")
        ?.let { if ("://" in it) it else "https://${it.removePrefix("//")}" }
        ?.toHttpUrlOrNull()?.takeIf { it.isHttps }?.toString()?.toImageHolder()

    private fun JsonObject.obj(key: String) = get(key) as? JsonObject

    private suspend fun JsonObject.toSearchTrack(): Track? {
        val id = text("id")?.takeIf { it.isNotBlank() } ?: return null
        val title = text("title")?.takeIf { it.isNotBlank() } ?: return null
        return Track(
            id = id,
            title = title,
            cover = image(text("coverUri")),
            artists = searchArtists(),
            duration = text("durationMs")?.toLongOrNull(),
            isExplicit = text("explicit") == "true",
            isPlayable = if (text("available") == "false") Track.Playable.No("Track unavailable")
            else Track.Playable.Yes,
            isRadioSupported = true,
            isSaveable = false,
            isLikeable = currentUser?.let { hasPlus(it) != false } ?: false,
            isHideable = false,
            isShareable = false,
        )
    }
///endregion

///region LoginClient.CustomInput

    private val http = OkHttpClient.Builder().followRedirects(false).build()
    private var currentUser: User? = null


    override val forms = listOf(
        LoginClient.Form(
            key = "oauth",
            label = "Yandex Music OAuth token",
            icon = LoginClient.InputField.Type.Password,
            inputFields = listOf(LoginClient.InputField(
                type = LoginClient.InputField.Type.Password,
                key = TOKEN,
                label = "OAuth token",
                isRequired = true,
            )),
        ),
    )

    override suspend fun onLogin(key: String, data: Map<String, String?>): List<User> {
        require(key == "oauth")
        val token = data[TOKEN]?.trim().orEmpty()
        require(token.isNotEmpty() && token.all { it in '!'..'~' }) { "Enter a valid OAuth token" }
        val request = Request.Builder()
            .url("https://api.music.yandex.net/account/status")
            .header("Authorization", "OAuth $token")
            .build()
        val account = http.newCall(request).await().use { response ->
            check(response.isSuccessful) { "Yandex Music sign-in failed (HTTP ${response.code})" }
            val body = response.body.string()
            val result = (Json.parseToJsonElement(body) as? JsonObject)?.get("result") as? JsonObject
            result?.get("account") as? JsonObject ?: error("Yandex Music returned no account")
        }
        val id = account.text("uid") ?: error("Yandex Music returned no account ID")
        val name = account.text("displayName")?.takeIf { it.isNotBlank() }
            ?: account.text("login")?.takeIf { it.isNotBlank() } ?: "Yandex Music"
        return listOf(User(id = id, name = name, extras = mapOf(TOKEN to token)))
    }

    private class PlusStatus(val user: User, val value: Boolean?, val checkedAt: Long = System.nanoTime())
    @Volatile private var plusStatus: PlusStatus? = null

    private suspend fun hasPlus(user: User): Boolean? {
        val token = user.extras[TOKEN]?.takeIf { it.isNotBlank() } ?: return null
        plusStatus?.takeIf { it.user === user && System.nanoTime() - it.checkedAt < 60_000_000_000L }
            ?.let { return it.value }
        val request = Request.Builder().url("https://api.music.yandex.net/account/status")
            .header("Authorization", "OAuth $token").build()
        val value = try {
            http.newCall(request).await().use { response ->
                if (!response.isSuccessful) return@use null
                val body = Json.parseToJsonElement(response.body.string()) as? JsonObject
                val flag = body?.obj("result")?.obj("plus")?.get("hasPlus") as? JsonPrimitive
                flag?.takeUnless { it.isString }?.contentOrNull?.toBooleanStrictOrNull()
            }
        } catch (_: java.io.IOException) {
            null
        } catch (_: kotlinx.serialization.SerializationException) {
            null
        }
        plusStatus = PlusStatus(user, value)
        return value
    }

    override fun setLoginUser(user: User?) { currentUser = user }
    override suspend fun getCurrentUser(): User? = currentUser?.copy(extras = emptyMap())
    override suspend fun getSettingItems(): List<Setting> = emptyList()
    override fun setSettings(settings: Settings) = Unit


    private companion object { const val TOKEN = "token" }

///endregion

}
