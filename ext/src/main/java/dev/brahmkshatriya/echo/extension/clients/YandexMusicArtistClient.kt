package dev.brahmkshatriya.echo.extension.clients

import dev.brahmkshatriya.echo.common.clients.ArtistClient
import dev.brahmkshatriya.echo.common.helpers.PagedData
import dev.brahmkshatriya.echo.common.models.Artist
import dev.brahmkshatriya.echo.common.models.Feed
import dev.brahmkshatriya.echo.common.models.Shelf
import dev.brahmkshatriya.echo.common.models.Tab
import dev.brahmkshatriya.echo.common.models.Track
import dev.brahmkshatriya.echo.extension.api.YandexMusicApi
import dev.brahmkshatriya.echo.extension.mapping.obj
import dev.brahmkshatriya.echo.extension.mapping.text
import dev.brahmkshatriya.echo.extension.mapping.toSearchAlbum
import dev.brahmkshatriya.echo.extension.mapping.toSearchArtist
import dev.brahmkshatriya.echo.extension.mapping.toSearchTrack
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject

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
            println("YandexArtistFollow: loadArtist isFollowable=${it.isFollowable} hasBio=${!it.bio.isNullOrBlank()}")
        }
    }

    override suspend fun loadFeed(artist: Artist): Feed<Shelf> {
        val data = artistBriefInfo(artist.id)
        val tracks = (data["popularTracks"] as? JsonArray).orEmpty()
            .mapNotNull { (it as? JsonObject)?.toSearchTrack(session.canLikeTracks) }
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
        val token = session.token
            ?: error("Sign in to Yandex Music to open artists")
        return api.artist(token, id)
    }
}
