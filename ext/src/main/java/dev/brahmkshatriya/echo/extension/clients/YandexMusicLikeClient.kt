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
        api.setLiked(token, user.id, item.id, shouldLike)
    }

    override suspend fun isItemLiked(item: EchoMediaItem): Boolean {
        if (item !is Track || !item.isLikeable) return false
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
