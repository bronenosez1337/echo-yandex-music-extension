package dev.brahmkshatriya.echo.extension.clients

import dev.brahmkshatriya.echo.extension.i18n.TextKey
import dev.brahmkshatriya.echo.extension.i18n.MenuLocalization.text
import dev.brahmkshatriya.echo.common.clients.TrackClient
import dev.brahmkshatriya.echo.common.models.Feed
import dev.brahmkshatriya.echo.common.models.Shelf
import dev.brahmkshatriya.echo.common.models.Streamable
import dev.brahmkshatriya.echo.common.models.Track
import dev.brahmkshatriya.echo.extension.playback.FckCensor
import dev.brahmkshatriya.echo.extension.playback.YandexMusicPlayback
import dev.brahmkshatriya.echo.extension.playback.YandexMusicVideoShot
import dev.brahmkshatriya.echo.extension.playback.YandexMusicClipPlayback
import dev.brahmkshatriya.echo.extension.api.YandexMusicApi
import dev.brahmkshatriya.echo.extension.mapping.obj
import dev.brahmkshatriya.echo.extension.mapping.text
import dev.brahmkshatriya.echo.extension.session.YandexMusicSession
import kotlinx.serialization.json.JsonObject
import kotlinx.coroutines.CancellationException

internal class YandexMusicTrackClient(
    private val session: YandexMusicSession,
    private val playback: YandexMusicPlayback,
    private val fckCensor: FckCensor,
    private val api: YandexMusicApi,
    private val clips: YandexMusicClipPlayback,
) : TrackClient {
    var videoShotsDisabled: () -> Boolean = { false }

    override suspend fun loadTrack(track: Track, isDownload: Boolean): Track {
        if (track.id.startsWith(YandexMusicClipPlayback.PREFIX)) {
            if (track.isPlayable is Track.Playable.No) return track
            val id = track.id.removePrefix(YandexMusicClipPlayback.PREFIX)
            val playerId = track.extras[YandexMusicClipPlayback.PLAYER_ID]?.takeIf(YandexMusicClipPlayback::validPlayerId)
                ?: api.clips(session.playbackToken(), id).firstNotNullOfOrNull {
                    (it as? JsonObject)?.takeIf { clip ->
                        clip.text("clipId") == id && clip.obj("contentRestrictions")?.text("available") != "false"
                    }?.text("playerId")?.takeIf(YandexMusicClipPlayback::validPlayerId)
                } ?: error("No Yandex video player identifier available for this clip")
            return track.copy(streamables = listOf(Streamable.server(track.id, 0, text(TextKey.YANDEX_VIDEO),
                mapOf(YandexMusicClipPlayback.PLAYER_ID to playerId))))
        }
        val alternative = if (!isDownload) optionalAudio { fckCensor.url(track.id) }?.let {
            Streamable.server(FckCensor.PREFIX + track.id, Int.MAX_VALUE, text(TextKey.FCK_CENSOR_SOURCE),
                mapOf("trackId" to track.id))
        } else null
        val account = session.playbackAccount()
        val originals = try {
            playback.qualities(account.token!!, track.id, account.user?.id)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            if (alternative == null) throw e
            emptyList()
        }
        val streams = listOfNotNull(alternative?.takeIf { fckCensor.enabled() }) + originals
        check(streams.isNotEmpty()) { "No full-length streams available for this track" }
        val background = if (isDownload || videoShotsDisabled()) null else YandexMusicVideoShot.background(
            track.id, track.extras[YandexMusicVideoShot.EXTRA],
        )
        return track.copy(isPlayable = Track.Playable.Yes, streamables = streams + listOfNotNull(background),
            isLikeable = session.canLikeTracks)
    }

    override suspend fun loadStreamableMedia(
        streamable: Streamable,
        isDownload: Boolean,
    ): Streamable.Media {
        if (streamable.id.startsWith(YandexMusicClipPlayback.PREFIX)) {
            return clips.resolve(requireNotNull(streamable.extras[YandexMusicClipPlayback.PLAYER_ID]) {
                "Missing Yandex video player identifier"
            }, session.playbackToken())
        }
        if (streamable.type == Streamable.MediaType.Background) {
            // The host can still pass a background from a previously loaded track.
            check(!isDownload && !videoShotsDisabled()) { "Yandex Music video shots are disabled" }
            return YandexMusicVideoShot.resolve(streamable)
        }
        val account = session.playbackAccount()
        val token = account.token!!
        if (isDownload) {
            streamable.extras["trackId"]?.let { trackId ->
                optionalAudio { fckCensor.downloadMedia(trackId, streamable.id) }?.let { return it }
            }
        }
        if (!streamable.id.startsWith(FckCensor.PREFIX)) {
            return playback.resolve(token, streamable, account.user?.id)
        }
        val trackId = streamable.id.removePrefix(FckCensor.PREFIX)
        val alternative = if (!isDownload) optionalAudio {
            fckCensor.url(trackId)?.let { url ->
                if (fckCensor.hasAudio(url) && fckCensor.enabled()) fckCensor.media(url, streamable.id) else null
            }
        } else null
        if (alternative != null) return alternative
        val original = playback.qualities(token, trackId, account.user?.id).maxByOrNull { it.quality }
            ?: error("No original Yandex Music stream available for this track")
        return playback.resolve(token, original, account.user?.id)
    }

    private suspend fun <T> optionalAudio(block: suspend () -> T): T? = try {
        block()
    } catch (e: CancellationException) {
        throw e
    } catch (_: LinkageError) {
        null
    } catch (_: Exception) {
        null
    }

    override suspend fun loadFeed(track: Track): Feed<Shelf>? = null
}
