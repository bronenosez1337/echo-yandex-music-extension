package dev.brahmkshatriya.echo.extension.library

import dev.brahmkshatriya.echo.common.models.ImageHolder
import dev.brahmkshatriya.echo.common.models.Playlist
import dev.brahmkshatriya.echo.extension.i18n.MenuLocalization.text
import dev.brahmkshatriya.echo.extension.i18n.TextKey

/** A local view of the current user's likes, not a Yandex Music playlist. */
internal object LikedTracksPlaylist {
    private const val KIND = "liked-tracks"

    fun id(uid: String): String = "$uid:$KIND"

    fun matches(playlist: Playlist): Boolean = playlist.id.substringAfter(':', "") == KIND

    fun create(uid: String, cover: ImageHolder? = null): Playlist = Playlist(
        id = id(uid),
        title = text(TextKey.LIKED_TRACKS),
        cover = cover,
        isEditable = false,
        isRadioSupported = false,
        isSaveable = false,
        isShareable = false,
    )
}
