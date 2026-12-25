package dev.brahmkshatriya.echo.extension.clients

import dev.brahmkshatriya.echo.extension.api.EXTENSION_DIAGNOSTICS_ENABLED
import dev.brahmkshatriya.echo.common.clients.PlaylistClient
import dev.brahmkshatriya.echo.common.helpers.PagedData
import dev.brahmkshatriya.echo.common.models.Feed
import dev.brahmkshatriya.echo.common.models.Feed.Companion.toFeed
import dev.brahmkshatriya.echo.common.models.Playlist
import dev.brahmkshatriya.echo.common.models.Shelf
import dev.brahmkshatriya.echo.common.models.Track
import dev.brahmkshatriya.echo.extension.api.YandexMusicApi
import dev.brahmkshatriya.echo.extension.library.LikedTracksPlaylist
import dev.brahmkshatriya.echo.extension.mapping.homeTracks
import dev.brahmkshatriya.echo.extension.mapping.obj
import dev.brahmkshatriya.echo.extension.mapping.text
import dev.brahmkshatriya.echo.extension.mapping.toSearchPlaylist
import dev.brahmkshatriya.echo.extension.session.YandexMusicSession
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject

internal class YandexMusicPlaylistClient(
    private val api: YandexMusicApi,
    private val session: YandexMusicSession,
    private val queueButtons: Feed.Buttons,
    private val homeResult: suspend (String) -> JsonObject,
    private val likedTracks: suspend (YandexMusicSession.AccountSnapshot) -> List<Track>,
) : PlaylistClient {
    override suspend fun loadPlaylist(playlist: Playlist): Playlist {
        if (LikedTracksPlaylist.matches(playlist)) {
            val uid = likedTracksOwner(playlist, session.snapshot)
            return LikedTracksPlaylist.create(uid, playlist.cover)
        }
        val data = playlistData(playlist)
        val loaded = data.toSearchPlaylist()
        return (loaded ?: playlist).copy(
            id = playlist.id,
            cover = loaded?.cover ?: playlist.cover,
            description = data.text("description") ?: playlist.description,
            duration = data.text("durationMs")?.toLongOrNull() ?: playlist.duration,
            extras = playlist.extras + loaded?.extras.orEmpty(),
            isSaveable = playlist.isSaveable && !playlist.isOwnedBy(session.user?.id),
            isShareable = playlist.extras["generated"] != "true" && (loaded ?: playlist).isShareable,
        )
    }

    override suspend fun loadTracks(playlist: Playlist): Feed<Track> {
        if (LikedTracksPlaylist.matches(playlist)) {
            val account = session.snapshot
            likedTracksOwner(playlist, account)
            return PagedData.Single { likedTracks(account) }.toFeed(queueButtons)
        }
        return PagedData.Single { playlistData(playlist).homeTracks(session.canLikeTracks) }.toFeed(queueButtons)
    }

    private fun likedTracksOwner(playlist: Playlist, account: YandexMusicSession.AccountSnapshot): String {
        account.requireToken("Sign in to Yandex Music to open liked tracks")
        val uid = checkNotNull(account.user).id
        check(playlist.id == LikedTracksPlaylist.id(uid)) { "Reopen liked tracks after changing accounts" }
        return uid
    }

    override suspend fun loadFeed(playlist: Playlist): Feed<Shelf>? = null

    private suspend fun playlistData(playlist: Playlist): JsonObject {
        val (uid, kind) = playlist.id.split(':', limit = 2).also {
            require(it.size == 2 && it.all { part -> part.isNotBlank() }) { "Invalid Yandex Music playlist ID" }
        }
        val user = session.user ?: error("Sign in to Yandex Music to open playlists")
        val token = user.extras[YandexMusicSession.TOKEN]?.takeIf { it.isNotBlank() }
            ?: error("Sign in to Yandex Music to open playlists")
        if (playlist.extras["generated"] == "true") {
            val generated = (homeResult("feed")["generatedPlaylists"] as? JsonArray).orEmpty()
            generated.firstNotNullOfOrNull { row ->
                (row as? JsonObject)?.obj("data")?.takeIf {
                    it.toSearchPlaylist(user.id)?.id == playlist.id
                }
            }?.let { data ->
                logPlaylistShape("feed", data)
                if (data.homeTracks(session.canLikeTracks).isNotEmpty()) return data
            }
        }
        return api.playlist(token, uid, kind).also { logPlaylistShape("playlist detail", it) }
    }

    private suspend fun logPlaylistShape(source: String, data: JsonObject) {
        if (!EXTENSION_DIAGNOSTICS_ENABLED) return
        val rows = data["tracks"] as? JsonArray
        java.util.logging.Logger.getLogger("YandexMusicPlaylist").info(
            "Playlist API ($source): trackCount=${data.text("trackCount")?.toLongOrNull()}, " +
                "rows=${rows?.size ?: "missing"}, nestedTracks=" +
                "${rows?.count { (it as? JsonObject)?.obj("track") != null } ?: 0}, " +
                "parsedTracks=${data.homeTracks(session.canLikeTracks).size}",
        )
    }
}

internal fun Playlist.isOwnedBy(uid: String?): Boolean = uid != null && id.substringBefore(':', "") == uid
