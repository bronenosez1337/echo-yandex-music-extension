package dev.brahmkshatriya.echo.extension.clients

import dev.brahmkshatriya.echo.common.clients.LyricsClient
import dev.brahmkshatriya.echo.common.helpers.PagedData
import dev.brahmkshatriya.echo.common.models.Feed
import dev.brahmkshatriya.echo.common.models.Feed.Companion.toFeed
import dev.brahmkshatriya.echo.common.models.Lyrics
import dev.brahmkshatriya.echo.common.models.Track
import dev.brahmkshatriya.echo.extension.api.YandexMusicApi
import dev.brahmkshatriya.echo.extension.mapping.parseSyncedLyrics
import dev.brahmkshatriya.echo.extension.session.YandexMusicSession
import dev.brahmkshatriya.echo.common.settings.Setting
import dev.brahmkshatriya.echo.common.settings.Settings
import java.io.IOException
import kotlinx.serialization.SerializationException

internal class YandexMusicLyricsClient(
    private val api: YandexMusicApi,
    private val session: YandexMusicSession,
) : LyricsClient {
    override suspend fun getSettingItems(): List<Setting> = emptyList()
    override fun setSettings(settings: Settings) = Unit

    override suspend fun searchTrackLyrics(clientId: String, track: Track): Feed<Lyrics> = PagedData.Single {
        if (clientId != EXTENSION_ID) return@Single emptyList()
        val token = session.token ?: return@Single emptyList()
        val trackId = track.id.substringBefore(':').toLongOrNull()?.takeIf { it > 0 }?.toString()
            ?: return@Single emptyList()
        val lyric = fetchLyrics(token, trackId, track.duration) ?: return@Single emptyList()
        listOf(Lyrics(trackId, track.title, track.artists.joinToString { it.name }.ifBlank { null }, lyric))
    }.toFeed()

    override suspend fun loadLyrics(lyrics: Lyrics): Lyrics = lyrics

    private suspend fun fetchLyrics(token: String, trackId: String, duration: Long?): Lyrics.Lyric? {
        val synced = fetchFormat(token, trackId, "LRC")?.let { parseSyncedLyrics(it, duration) }
        return synced ?: fetchFormat(token, trackId, "TEXT")
            ?.removePrefix("\uFEFF")?.trim()?.takeIf { it.isNotEmpty() }?.let { Lyrics.Simple(it) }
    }

    private suspend fun fetchFormat(token: String, trackId: String, format: String): String? = try {
        api.lyrics(token, trackId, format)
    } catch (_: IOException) {
        null
    } catch (_: SerializationException) {
        null
    }

    private companion object {
        const val EXTENSION_ID = "yandex_music"
    }
}
