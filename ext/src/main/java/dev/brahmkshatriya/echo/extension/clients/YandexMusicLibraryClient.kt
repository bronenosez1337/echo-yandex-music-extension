package dev.brahmkshatriya.echo.extension.clients

import dev.brahmkshatriya.echo.common.clients.LibraryFeedClient
import dev.brahmkshatriya.echo.common.helpers.Page
import dev.brahmkshatriya.echo.common.helpers.PagedData
import dev.brahmkshatriya.echo.common.models.Feed
import dev.brahmkshatriya.echo.common.models.Shelf
import dev.brahmkshatriya.echo.common.models.Tab
import dev.brahmkshatriya.echo.common.models.Track
import dev.brahmkshatriya.echo.extension.api.YandexMusicApi
import dev.brahmkshatriya.echo.extension.mapping.obj
import dev.brahmkshatriya.echo.extension.mapping.text
import dev.brahmkshatriya.echo.extension.mapping.toSearchAlbum
import dev.brahmkshatriya.echo.extension.mapping.toSearchArtist
import dev.brahmkshatriya.echo.extension.mapping.toSearchPlaylist
import dev.brahmkshatriya.echo.extension.mapping.toSearchTrack
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject

internal class YandexMusicLibraryClient(
    private val api: YandexMusicApi,
    private val session: YandexMusicSession,
    private val queueButtons: Feed.Buttons,
) : LibraryFeedClient {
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
        val (uid, token) = session.requireAccount("Sign in to Yandex Music to open the library")
        if (type == LibraryTab.TRACKS) {
            val rows = api.likedTracks(token, uid)
            Feed.Data(PagedData.Continuous<Shelf> { continuation ->
                val start = continuation?.toInt() ?: 0
                val end = minOf(start + 50, rows.size)
                val items = libraryTracks(rows.subList(start, end), token).map { Shelf.Item(it) }
                Page(items, end.toString().takeIf { end < rows.size })
            }, queueButtons)
        } else {
            Feed.Data(PagedData.Single<Shelf> {
                val rows = api.library(token, uid, type.path) as? JsonArray ?: error("Invalid Yandex Music library list")
                rows.mapNotNull { row ->
                    val item = row as? JsonObject ?: return@mapNotNull null
                    val media = when (type) {
                        LibraryTab.PLAYLISTS -> item.toSearchPlaylist(uid)
                        LibraryTab.LIKED_PLAYLISTS -> (item.obj("playlist") ?: item).toSearchPlaylist()
                        LibraryTab.ALBUMS -> (item.obj("album") ?: item).toSearchAlbum()
                        LibraryTab.ARTISTS -> (item.obj("artist") ?: item).toSearchArtist()
                        LibraryTab.TRACKS -> null
                    }
                    media?.let { Shelf.Item(it) }
                }
            }, Feed.Buttons.EMPTY)
        }
    }

    private suspend fun libraryTracks(rows: List<JsonElement>, token: String): List<Track> {
        val entries = rows.mapNotNull { row ->
            val item = row as? JsonObject ?: return@mapNotNull null
            val embedded = item.obj("track")?.toSearchTrack(session.canLikeTracks)
            val id = item.text("id") ?: embedded?.id ?: return@mapNotNull null
            val albumId = item.text("albumId")?.takeIf { it.isNotBlank() }
            val lookupId = if (albumId != null && ':' !in id) "$id:$albumId" else id
            lookupId to embedded
        }
        val missing = entries.filter { it.second == null }.map { it.first }.distinct()
        val resolved = if (missing.isEmpty()) emptyMap() else {
            val result = api.tracks(token, missing)
            result.mapNotNull { (it as? JsonObject)?.toSearchTrack(session.canLikeTracks) }.associateBy { it.id.substringBefore(':') }
        }
        return entries.mapNotNull { (id, track) -> track ?: resolved[id.substringBefore(':')] }
    }
}
