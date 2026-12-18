package dev.brahmkshatriya.echo.extension.mapping

import dev.brahmkshatriya.echo.common.models.Radio
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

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

private const val WHEEL_SEEDS = "yandex.wheel.seeds"

internal fun JsonObject.toWaveSuggestions(): List<Radio> = objects("items").mapNotNull { item ->
    if (item.text("type") != "WAVE") return@mapNotNull null
    val data = item.obj("data") ?: return@mapNotNull null
    val wave = data.obj("wave") ?: return@mapNotNull null
    val title = wave.text("name")?.takeIf { it.isNotBlank() } ?: return@mapNotNull null
    val rawSeeds = wave["seeds"] as? JsonArray ?: return@mapNotNull null
    val seeds = rawSeeds.map { seed ->
        (seed as? JsonPrimitive)?.takeIf { it.isString }?.content?.takeIf { it.isNotBlank() }
            ?: return@mapNotNull null
    }
    if (seeds.isEmpty()) return@mapNotNull null
    val encoded = Json.encodeToString(seeds)
    Radio(
        id = "wheel:$encoded",
        title = title,
        subtitle = wave.text("description")?.takeIf { it.isNotBlank() },
        cover = image(data.obj("agent")?.obj("cover")?.text("uri")),
        extras = mapOf(WHEEL_SEEDS to encoded),
        isShareable = false,
    )
}.distinctBy { it.id }

internal fun Radio.wheelSeeds(): List<String>? {
    val encoded = extras[WHEEL_SEEDS] ?: return null
    return try {
        Json.decodeFromString<List<String>>(encoded).takeIf { it.isNotEmpty() && it.none(String::isBlank) }
    } catch (_: SerializationException) {
        null
    }
}
