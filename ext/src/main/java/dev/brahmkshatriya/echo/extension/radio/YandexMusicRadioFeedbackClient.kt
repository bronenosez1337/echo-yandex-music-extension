package dev.brahmkshatriya.echo.extension.radio

import dev.brahmkshatriya.echo.extension.api.EXTENSION_DIAGNOSTICS_ENABLED
import dev.brahmkshatriya.echo.common.models.Radio
import dev.brahmkshatriya.echo.common.models.TrackDetails
import dev.brahmkshatriya.echo.extension.api.YandexMusicHttpFailure
import dev.brahmkshatriya.echo.extension.api.YandexMusicRadioApi
import dev.brahmkshatriya.echo.extension.session.YandexMusicSession
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.Serializable
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import java.io.IOException
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone
import kotlin.time.Duration.Companion.milliseconds

internal const val ROTOR_PLAYBACK_REF = "yandex.radio.playback"

@Serializable
internal data class RotorPlaybackRef(val sessionId: String, val accountEpoch: String, val batchId: String?)

internal class YandexMusicRadioFeedbackClient(
    private val api: YandexMusicRadioApi,
    private val session: YandexMusicSession,
    private val nowMs: () -> Long = { System.nanoTime() / 1_000_000L },
) {
    private val mutex = Mutex()
    private val reportedSessions = linkedSetOf<String>()
    private var epoch: String? = null
    private var active: Playback? = null

    suspend fun onTrackChanged(details: TrackDetails?) {
        val now = nowMs()
        mutex.withLock {
            syncAccount()
            val current = active ?: return@withLock
            val next = details?.radioTrack()
            val looped = details != null && current.key == next && details.currentPosition < 500L && current.isNearEnd(now)
            if (details == null) hidePlayback(current, now)
            else if (current.key != next || looped) endPlayback(current, now, canReportSkip(current, next, now))
        }
    }

    suspend fun onPlayingStateChanged(details: TrackDetails?, isPlaying: Boolean) {
        val now = nowMs()
        mutex.withLock {
            syncAccount()
            val key = details?.radioTrack()
            active?.let { current ->
                if (details == null) hidePlayback(current, now)
                else if (current.key != key) endPlayback(current, now, canReportSkip(current, key, now))
            }
            if (key == null) return@withLock
            val duration = details.totalDuration?.takeIf { it > 0 } ?: details.track.duration
            val current = active
            if (current != null) {
                current.playedMs += current.elapsed(now)
                current.playingSince = now.takeIf { isPlaying }
                current.positionMs = details.currentPosition.coerceAtLeast(0)
                current.durationMs = duration ?: current.durationMs
                current.hiddenSince = null
                if (!isPlaying && current.durationMs?.let { it > 0 && current.positionMs >= it } == true) {
                    endPlayback(current, now, switchedTrack = false)
                }
            } else if (isPlaying) {
                (details.context as? Radio)?.let {
                    session.rememberRadioTrack(key.ref.accountEpoch, radioSeeds(it), key.trackId)
                }
                active = Playback(key, details.currentPosition.coerceAtLeast(0), duration, now)
                if (key.ref.sessionId !in reportedSessions && send(key, "radioStarted")) {
                    reportedSessions.add(key.ref.sessionId)
                    if (reportedSessions.size > 32) reportedSessions.remove(reportedSessions.first())
                }
                send(key, "trackStarted")
            }
        }
    }

    private fun syncAccount() {
        if (epoch == session.accountEpoch) return
        epoch = session.accountEpoch
        active = null
        reportedSessions.clear()
    }

    // Echo can briefly report no loaded track while switching to the next queue item.
    private suspend fun hidePlayback(current: Playback, now: Long) {
        if (current.isNearEnd(now)) {
            endPlayback(current, now, switchedTrack = false)
        } else if (current.hiddenSince == null) {
            val elapsed = current.elapsed(now)
            current.playedMs += elapsed
            current.positionMs += elapsed
            current.playingSince = null
            current.hiddenSince = now
        }
    }

    private fun canReportSkip(current: Playback, next: PlaybackKey?, now: Long): Boolean {
        val hidden = current.hiddenSince ?: return true
        return next?.ref?.sessionId == current.key.ref.sessionId && now - hidden <= 10_000L
    }

    private suspend fun endPlayback(current: Playback, now: Long, switchedTrack: Boolean) {
        active = null
        // Echo doesn't expose the transition reason in TrackerClient. Estimate completion from
        // the last known position and elapsed playback time; a mere pause is not a skip.
        val type = when {
            current.isNearEnd(now) -> "trackFinished"
            switchedTrack -> "skip"
            else -> return
        }
        val playedMs = current.playedMs + current.elapsed(now)
        val duration = current.durationMs?.takeIf { it > 0 } ?: playedMs
        val playedSeconds = playedMs.coerceAtMost(duration) / 1000.0
        send(current.key, type, playedSeconds)
    }

    private fun TrackDetails.radioTrack(): PlaybackKey? {
        if (context !is Radio) return null
        val value = track.extras[ROTOR_PLAYBACK_REF] ?: return null
        val ref = try {
            Json.decodeFromString<RotorPlaybackRef>(value)
        } catch (_: SerializationException) {
            return null
        }
        if (ref.accountEpoch != session.accountEpoch || ref.sessionId.isBlank()) return null
        return PlaybackKey(track.id, ref)
    }

    private suspend fun send(key: PlaybackKey, type: String, playedSeconds: Double? = null): Boolean {
        val account = session.snapshot
        val token = account.token ?: return false
        if (key.ref.accountEpoch != account.epoch) return false
        val timestamp = SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss.SSS'Z'", Locale.ROOT).apply {
            timeZone = TimeZone.getTimeZone("UTC")
        }.format(Date())
        // Optional feedback must not surface a playback error or tie up tracker callbacks.
        val outcome = try {
            when (withTimeoutOrNull(2_000.milliseconds) {
                api.feedback(token, key.ref.sessionId, key.ref.batchId, type, timestamp,
                    key.trackId.takeUnless { type == "radioStarted" }, playedSeconds)
            }) {
                true -> "accepted"
                false -> "not accepted"
                null -> "timeout"
            }
        } catch (failure: YandexMusicHttpFailure) {
            "HTTP ${failure.status}"
        } catch (cancelled: kotlinx.coroutines.CancellationException) {
            throw cancelled
        } catch (_: IOException) {
            "network error"
        } catch (_: IllegalStateException) {
            "request failed"
        }
        if (EXTENSION_DIAGNOSTICS_ENABLED) println("YandexRotor: POST /rotor/session/{sessionId}/feedback $type: $outcome")
        return outcome == "accepted"
    }

    private data class PlaybackKey(val trackId: String, val ref: RotorPlaybackRef)

    private data class Playback(
        val key: PlaybackKey,
        var positionMs: Long,
        var durationMs: Long?,
        var playingSince: Long?,
        var playedMs: Long = 0,
        var hiddenSince: Long? = null,
    ) {
        fun elapsed(now: Long) = playingSince?.let { (now - it).coerceAtLeast(0) } ?: 0L
        fun isNearEnd(now: Long): Boolean {
            val duration = durationMs?.takeIf { it > 0 } ?: return false
            val tolerance = (duration / 20).coerceAtMost(1_500L)
            return positionMs + elapsed(now) >= duration - tolerance
        }
    }
}
