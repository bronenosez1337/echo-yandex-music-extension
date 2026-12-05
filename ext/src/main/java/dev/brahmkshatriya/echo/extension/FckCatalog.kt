package dev.brahmkshatriya.echo.extension

import dev.brahmkshatriya.echo.common.models.Album
import dev.brahmkshatriya.echo.common.models.Artist
import dev.brahmkshatriya.echo.common.models.Track
import dev.brahmkshatriya.echo.extension.mapping.*
import kotlinx.serialization.json.*
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import java.util.Locale

internal class FckCatalog(
    val audio: Map<String, HttpUrl> = emptyMap(),
    private val durations: Map<String, Long> = emptyMap(),
    private val patches: Map<String, Map<String, JsonObject>> = emptyMap(),
) {
    fun patch(type: String, id: String) = patches[type]?.get(id.substringBefore(':'))

    fun matches(type: String, query: String, limit: Int = 12): List<Pair<String, String>> {
        val words = query.lowercase(Locale.ROOT).split(Regex("\\s+")).filter(String::isNotBlank)
        if (query.length < 2 || words.isEmpty()) return emptyList()
        return patches[type].orEmpty().asSequence().mapNotNull { (id, row) ->
            val name = row.text(if (type == "artists") "name" else "title") ?: return@mapNotNull null
            (id to name).takeIf { words.all { name.lowercase(Locale.ROOT).contains(it) } }
        }.take(limit).toList()
    }

    fun artist(item: Artist): Artist {
        val row = patch("artists", item.id) ?: return item
        return item.copy(name = row.text("name") ?: item.name,
            cover = image(row.text("coverUri") ?: row.obj("cover")?.text("uri")) ?: item.cover)
    }

    private fun artists(row: JsonObject?, original: List<Artist>): List<Artist> =
        ((row?.get("artists") as? JsonArray)?.mapNotNull { (it as? JsonObject)?.toSearchArtist() }
            ?.takeIf { it.isNotEmpty() } ?: original).map(::artist)

    fun album(item: Album): Album {
        val row = patch("albums", item.id)
        return item.copy(title = row?.text("title") ?: item.title,
            cover = image(row?.text("coverUri")) ?: item.cover, artists = artists(row, item.artists))
    }

    fun track(item: Track, alternative: Boolean = false, albumContext: Album? = item.album): Track {
        val id = item.id.substringBefore(':')
        val row = trackPatch(id, albumContext)
        val restored = alternative && item.isPlayable is Track.Playable.No
        return item.copy(title = row?.text("title") ?: item.title,
            cover = image(row?.text("coverUri")) ?: item.cover,
            artists = artists(row, item.artists), album = item.album?.let(::album),
            duration = item.duration ?: row?.text("durationMs")?.toLongOrNull() ?: durations[id],
        ).let { if (restored) markRestored(it, durations[id]) else it }

    }

    private fun trackPatch(id: String, album: Album?): JsonObject? {
        val embedded = volumeRows(album?.id.orEmpty()).firstOrNull { it.text("id") == id }
        val global = patch("tracks", id)
        return if (embedded == null) global else JsonObject(embedded + global.orEmpty())
    }

    private fun markRestored(item: Track, duration: Long?): Track = item.copy(
        isPlayable = Track.Playable.Yes,
        duration = duration ?: item.duration,
        subtitle = (item.artists.map { it.name } + "Восстановлено").joinToString(" · "),
    )

    private fun volumeRows(id: String): List<JsonObject> = (patch("albums", id)?.get("volumes") as? JsonArray)
        .orEmpty().flatMap { (it as? JsonArray).orEmpty().filterIsInstance<JsonObject>() }

    fun volumes(id: String): List<String>? = (patch("albums", id)?.get("volumes") as? JsonArray)
        ?.flatMap { disc -> (disc as? JsonArray).orEmpty().mapNotNull { (it as? JsonObject)?.text("id")?.takeIf(::numeric) } }
        ?.takeIf { it.isNotEmpty() }

    fun restoredTrack(id: String, album: Album? = null): Track? {
        if (id !in audio) return null
        val row = trackPatch(id, album) ?: return null
        return markRestored(track(JsonObject(row + ("id" to JsonPrimitive(id))).toSearchTrack(false, album) ?: return null), durations[id])
    }

    fun restoredAlbum(id: String): Album? {
        val row = patch("albums", id) ?: return null
        val ids = volumes(id) ?: return null
        if (ids.none { it in audio }) return null
        return (JsonObject(row + ("id" to JsonPrimitive(id))).toSearchAlbum() ?: return null)
            .copy(trackCount = ids.size.toLong(), isSaveable = false)
    }

    companion object {
        private fun numeric(id: String) = id.isNotEmpty() && id.all { it in '0'..'9' }
        private const val BASE = "raw.githubusercontent.com/Hazzz895/FckCensorData/"
        private val paths = listOf("main/tracks/", "refs/heads/main/tracks/")

        fun parse(root: JsonObject): FckCatalog? {
            val sources = (root["sources"] as? JsonArray)?.filterIsInstance<JsonObject>() ?: return null
            val audio = linkedMapOf<String, HttpUrl>()
            val durations = mutableMapOf<String, Long>()
            val patches = listOf("tracks", "albums", "artists").associateWith { linkedMapOf<String, JsonObject>() }
            // The published catalog has shared entries and v2-only overrides. Earlier sources win.
            for (source in sources) {
                patches.forEach { (type, output) ->
                    source.obj(type)?.forEach { (id, row) ->
                        if (numeric(id) && row is JsonObject) output[id] = JsonObject(row + output[id].orEmpty())
                    }
                }
                (source["tracksStorages"] as? JsonArray).orEmpty().filterIsInstance<JsonObject>().forEach { storage ->
                    fun add(id: String, target: String, row: JsonObject?) {
                        if (!numeric(id)) return
                        val raw = if (numeric(target)) storage.text("urlTemplate")?.replace("%%", target) else target
                        val url = raw?.removePrefix("https://") ?: return
                        val prefix = paths.map { BASE + it }.firstOrNull { url.startsWith(it) } ?: return
                        if (numeric(url.removePrefix(prefix))) "https://$url".toHttpUrlOrNull()?.let { if (audio.putIfAbsent(id, it) == null) row?.text("durationMs")?.toLongOrNull()?.takeIf { ms -> ms > 0 }?.let { ms -> durations[id] = ms } }
                    }
                    (storage["trackIds"] as? JsonArray).orEmpty().forEach { value ->
                        val id = (value as? JsonObject)?.text("id") ?: (value as? JsonPrimitive)?.contentOrNull
                        if (id != null) add(id, id, value as? JsonObject)
                    }
                    storage.obj("tracks")?.forEach { (id, value) ->
                        val target = (value as? JsonObject)?.text("url") ?: (value as? JsonPrimitive)?.contentOrNull
                        if (target != null) add(id, target, value as? JsonObject)
                    }
                }
            }
            return FckCatalog(audio, durations, patches)
        }
    }
}
