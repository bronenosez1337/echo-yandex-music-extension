package dev.brahmkshatriya.echo.extension.playback

import dev.brahmkshatriya.echo.extension.i18n.TextKey
import dev.brahmkshatriya.echo.extension.i18n.MenuLocalization.text
import dev.brahmkshatriya.echo.common.models.Streamable
import dev.brahmkshatriya.echo.common.models.Streamable.Media.Companion.toServerMedia
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import dev.brahmkshatriya.echo.extension.api.YandexMusicPlaybackApi
import dev.brahmkshatriya.echo.extension.api.YandexMusicTransport
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.OkHttpClient
import org.xml.sax.InputSource
import java.io.StringReader
import java.security.MessageDigest
import javax.xml.parsers.DocumentBuilderFactory

internal class YandexMusicPlayback(
    http: OkHttpClient,
    losslessSignKey: String = YandexMusicPlaybackApi.FILE_INFO_SIGN_KEY,
) {
    private val api = YandexMusicPlaybackApi(YandexMusicTransport(http), losslessSignKey)
    private val lossless = YandexMusicLosslessPlayback(http, api)

    private data class Option(val bitrate: Int, val url: HttpUrl, val direct: Boolean)

    suspend fun qualities(token: String, trackId: String, userUid: String? = null): List<Streamable> =
        options(token, trackId).map { option ->
            Streamable.server(
                id = "mp3:$trackId:${option.bitrate}",
                quality = option.bitrate,
                title = text(TextKey.MP3_QUALITY, option.bitrate),
                extras = mapOf("trackId" to trackId),
            )
        }.let { mp3 ->
            if (lossless.getDownloadInfo(token, trackId, userUid) == null) mp3 else listOf(
                Streamable.server("flac:$trackId", Int.MAX_VALUE, text(TextKey.FLAC_QUALITY), mapOf("trackId" to trackId)),
            ) + mp3
        }

    suspend fun resolve(token: String, streamable: Streamable, userUid: String? = null): Streamable.Media {
        val trackId = requireNotNull(streamable.extras["trackId"]) { "Missing track ID" }
        if (streamable.id == "flac:$trackId") {
            val file = lossless.getDownloadInfo(token, trackId, userUid) ?: error("FLAC is no longer available for this track")
            return lossless.createMedia(file, streamable.id, token)
        }
        // Download-info URLs are short-lived. Look up the selected bitrate again at playback time.
        val option = options(token, trackId).firstOrNull { it.bitrate == streamable.quality }
            ?: error("Selected streaming quality is no longer available")
        val url = if (option.direct) option.url else {
            signedUrl(api.legacyDownloadInfo(option.url))
        }
        return url.toString().toServerMedia()
    }

    private suspend fun options(token: String, trackId: String): List<Option> {
        val payload = Json.parseToJsonElement(api.downloadInfo(token, trackId)) as? JsonObject
        val rows = payload?.get("result") as? JsonArray ?: error("Yandex Music returned no stream list")
        return rows.mapNotNull { row ->
            val item = row as? JsonObject ?: return@mapNotNull null
            if (item.text("codec") != "mp3" || item.text("preview") != "false") return@mapNotNull null
            val bitrate = item.text("bitrateInKbps")?.toIntOrNull()?.takeIf { it > 0 }
                ?: return@mapNotNull null
            val link = item.text("downloadInfoUrl")?.toHttpUrlOrNull()?.takeIf { it.isYandexMediaUrl() }
                ?: return@mapNotNull null
            Option(bitrate, link, item.text("direct") == "true")
        }.distinctBy { it.bitrate }.sortedByDescending { it.bitrate }
    }

    internal fun signedUrl(xml: String): HttpUrl {
        require(!xml.contains("<!DOCTYPE")) { "Unexpected document type in stream response" }
        val factory = DocumentBuilderFactory.newInstance().apply { isExpandEntityReferences = false }
        val document = factory.newDocumentBuilder().parse(InputSource(StringReader(xml)))
        fun field(name: String): String = document.getElementsByTagName(name).item(0)
            ?.textContent?.takeIf { it.isNotBlank() } ?: error("Missing $name in stream response")
        val host = field("host")
        val path = field("path")
        val timestamp = field("ts").trim()
        require(path.startsWith('/')) { "Invalid path in stream response" }
        // The CDN treats ts as an opaque path segment, not a decimal timestamp.
        require(TS_SEGMENT.matches(timestamp) && timestamp != "." && timestamp != "..") {
            "Invalid ts segment in stream response"
        }
        // Legacy download-info protocol: sign the path with the salt returned by the server.
        val signature = MessageDigest.getInstance("MD5")
            .digest((SIGN_PREFIX + path.drop(1) + field("s")).toByteArray(Charsets.UTF_8))
            .joinToString("") { "%02x".format(it) }
        return HttpUrl.Builder().scheme("https").host(host)
            .encodedPath("/get-mp3/$signature/$timestamp$path").build()
            .also { require(it.isYandexMediaUrl()) { "Unexpected stream host" } }
    }

    private fun JsonObject.text(key: String) = (get(key) as? JsonPrimitive)?.contentOrNull

    private companion object {
        val TS_SEGMENT = Regex("[A-Za-z0-9._~=-]+")
        const val SIGN_PREFIX = "XGRlBW9FXlekgbPrRHuSiA"
    }
}

internal fun HttpUrl.isYandexMediaUrl() = isHttps && port == 443 &&
    username.isEmpty() && password.isEmpty() && host.endsWith(".yandex.net")
