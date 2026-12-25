package dev.brahmkshatriya.echo.extension.clients

import dev.brahmkshatriya.echo.extension.api.EXTENSION_DIAGNOSTICS_ENABLED
import dev.brahmkshatriya.echo.extension.i18n.TextKey
import dev.brahmkshatriya.echo.extension.i18n.MenuLocalization.text
import dev.brahmkshatriya.echo.common.clients.ArtistClient
import dev.brahmkshatriya.echo.common.helpers.PagedData
import dev.brahmkshatriya.echo.common.models.Album
import dev.brahmkshatriya.echo.common.models.Artist
import dev.brahmkshatriya.echo.common.models.Feed
import dev.brahmkshatriya.echo.common.models.Shelf
import dev.brahmkshatriya.echo.common.models.Feed.Companion.toFeed
import dev.brahmkshatriya.echo.common.helpers.Page
import dev.brahmkshatriya.echo.common.models.Track
import dev.brahmkshatriya.echo.extension.api.YandexMusicApi
import dev.brahmkshatriya.echo.extension.mapping.obj
import dev.brahmkshatriya.echo.extension.mapping.text
import dev.brahmkshatriya.echo.extension.mapping.toSearchAlbum
import dev.brahmkshatriya.echo.extension.mapping.toSearchArtist
import dev.brahmkshatriya.echo.extension.mapping.toSearchTrack
import dev.brahmkshatriya.echo.extension.mapping.toSearchClip
import dev.brahmkshatriya.echo.extension.session.YandexMusicSession
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.coroutines.CancellationException
import kotlinx.serialization.SerializationException
import java.io.IOException

internal class YandexMusicArtistClient(
    private val api: YandexMusicApi,
    private val session: YandexMusicSession,
    private val queueButtons: Feed.Buttons,
) : ArtistClient {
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
        ).also {
            if (EXTENSION_DIAGNOSTICS_ENABLED) println("YandexArtistFollow: loadArtist isFollowable=${it.isFollowable} hasBio=${!it.bio.isNullOrBlank()}")
        }
    }

    override suspend fun loadFeed(artist: Artist): Feed<Shelf> {
        val data = artistBriefInfo(artist.id)
        val tracks = (data["popularTracks"] as? JsonArray).orEmpty()
            .mapNotNull { (it as? JsonObject)?.toSearchTrack(session.canLikeTracks) }
        val albums = (data["albums"] as? JsonArray).orEmpty()
            .mapNotNull { (it as? JsonObject)?.toSearchAlbum() }
        val (clips, clipsFeed) = artistClips(artist.id)
        return PagedData.Single<Shelf> {
            buildList {
                val allTracks = artistSection(artist.id, false)
                // Echo renders the header for a grid shelf even when its preview is empty.
                // Keep the tracks as separate rows so vertical gestures reach the page.
                add(Shelf.Lists.Items("artist-tracks", if (tracks.isEmpty()) text(TextKey.ALL_TRACKS) else text(TextKey.POPULAR_TRACKS),
                    list = emptyList(), type = Shelf.Lists.Type.Grid, more = allTracks))
                tracks.take(5).forEach { add(Shelf.Item(it)) }
                val allAlbums = artistSection(artist.id, true)
                if (albums.isEmpty()) add(Shelf.Category("artist-discography", text(TextKey.ALBUMS), feed = allAlbums))
                else add(Shelf.Lists.Items("artist-albums", text(TextKey.ALBUMS), albums.sortedByDescending { it.releaseDate?.year }.take(8), more = allAlbums))
                if (clips.isNotEmpty()) add(Shelf.Lists.Items("artist-clips", text(TextKey.CLIPS), clips.take(8), more = clipsFeed))
            }
        }.toFeed(Feed.Buttons.EMPTY)
    }

    private fun artistSection(id: String, albums: Boolean): Feed<Shelf> = Feed(emptyList()) {
        val account = session.snapshot
        val token = account.requireToken()
        val epoch = account.epoch
        val size = 30
        val pages = PagedData.Continuous<Shelf> { continuation ->
            check(session.accountEpoch == epoch) { "Reopen the artist after changing accounts" }
            var page = continuation?.toInt() ?: 0
            while (true) {
                val data = api.artistPage(token, id, albums, page, size)
                val rows = data[if (albums) "albums" else "tracks"] as? JsonArray
                    ?: error("Invalid Yandex Music artist list")
                val items = rows.mapNotNull { row ->
                    val entry = row as? JsonObject ?: return@mapNotNull null
                    val item = if (albums) entry.toSearchAlbum() else entry.toSearchTrack(session.canLikeTracks)
                    item?.let { Shelf.Item(it) }
                }
                val pager = data.obj("pager")
                val perPage = pager?.text("perPage")?.toIntOrNull()?.takeIf { it > 0 } ?: size
                val total = pager?.text("total")?.toLongOrNull()
                val hasMore = rows.isNotEmpty() && (total?.let { (page + 1L) * perPage < it } ?: (rows.size >= perPage))
                if (items.isNotEmpty() || !hasMore) {
                    return@Continuous Page(items, (page + 1).toString().takeIf { hasMore })
                }
                page++
            }
            @Suppress("UNREACHABLE_CODE")
            Page(emptyList(), null)
        }
        if (albums) {
            // Sort across the entire discography, not independently within each API page.
            Feed.Data(PagedData.Single<Shelf> {
                pages.loadAll().sortedByDescending { ((it as? Shelf.Item)?.media as? Album)?.releaseDate?.year }
            }, Feed.Buttons.EMPTY.copy(showSort = true))
        } else {
            Feed.Data(pages, queueButtons)
        }
    }

    private suspend fun artistClips(id: String): Pair<List<Track>, Feed<Shelf>?> {
        val token = session.token ?: return emptyList<Track>() to null
        val clips = try {
            val result = api.artistClips(token, id)
            (result["items"] as? JsonArray).orEmpty().mapNotNull { row ->
                val data = (row as? JsonObject)?.obj("data") ?: return@mapNotNull null
                val clip = data.obj("clip") ?: return@mapNotNull null
                // In this endpoint, clip.id is the clip ID; normalize it without treating arbitrary media IDs as clips.
                val normalizedClip = if (clip["clipId"] == null && clip["id"] != null) JsonObject(clip + ("clipId" to clip["id"]!!)) else clip
                val track = normalizedClip.toSearchClip() ?: return@mapNotNull null
                val artists = (data["artists"] as? JsonArray).orEmpty()
                    .mapNotNull { (it as? JsonObject)?.toSearchArtist() }
                if (artists.isEmpty()) track else track.copy(artists = artists)
            }.distinctBy { it.id }
        } catch (e: CancellationException) {
            throw e
        } catch (_: IOException) {
            emptyList()
        } catch (_: SerializationException) {
            emptyList()
        } catch (_: IllegalStateException) {
            emptyList()
        }
        if (clips.isEmpty()) return emptyList<Track>() to null
        val feed = Feed(emptyList()) {
            Feed.Data(PagedData.Single<Shelf> { clips.map { Shelf.Item(it) } }, queueButtons)
        }
        return clips to feed
    }
    private suspend fun artistBriefInfo(id: String): JsonObject {
        val token = session.token
            ?: error("Sign in to Yandex Music to open artists")
        return api.artist(token, id)
    }
}
