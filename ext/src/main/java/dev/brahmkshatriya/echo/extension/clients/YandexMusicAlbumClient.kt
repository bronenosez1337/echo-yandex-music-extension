package dev.brahmkshatriya.echo.extension.clients

import dev.brahmkshatriya.echo.common.clients.AlbumClient
import dev.brahmkshatriya.echo.common.helpers.PagedData
import dev.brahmkshatriya.echo.common.models.Album
import dev.brahmkshatriya.echo.common.models.Feed
import dev.brahmkshatriya.echo.common.models.Feed.Companion.toFeed
import dev.brahmkshatriya.echo.common.models.Shelf
import dev.brahmkshatriya.echo.common.models.Track
import dev.brahmkshatriya.echo.extension.api.YandexMusicApi
import dev.brahmkshatriya.echo.extension.mapping.text
import dev.brahmkshatriya.echo.extension.mapping.toSearchAlbum
import dev.brahmkshatriya.echo.extension.mapping.toSearchTrack
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject

internal class YandexMusicAlbumClient(
    private val api: YandexMusicApi,
    private val session: YandexMusicSession,
    private val queueButtons: Feed.Buttons,
    private val fckCensor: dev.brahmkshatriya.echo.extension.FckCensor,
) : AlbumClient {
    override suspend fun loadAlbum(album: Album): Album {
        val catalog = fckCensor.metadata()
        val data = albumDataOrNull(album.id)
        val loaded = data?.toSearchAlbum() ?: (if (fckCensor.enabled()) catalog.restoredAlbum(album.id) else null)
            ?: if (data != null) album else error("Album unavailable")
        return catalog.album(loaded.copy(
            id = album.id,
            cover = loaded.cover ?: album.cover,
            background = loaded.background ?: album.background,
            artists = loaded.artists.ifEmpty { album.artists },
            trackCount = loaded.trackCount ?: album.trackCount,
            description = loaded.description ?: album.description,
            releaseDate = loaded.releaseDate ?: album.releaseDate,
            label = loaded.label ?: album.label,
            extras = album.extras,
        ))
    }

    override suspend fun loadTracks(album: Album): Feed<Track> = PagedData.Single {
        val catalog = fckCensor.metadata()
        val data = albumDataOrNull(album.id)
        val context = data?.toSearchAlbum()?.let { album.copy(label = it.label ?: album.label,
            releaseDate = it.releaseDate ?: album.releaseDate) } ?: album
        val ids = catalog.volumes(album.id)
        if (ids != null && (data != null || fckCensor.enabled())) {
            val token = session.token ?: error("Sign in to Yandex Music to open albums")
            val rows = ids.chunked(100).flatMap { batch ->
                try { api.tracks(token, batch).filterIsInstance<JsonObject>() }
                catch (_: java.io.IOException) { emptyList() }
            }.associateBy { it.text("id") }
            return@Single ids.mapNotNull { id ->
                val item = rows[id]?.toSearchTrack(session.canLikeTracks, context)
                val alternative = fckCensor.enabled() && id in catalog.audio
                if (item != null) catalog.track(item, alternative)
                else if (alternative) catalog.restoredTrack(id, context) else null
            }
        }
        val volumes = data?.get("volumes") as? JsonArray
            ?: error("Yandex Music returned no album track list")
        volumes.flatMap { disc ->
            (disc as? JsonArray).orEmpty().mapNotNull { (it as? JsonObject)?.toSearchTrack(session.canLikeTracks, context)?.let(catalog::track) }
        }
    }.toFeed(queueButtons)

    override suspend fun loadFeed(album: Album): Feed<Shelf>? = null

    private suspend fun albumDataOrNull(id: String): JsonObject? = try { albumData(id) }
    catch (e: java.io.IOException) { if (!fckCensor.metadataEnabled() || !fckCensor.enabled()) throw e else null }

    private suspend fun albumData(id: String): JsonObject {
        val token = session.token
            ?: error("Sign in to Yandex Music to open albums")
        return api.album(token, id)
    }
}
