package dev.brahmkshatriya.echo.extension.clients

import dev.brahmkshatriya.echo.extension.api.EXTENSION_DIAGNOSTICS_ENABLED
import dev.brahmkshatriya.echo.common.clients.SaveClient
import dev.brahmkshatriya.echo.common.clients.FollowClient
import dev.brahmkshatriya.echo.common.models.Artist
import dev.brahmkshatriya.echo.common.models.Album
import dev.brahmkshatriya.echo.common.models.EchoMediaItem
import dev.brahmkshatriya.echo.common.models.Playlist
import dev.brahmkshatriya.echo.extension.api.YandexMusicApi
import dev.brahmkshatriya.echo.extension.api.YandexMusicApi.SavedKind
import dev.brahmkshatriya.echo.extension.mapping.obj
import dev.brahmkshatriya.echo.extension.mapping.text
import dev.brahmkshatriya.echo.extension.session.YandexMusicSession
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject

internal class YandexMusicSaveClient(
    private val api: YandexMusicApi,
    private val session: YandexMusicSession,
) : SaveClient, FollowClient {
    override suspend fun isFollowing(item: EchoMediaItem): Boolean {
        if (item !is Artist) return false
        if (EXTENSION_DIAGNOSTICS_ENABLED) println("YandexArtistFollow: isFollowing started isFollowable=${item.isFollowable}")
        var outcome = "failed"
        try {
            val (uid, token) = session.requireAccount("Sign in to Yandex Music to check followed artists")
            return isSaved(token, uid, SavedKind.ARTIST, item.id).also { outcome = it.toString() }
        } catch (e: kotlinx.coroutines.CancellationException) {
            outcome = "cancelled"
            throw e
        } finally {
            if (EXTENSION_DIAGNOSTICS_ENABLED) println("YandexArtistFollow: isFollowing result=$outcome")
        }
    }

    override suspend fun getFollowersCount(item: EchoMediaItem): Long? = null

    override suspend fun followItem(item: EchoMediaItem, shouldFollow: Boolean) {
        require(item is Artist) { "Only artists can be followed" }
        update(item, SavedKind.ARTIST, shouldFollow)
    }

    override suspend fun saveToLibrary(item: EchoMediaItem, shouldSave: Boolean) {
        if (item is Playlist && (!item.isSaveable || item.isOwnedBy(session.user?.id))) return
        val kind = requireNotNull(item.savedKind) { "Only albums and playlists can be saved" }
        update(item, kind, shouldSave)
    }

    private suspend fun update(item: EchoMediaItem, kind: SavedKind, shouldSave: Boolean) {
        val (uid, token) = session.requireAccount("Sign in to Yandex Music to manage saved items")
        val confirmed = api.setSaved(token, uid, kind, item.id, shouldSave)
        // Mutations can succeed without the documented boolean confirmation.
        check(confirmed || isSaved(token, uid, kind, item.id) == shouldSave) {
            "Yandex Music did not confirm the library update"
        }
    }

    override suspend fun isItemSaved(item: EchoMediaItem): Boolean {
        if (item is Playlist && (!item.isSaveable || item.isOwnedBy(session.user?.id))) return false
        val kind = item.savedKind ?: return false
        val user = session.user ?: return false
        val token = session.token ?: return false
        return isSaved(token, user.id, kind, item.id)
    }

    private suspend fun isSaved(token: String, uid: String, kind: SavedKind, itemId: String): Boolean {
        val rows = api.library(token, uid, "likes/${kind.path}") as? JsonArray
            ?: error("Invalid Yandex Music saved items list")
        return rows.any { row ->
            val entry = row as? JsonObject ?: return@any false
            val data = entry.obj(kind.objectKey) ?: entry
            val id = when (kind) {
                SavedKind.ALBUM, SavedKind.ARTIST -> data.text("id")
                SavedKind.PLAYLIST -> {
                    val owner = data.text("uid") ?: data.obj("owner")?.text("uid")
                    val playlist = data.text("kind")
                    if (owner != null && playlist != null) "$owner:$playlist" else null
                }
            }
            (id ?: entry.text("id")) == itemId
        }
    }

    private val EchoMediaItem.savedKind: SavedKind?
        get() = when (this) {
            is Album -> SavedKind.ALBUM
            is Playlist -> SavedKind.PLAYLIST
            else -> null
        }
}
