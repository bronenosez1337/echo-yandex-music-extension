package dev.brahmkshatriya.echo.extension.mapping

import dev.brahmkshatriya.echo.common.models.Radio
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject

internal fun JsonObject.objects(key: String): List<JsonObject> =
    (this[key] as? JsonArray).orEmpty().mapNotNull { it as? JsonObject }

internal fun JsonObject.radioTracks(isLikeable: Boolean) = objects("sequence")
    .mapNotNull { it.obj("track") }
    .filter { it.text("available") != "false" }
    .mapNotNull { it.toSearchTrack(isLikeable) }

internal fun JsonObject.stationSeed(): String? {
    val id = obj("id") ?: return null
    val type = id.text("type")?.takeIf { it.isNotBlank() } ?: return null
    val tag = id.text("tag")?.takeIf { it.isNotBlank() } ?: return null
    return "$type:$tag"
}

internal fun JsonObject.recommendedStations(): List<Radio> = objects("stations").mapNotNull { row ->
    val station = row.obj("station") ?: return@mapNotNull null
    val seed = station.stationSeed() ?: return@mapNotNull null
    val title = listOf(row.text("customName"), row.text("rupTitle"), station.text("name"))
        .firstOrNull { !it.isNullOrBlank() } ?: return@mapNotNull null
    val cover = station.text("fullImageUrl") ?: station.obj("icon")?.text("imageUrl")
    Radio(seed, title, cover = image(cover),
        subtitle = row.text("rupDescription") ?: row.text("explanation"), isShareable = false)
}.distinctBy { it.id }
