package dev.brahmkshatriya.echo.extension.clients

import dev.brahmkshatriya.echo.common.clients.TrackClient
import dev.brahmkshatriya.echo.common.models.Feed
import dev.brahmkshatriya.echo.common.models.Shelf
import dev.brahmkshatriya.echo.common.models.Streamable
import dev.brahmkshatriya.echo.common.models.Track
import dev.brahmkshatriya.echo.extension.YandexMusicPlayback

internal class YandexMusicTrackClient(
    private val session: YandexMusicSession,
    private val playback: YandexMusicPlayback,
) : TrackClient {
    override suspend fun loadTrack(track: Track, isDownload: Boolean): Track {
        val streams = playback.qualities(session.playbackToken(), track.id)
        check(streams.isNotEmpty()) { "No full-length streams available for this track" }
        return track.copy(isPlayable = Track.Playable.Yes, streamables = streams,
            isLikeable = session.canLikeTracks)
    }

    override suspend fun loadStreamableMedia(
        streamable: Streamable,
        isDownload: Boolean,
    ): Streamable.Media = playback.resolve(session.playbackToken(), streamable)

    override suspend fun loadFeed(track: Track): Feed<Shelf>? = null
}
