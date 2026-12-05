package dev.brahmkshatriya.echo.extension.clients

import dev.brahmkshatriya.echo.common.clients.ShareClient
import dev.brahmkshatriya.echo.common.models.Album
import dev.brahmkshatriya.echo.common.models.Artist
import dev.brahmkshatriya.echo.common.models.EchoMediaItem
import dev.brahmkshatriya.echo.common.models.Playlist
import dev.brahmkshatriya.echo.common.models.Track

internal object YandexMusicShareClient : ShareClient {
    override suspend fun onShare(item: EchoMediaItem): String {
        require(item.isShareable) { "This item cannot be shared" }
        val path = when (item) {
            is Album -> numericId(item.id)?.let { "album/$it" }
            is Artist -> numericId(item.id)?.let { "artist/$it" }
            is Track -> numericId(item.id.substringBefore(':'))?.let { track ->
                val album = item.album?.id?.let(::numericId) ?: numericId(item.id.substringAfter(':', ""))
                if (album == null) "track/$track" else "album/$album/track/$track"
            }
            is Playlist -> playlistParts(item.id)?.let { (owner, kind) -> "users/$owner/playlists/$kind" }
            else -> null
        }
        return "https://music.yandex.ru/${requireNotNull(path) { "No Yandex Music link for this item" }}"
    }

    fun numericId(value: String): String? = value.takeIf { it.isNotEmpty() && it.all { c -> c in '0'..'9' } }

    fun playlistParts(id: String): Pair<String, String>? {
        val owner = numericId(id.substringBefore(':')) ?: return null
        val kind = numericId(id.substringAfter(':', "")) ?: return null
        return owner to kind
    }
}
