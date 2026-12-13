package dev.brahmkshatriya.echo.extension.clients

import dev.brahmkshatriya.echo.common.clients.LikeClient
import dev.brahmkshatriya.echo.common.models.EchoMediaItem
import dev.brahmkshatriya.echo.common.models.Track
import dev.brahmkshatriya.echo.extension.api.YandexMusicApi
import dev.brahmkshatriya.echo.extension.mapping.obj
import dev.brahmkshatriya.echo.extension.mapping.text
import kotlinx.serialization.json.JsonObject

internal class YandexMusicLikeClient(
    private val api: YandexMusicApi,
    private val session: YandexMusicSession,
) : LikeClient {
    override suspend fun likeItem(item: EchoMediaItem, shouldLike: Boolean) {
        require(item is Track) { "Only tracks can be liked" }
        val user = session.user ?: error("Sign in to Yandex Music to manage liked tracks")
        val token = user.extras[YandexMusicSession.TOKEN]?.takeIf { it.isNotBlank() }
            ?: error("Sign in to Yandex Music to manage liked tracks")
        if (item.id.startsWith("clip:")) {
            val confirmed = api.setClipLiked(token, user.id, item.id, shouldLike)
            check(confirmed || isClipLiked(token, user.id, item.id) == shouldLike) {
                "Yandex Music did not confirm the clip like update"
            }
        } else {
            api.setLiked(token, user.id, item.id, shouldLike)
        }
    }

    private suspend fun isClipLiked(token: String, uid: String, itemId: String): Boolean {
        val id = itemId.removePrefix("clip:").substringBefore(":")
        val clips = api.likedClipsPage(token, uid, 0, 1000)["clips"] as? kotlinx.serialization.json.JsonArray
            ?: error("Missing liked clips list")
        return clips.any { row ->
            val entry = row as? JsonObject ?: return@any false
            val clip = entry.obj("clip") ?: entry.obj("data")?.obj("clip") ?: entry.obj("data") ?: entry
            (clip.text("clipId") ?: clip.text("id") ?: clip.text("clip-id")) == id
        }
    }

    override suspend fun isItemLiked(item: EchoMediaItem): Boolean {
        if (item !is Track || !item.isLikeable) return false
        if (item.id.startsWith("clip:")) {
            val user = session.user ?: return false
            val token = user.extras[YandexMusicSession.TOKEN]?.takeIf { it.isNotBlank() } ?: return false
            return try {
                isClipLiked(token, user.id, item.id)
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (_: Exception) {
                false
            }
        }
        val user = session.user ?: return false
        // Echo can query this while loading media. A failed read must not block playback.
        val rows = try {
            api.likedTracks(user.extras[YandexMusicSession.TOKEN]?.takeIf { it.isNotBlank() } ?: return false, user.id)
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
}
