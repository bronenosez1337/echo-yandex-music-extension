package dev.brahmkshatriya.echo.extension.mapping

import dev.brahmkshatriya.echo.common.models.Album
import dev.brahmkshatriya.echo.common.models.Artist
import dev.brahmkshatriya.echo.common.models.ImageHolder.Companion.toImageHolder
import dev.brahmkshatriya.echo.common.models.Playlist
import dev.brahmkshatriya.echo.common.models.QuickSearchItem
import dev.brahmkshatriya.echo.common.models.Track
import dev.brahmkshatriya.echo.common.models.User
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

internal fun JsonObject.toSearchArtist(): Artist? {
    val id = text("id") ?: return null
    val name = text("name") ?: return null
    return Artist(id, name, cover = image(obj("cover")?.text("uri")),
        isRadioSupported = false, isFollowable = true, isSaveable = false, isShareable = false)
}

internal fun JsonObject.toSearchAlbum(): Album? {
    val id = text("id") ?: return null
    val title = text("title") ?: return null
    return Album(id, title, cover = image(text("coverUri")), artists = searchArtists(),
        trackCount = text("trackCount")?.toLongOrNull(), isRadioSupported = false,
        isSaveable = true, isShareable = false)
}

internal fun JsonObject.toSearchPlaylist(fallbackUid: String? = null): Playlist? {
    val uid = text("uid") ?: obj("owner")?.text("uid") ?: fallbackUid ?: return null
    val kind = text("kind") ?: return null
    val title = text("title") ?: return null
    return Playlist("$uid:$kind", title, isEditable = false, cover = image(obj("cover")?.text("uri") ?: text("ogImage")),
        trackCount = text("trackCount")?.toLongOrNull(), isRadioSupported = false,
        isSaveable = true, isShareable = false)
}

private fun JsonObject.searchArtists() = (get("artists") as? JsonArray).orEmpty()
    .mapNotNull { (it as? JsonObject)?.toSearchArtist() }

internal fun image(uri: String?) = uri?.takeIf { it.isNotBlank() }?.replace("%%", "400x400")
    ?.let { if ("://" in it) it else "https://${it.removePrefix("//")}" }
    ?.toHttpUrlOrNull()?.takeIf { it.isHttps }?.toString()?.toImageHolder()

internal fun JsonObject.obj(key: String) = get(key) as? JsonObject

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
        isExplicit = text("explicit") == "true",
        isPlayable = if (text("available") == "false") Track.Playable.No("Track unavailable")
        else Track.Playable.Yes,
        isRadioSupported = true,
        isSaveable = false,
        isLikeable = isLikeable,
        isHideable = false,
        isShareable = false,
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
