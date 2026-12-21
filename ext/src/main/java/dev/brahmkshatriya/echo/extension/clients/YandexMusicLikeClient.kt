package dev.brahmkshatriya.echo.extension.clients

import dev.brahmkshatriya.echo.common.clients.LikeClient
import dev.brahmkshatriya.echo.common.models.EchoMediaItem
import dev.brahmkshatriya.echo.common.models.Track
import dev.brahmkshatriya.echo.extension.api.YandexMusicApi
import dev.brahmkshatriya.echo.extension.mapping.likedClip
import dev.brahmkshatriya.echo.extension.mapping.likedClipId
import dev.brahmkshatriya.echo.extension.mapping.obj
import dev.brahmkshatriya.echo.extension.mapping.text
import dev.brahmkshatriya.echo.extension.session.YandexMusicSession
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.JsonObject
import java.io.IOException

internal class YandexMusicLikeClient(
    private val api: YandexMusicApi,
    private val session: YandexMusicSession,
    private val nanoTime: () -> Long = System::nanoTime,
) : LikeClient {
    private class Index(val epoch: String, val loadedAt: Long, val ids: Set<String>)

    private val lock = Mutex()
    private val indexes = mutableMapOf<Boolean, Index>()

    override suspend fun likeItem(item: EchoMediaItem, shouldLike: Boolean) {
        require(item is Track) { "Only tracks can be liked" }
        val account = session.snapshot
        val token = account.requireToken("Sign in to Yandex Music to manage likes")
        val uid = checkNotNull(account.user).id
        val clip = item.id.startsWith("clip:")
        lock.withLock {
            check(session.accountEpoch == account.epoch) { "Account changed before updating likes" }
            indexes.remove(clip)
            if (clip) api.setClipLiked(token, uid, item.id, shouldLike)
            else api.setLiked(token, uid, item.id, shouldLike)
        }
    }

    override suspend fun isItemLiked(item: EchoMediaItem): Boolean {
        if (item !is Track || !item.isLikeable) return false
        val account = session.snapshot
        val token = account.token ?: return false
        val uid = account.user?.id ?: return false
        val clip = item.id.startsWith("clip:")
        val id = item.id.removePrefix("clip:").substringBefore(':')
        // Echo can query this while loading media. Failed reads must not block playback.
        return try {
            lock.withLock {
                if (session.accountEpoch != account.epoch) return@withLock false
                val cached = indexes[clip]?.takeIf {
                    it.epoch == account.epoch && nanoTime() - it.loadedAt < CACHE_TTL_NANOS
                }
                if (cached != null) return@withLock id in cached.ids && session.accountEpoch == account.epoch
                val rows = if (clip) api.likedClips(token) else api.likedTracks(token, uid)
                val ids = rows.mapNotNull { row ->
                    val entry = row as? JsonObject ?: return@mapNotNull null
                    if (clip) entry.likedClip().likedClipId()
                    else (entry.text("id") ?: entry.obj("track")?.text("id"))?.substringBefore(':')
                }.toSet()
                if (session.accountEpoch != account.epoch) return@withLock false
                indexes[clip] = Index(account.epoch, nanoTime(), ids)
                id in ids
            }
        } catch (e: CancellationException) {
            throw e
        } catch (_: IOException) {
            false
        } catch (_: SerializationException) {
            false
        } catch (_: IllegalStateException) {
            false
        }
    }

    private companion object {
        const val CACHE_TTL_NANOS = 5_000_000_000L
    }
}
