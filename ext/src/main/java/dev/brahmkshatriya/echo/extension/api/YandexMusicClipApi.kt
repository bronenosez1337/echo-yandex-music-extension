package dev.brahmkshatriya.echo.extension.api

import dev.brahmkshatriya.echo.common.helpers.ContinuationCallback.Companion.await
import dev.brahmkshatriya.echo.extension.mapping.obj
import dev.brahmkshatriya.echo.extension.mapping.text
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonPrimitive
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.IOException

internal class YandexMusicClipApi(http: OkHttpClient) {
    private val playerHttp = http.newBuilder()
        .followRedirects(false).followSslRedirects(false)
        .cookieJar(okhttp3.CookieJar.NO_COOKIES).build()

    suspend fun streams(playerId: String, token: String): List<ClipStream> =
        fetch(playerRequest(playerId, token), "player")

    class ClipStream(val url: String, val format: String)

    private suspend fun fetch(request: Request, route: String): List<ClipStream> = try {
        playerHttp.newCall(request).await().use { response ->
            val json = if (!response.isSuccessful) null else try {
                Json.parseToJsonElement(response.body.string()) as? JsonObject
            } catch (_: kotlinx.serialization.SerializationException) {
                null
            }
            val items = sources(json)
            if (CLIP_DIAGNOSTICS_ENABLED) {
                println("YandexMusicClip: route=$route HTTP=${response.code} sources=${items.size} ${diagnostics(json)}")
                println("YandexMusicClip: streamShape=${streamShape(json)}")
            }
            items
        }
    } catch (_: IOException) {
        if (CLIP_DIAGNOSTICS_ENABLED) println("YandexMusicClip: route=$route network_error sources=0")
        emptyList()
    }

    companion object {
        private val idPattern = Regex("[A-Za-z0-9_-]{1,128}")
        fun validPlayerId(id: String) = id.matches(idPattern)

        fun playerRequest(playerId: String, token: String): Request {
            require(validPlayerId(playerId)) { "Invalid clip player identifier" }
            require(token.isNotBlank()) { "Sign in to Yandex Music to play clips" }
            val url = "https://frontend.vh.yandex.ru/".toHttpUrl().newBuilder()
                .addPathSegment("player").addPathSegment("$playerId.json")
                .addQueryParameter("service", "ya-music")
                .addQueryParameter("from", "ya-music")
                .addQueryParameter("vpuid", java.util.UUID.randomUUID().toString())
                .build()
            // Match the stock client on my OnePlus used for this playback experiment.
            return Request.Builder().url(url)
                .header("Authorization", "OAuth $token")
                .header("User-Agent", "ru.yandex.music/2026.12.1 #176gpr (Linux;Android 17) AndroidXMedia3/1.6.1")
                .build()
        }

        private fun content(response: JsonObject?): JsonObject? =
            (response?.obj("player") ?: response?.obj("data")?.obj("player") ?: response)?.obj("content")

        private fun JsonObject.urlField(key: String): String? =
            (get(key) as? JsonPrimitive)?.takeIf { it.isString }?.content?.takeIf { it.isNotBlank() }

        private fun urlFormat(value: String): String = when (
            value.toHttpUrlOrNull()?.encodedPath?.substringAfterLast('.')?.lowercase()
        ) {
            "m3u8" -> "hls"
            "mpd" -> "dash"
            "mp4" -> "mp4"
            else -> "unknown"
        }

        private val shapeKeys = setOf(
            "options", "url", "urls", "content_url", "stream_type", "type", "format", "protocol",
            "streams", "sources", "source", "manifest", "manifest_url", "hls", "dash", "mp4",
            "data", "config", "drm", "drmConfig", "codec", "quality", "audio", "video", "error",
        )

        fun streamShape(response: JsonObject?): String {
            val streams = content(response)?.get("streams") ?: return "missing"
            // Bound traversal and never emit unknown JSON keys: those can contain identifiers or URLs.
            var budget = 48
            fun shape(value: JsonElement, depth: Int): String {
                if (budget-- <= 0) return "omitted"
                return when (value) {
                    JsonNull -> "null"
                    is JsonObject -> "object(${value.size})" + if (depth == 0) "" else {
                        val known = value.entries.filter { it.key in shapeKeys }.sortedBy { it.key }
                        (known.take(12).map { (key, child) -> "$key:${shape(child, depth - 1)}" } +
                            listOfNotNull((value.size - known.size).takeIf { it > 0 }?.let { "otherFields:$it" }) +
                            listOfNotNull((known.size - 12).takeIf { it > 0 }?.let { "omittedFields:$it" }))
                            .joinToString(",", "{", "}")
                    }
                    is JsonArray -> "array(${value.size})" + if (depth == 0) "" else
                        value.take(4).map { shape(it, depth - 1) }.joinToString(",", "[", "]")
                    is JsonPrimitive -> when {
                        value.isString -> "string"
                        value.content == "true" || value.content == "false" -> "boolean"
                        else -> "number"
                    }
                }
            }
            return shape(streams, 5)
        }

        fun diagnostics(response: JsonObject?): String {
            val content = content(response)
            val streams = (content?.get("streams") as? JsonArray).orEmpty()
            val rows = streams.filterIsInstance<JsonObject>()
            val streamUrls = rows.mapNotNull { it.urlField("url") }
            val mainUrl = content?.urlField("content_url")
            val formats = (streamUrls + listOfNotNull(mainUrl)).map(::urlFormat)
            val declared = rows.mapNotNull { it.text("stream_type") ?: it.text("type") }.map {
                when (it.lowercase()) {
                    "hls", "m3u8" -> "hls"
                    "dash", "mpd" -> "dash"
                    "mp4" -> "mp4"
                    else -> "unknown"
                }
            }
            fun labels(items: List<String>) = items.distinct().sorted().joinToString(",").ifEmpty { "none" }
            return "json=${response != null} content=${content != null} streams=${streams.size} " +
                "streamUrls=${streamUrls.size} contentUrl=${mainUrl != null} " +
                "urlFormats=${labels(formats)} declaredFormats=${labels(declared)}"
        }

        fun sources(response: JsonObject?): List<ClipStream> {
            val content = content(response) ?: return emptyList()
            val urls = (content["streams"] as? JsonArray).orEmpty()
                .mapNotNull { (it as? JsonObject)?.text("url") } + listOfNotNull(content.text("content_url"))
            return urls.mapNotNull { value ->
                val url = value.toHttpUrlOrNull()?.takeIf {
                    it.isHttps && it.username.isEmpty() && it.password.isEmpty()
                } ?: return@mapNotNull null
                val format = urlFormat(url.toString()).takeUnless { it == "unknown" } ?: return@mapNotNull null
                ClipStream(url.toString(), format)
            }.distinctBy { it.url }
        }
    }
}
