package dev.brahmkshatriya.echo.extension.clients

import dev.brahmkshatriya.echo.common.clients.AlbumClient
import dev.brahmkshatriya.echo.common.helpers.PagedData
import dev.brahmkshatriya.echo.common.models.Album
import dev.brahmkshatriya.echo.common.models.Feed
import dev.brahmkshatriya.echo.common.models.Feed.Companion.toFeed
import dev.brahmkshatriya.echo.common.models.Shelf
import dev.brahmkshatriya.echo.common.models.Track
import dev.brahmkshatriya.echo.extension.api.YandexMusicApi
import dev.brahmkshatriya.echo.extension.mapping.toSearchAlbum
import dev.brahmkshatriya.echo.extension.mapping.toSearchTrack
import dev.brahmkshatriya.echo.extension.session.YandexMusicSession
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject

internal class YandexMusicAlbumClient(
    private val api: YandexMusicApi,
    private val session: YandexMusicSession,
    private val queueButtons: Feed.Buttons,
) : AlbumClient {
    override suspend fun loadAlbum(album: Album): Album {
        val data = albumData(album.id)
        val loaded = data.toSearchAlbum() ?: album
        return loaded.copy(
            id = album.id,
            cover = loaded.cover ?: album.cover,
            background = loaded.background ?: album.background,
            artists = loaded.artists.ifEmpty { album.artists },
            trackCount = loaded.trackCount ?: album.trackCount,
            description = loaded.description ?: album.description,
            releaseDate = loaded.releaseDate ?: album.releaseDate,
            label = loaded.label ?: album.label,
            extras = album.extras,
        )
    }

    override suspend fun loadTracks(album: Album): Feed<Track> = PagedData.Single {
        val data = albumData(album.id)
        val context = data.toSearchAlbum()?.let { album.copy(label = it.label ?: album.label,
            releaseDate = it.releaseDate ?: album.releaseDate) } ?: album
        val volumes = data["volumes"] as? JsonArray
            ?: error("Yandex Music returned no album track list")
        volumes.flatMap { disc ->
            (disc as? JsonArray).orEmpty().mapNotNull { (it as? JsonObject)?.toSearchTrack(session.canLikeTracks, context) }
        }
    }.toFeed(queueButtons)

    override suspend fun loadFeed(album: Album): Feed<Shelf>? = null

    private suspend fun albumData(id: String): JsonObject {
        val token = session.token
            ?: error("Sign in to Yandex Music to open albums")
        return api.album(token, id)
    }
}
