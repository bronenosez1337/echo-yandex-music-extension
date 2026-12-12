package dev.brahmkshatriya.echo.extension.clients

import dev.brahmkshatriya.echo.common.clients.TrackClient
import dev.brahmkshatriya.echo.common.models.Feed
import dev.brahmkshatriya.echo.common.models.Shelf
import dev.brahmkshatriya.echo.common.models.Streamable
import dev.brahmkshatriya.echo.common.models.Track
import dev.brahmkshatriya.echo.extension.FckCensor
import dev.brahmkshatriya.echo.extension.YandexMusicPlayback
import dev.brahmkshatriya.echo.extension.YandexMusicVideoShot
import kotlinx.coroutines.CancellationException

internal class YandexMusicTrackClient(
    private val session: YandexMusicSession,
    private val playback: YandexMusicPlayback,
    private val fckCensor: FckCensor,
) : TrackClient {
    override suspend fun loadTrack(track: Track, isDownload: Boolean): Track {
        val alternative = if (!isDownload) fckCensor.url(track.id)?.let {
            Streamable.server(FckCensor.PREFIX + track.id, Int.MAX_VALUE, "FckCensor (GitHub)",
                mapOf("trackId" to track.id))
        } else null
        val originals = try {
            playback.qualities(session.playbackToken(), track.id)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            if (alternative == null) throw e
            emptyList()
        }
        val streams = listOfNotNull(alternative?.takeIf { fckCensor.enabled() }) + originals
        check(streams.isNotEmpty()) { "No full-length streams available for this track" }
        val background = if (isDownload) null else YandexMusicVideoShot.background(
            track.id, track.extras[YandexMusicVideoShot.EXTRA],
        )
        return track.copy(isPlayable = Track.Playable.Yes, streamables = streams + listOfNotNull(background),
            isLikeable = session.canLikeTracks)
    }

    override suspend fun loadStreamableMedia(
        streamable: Streamable,
        isDownload: Boolean,
    ): Streamable.Media {
        if (streamable.type == Streamable.MediaType.Background) return YandexMusicVideoShot.resolve(streamable)
        if (!streamable.id.startsWith(FckCensor.PREFIX)) {
            return playback.resolve(session.playbackToken(), streamable)
        }
        val trackId = streamable.id.removePrefix(FckCensor.PREFIX)
        if (!isDownload) fckCensor.url(trackId)?.let { url ->
            if (fckCensor.hasAudio(url) && fckCensor.enabled()) return fckCensor.media(url, streamable.id)
        }
        val token = session.playbackToken()
        val original = playback.qualities(token, trackId).maxByOrNull { it.quality }
            ?: error("No original Yandex Music stream available for this track")
        return playback.resolve(token, original)
    }

    override suspend fun loadFeed(track: Track): Feed<Shelf>? = null
}
