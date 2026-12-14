package dev.brahmkshatriya.echo.extension.mapping

import dev.brahmkshatriya.echo.common.models.Album
import dev.brahmkshatriya.echo.common.models.Artist
import dev.brahmkshatriya.echo.common.models.Date
import dev.brahmkshatriya.echo.common.models.ImageHolder.Companion.toImageHolder
import dev.brahmkshatriya.echo.common.models.Playlist
import dev.brahmkshatriya.echo.common.models.QuickSearchItem
import dev.brahmkshatriya.echo.common.models.Track
import dev.brahmkshatriya.echo.common.models.User
import dev.brahmkshatriya.echo.extension.playback.YandexMusicClipPlayback
import dev.brahmkshatriya.echo.extension.playback.YandexMusicVideoShot
import dev.brahmkshatriya.echo.extension.clients.YandexMusicShareClient
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

internal fun JsonObject.toSearchArtist(): Artist? {
    val id = text("id") ?: return null
    val name = text("name") ?: return null
    return Artist(id, name, cover = image(obj("cover")?.text("uri")),
        isRadioSupported = YandexMusicShareClient.numericId(id) != null, isFollowable = true, isSaveable = false, isShareable = YandexMusicShareClient.numericId(id) != null)
}

internal fun JsonObject.toSearchAlbum(): Album? {
    val id = text("id") ?: return null
    val title = text("title") ?: return null
    val labels = (get("labels") as? JsonArray).orEmpty().mapNotNull { label ->
        when (label) {
            is JsonObject -> label.text("name")
            is JsonPrimitive -> label.contentOrNull?.takeIf { label.isString }
            else -> null
        }?.trim()?.takeIf { it.isNotEmpty() }
    }.distinct()
    return Album(id, title, cover = image(text("coverUri")), artists = searchArtists(),
        trackCount = text("trackCount")?.toLongOrNull(), isRadioSupported = YandexMusicShareClient.numericId(id) != null,
        releaseDate = albumReleaseDate(),
        label = labels.takeIf { it.isNotEmpty() }?.joinToString(", "),
        description = listOfNotNull(text("description"), text("shortDescription")).firstOrNull { it.isNotBlank() },
        isSaveable = true, isShareable = YandexMusicShareClient.numericId(id) != null)
}

private val releaseDatePattern = Regex("([0-9]{4})-([0-9]{2})-([0-9]{2})(?:[T ].*)?")

private fun JsonObject.albumReleaseDate(): Date? {
    val raw = text("releaseDate")?.trim()
    releaseDatePattern.matchEntire(raw.orEmpty())?.let { match ->
        val (year, month, day) = match.groupValues.drop(1).map(String::toInt)
        val calendar = java.util.GregorianCalendar().apply {
            clear()
            isLenient = false
            set(year, month - 1, day)
        }
        try {
            return Date(calendar.timeInMillis)
        } catch (_: IllegalArgumentException) {
            // Fall back to the separately supplied year if the full date is invalid.
        }
    }
    val year = text("year")?.toIntOrNull()?.takeIf { it in 1..9999 }
        ?: raw?.takeIf { it.length == 4 }?.toIntOrNull()?.takeIf { it in 1..9999 }
    return year?.let { Date(it) }
}

internal fun JsonObject.toSearchPlaylist(fallbackUid: String? = null): Playlist? {
    val uid = text("uid") ?: obj("owner")?.text("uid") ?: fallbackUid ?: return null
    val kind = text("kind") ?: return null
    val title = text("title") ?: return null
    return Playlist("$uid:$kind", title, isEditable = false, cover = image(obj("cover")?.text("uri") ?: text("ogImage")),
        trackCount = text("trackCount")?.toLongOrNull(), isRadioSupported = YandexMusicShareClient.playlistParts("$uid:$kind") != null,
        extras = text("playlistUuid")?.takeIf { it.matches(Regex("[0-9a-fA-F-]{36}")) }
            ?.let { mapOf("playlistUuid" to it) }.orEmpty(),
        isSaveable = true, isShareable = text("visibility") != "private" && YandexMusicShareClient.playlistParts("$uid:$kind") != null)
}

private fun JsonObject.searchArtists() = (get("artists") as? JsonArray).orEmpty()
    .mapNotNull { (it as? JsonObject)?.toSearchArtist() }

internal fun image(uri: String?) = uri?.takeIf { it.isNotBlank() }?.replace("%%", "400x400")
    ?.let { if ("://" in it) it else "https://${it.removePrefix("//")}" }
    ?.toHttpUrlOrNull()?.takeIf { it.isHttps }?.toString()?.toImageHolder()

internal fun JsonObject.obj(key: String) = get(key) as? JsonObject

internal fun JsonObject.toSearchClip(): Track? {
    // Artist-clip block responses may use `id` and omit `playerId`; /clips hydrates it on playback.
    val id = text("clipId")?.toLongOrNull()?.takeIf { it > 0 } ?: return null
    val title = text("title")?.trim()?.takeIf { it.isNotEmpty() } ?: return null
    return Track(
        id = "clip:$id",
        title = title,
        type = Track.Type.Video,
        cover = image(text("thumbnail")) ?: image(obj("cover")?.text("uri")),
        artists = searchArtists(),
        duration = text("duration")?.toLongOrNull()?.takeIf { it in 0..Long.MAX_VALUE / 1000 }?.times(1000),
        isExplicit = text("explicit") == "true",
        isPlayable = if (obj("contentRestrictions")?.text("available") == "false")
            Track.Playable.No("Clip unavailable") else Track.Playable.Yes,
        extras = text("playerId")?.takeIf(YandexMusicClipPlayback::validPlayerId)
            ?.let { mapOf(YandexMusicClipPlayback.PLAYER_ID to it) }.orEmpty(),
        isRadioSupported = false,
        isSaveable = false,
        isLikeable = true,
        isShareable = false,
    )
}

internal fun JsonObject.toSearchTrack(isLikeable: Boolean, albumContext: Album? = null): Track? {
    val id = text("id")?.takeIf { it.isNotBlank() } ?: return null
    val title = text("title")?.takeIf { it.isNotBlank() } ?: return null
    return Track(
        id = id,
        title = title,
        cover = image(text("coverUri")),
        artists = searchArtists(),
        album = albumContext ?: (get("albums") as? JsonArray).orEmpty()
            .firstNotNullOfOrNull { (it as? JsonObject)?.toSearchAlbum() },
        duration = text("durationMs")?.toLongOrNull(),
        isrc = text("isrc")?.trim()?.takeIf { it.isNotEmpty() },
        isExplicit = text("explicit") == "true",
        isPlayable = if (text("available") == "false") Track.Playable.No("Track unavailable")
        else Track.Playable.Yes,
        isRadioSupported = true,
        isSaveable = false,
        isLikeable = isLikeable,
        isHideable = false,
        extras = YandexMusicVideoShot.url(text("backgroundVideoUri"))
            ?.let { mapOf(YandexMusicVideoShot.EXTRA to it) }.orEmpty(),
        isShareable = YandexMusicShareClient.numericId(id.substringBefore(':')) != null,
    )
}

internal fun JsonObject.text(key: String) = (get(key) as? JsonPrimitive)?.contentOrNull

internal fun JsonObject.homeTracks(isLikeable: Boolean): List<Track> = (get("tracks") as? JsonArray).orEmpty()
    .mapNotNull { row -> (row as? JsonObject)?.obj("track")?.toSearchTrack(isLikeable) }

internal fun JsonArray.toQuickSearchItems(): List<QuickSearchItem> =
    mapNotNull { (it as? JsonPrimitive)?.takeIf { value -> value.isString }?.contentOrNull?.trim() }
        .filter { it.isNotEmpty() }
        .distinct()
        .map { QuickSearchItem.Query(it, false) }

internal fun JsonObject.toUser(extras: Map<String, String>): User {
    val id = text("uid") ?: error("Yandex Music returned no account ID")
    val name = text("displayName")?.takeIf { it.isNotBlank() }
        ?: text("login")?.takeIf { it.isNotBlank() } ?: "Yandex Music"
    return User(id = id, name = name, extras = extras)
}
