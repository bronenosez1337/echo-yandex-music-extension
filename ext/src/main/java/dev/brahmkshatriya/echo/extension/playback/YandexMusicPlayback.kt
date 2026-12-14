package dev.brahmkshatriya.echo.extension.playback

import dev.brahmkshatriya.echo.extension.i18n.TextKey
import dev.brahmkshatriya.echo.extension.i18n.MenuLocalization.text
import dev.brahmkshatriya.echo.common.helpers.ContinuationCallback.Companion.await
import dev.brahmkshatriya.echo.common.models.Streamable
import dev.brahmkshatriya.echo.common.models.Streamable.Media.Companion.toServerMedia
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import org.xml.sax.InputSource
import java.io.IOException
import java.io.InputStream
import java.nio.ByteBuffer
import javax.crypto.Cipher
import javax.crypto.CipherInputStream
import javax.crypto.spec.IvParameterSpec
import java.io.StringReader
import java.security.MessageDigest
import javax.crypto.Mac
import javax.crypto.spec.SecretKeySpec
import javax.xml.parsers.DocumentBuilderFactory

internal class YandexMusicPlayback(private val http: OkHttpClient) {
    private data class Option(val bitrate: Int, val url: HttpUrl, val direct: Boolean)

    suspend fun qualities(token: String, trackId: String): List<Streamable> =
        options(token, trackId).map { option ->
            Streamable.server(
                id = "mp3:$trackId:${option.bitrate}",
                quality = option.bitrate,
                title = text(TextKey.MP3_QUALITY, option.bitrate),
                extras = mapOf("trackId" to trackId),
            )
        }.let { mp3 ->
            if (losslessFile(token, trackId) == null) mp3 else listOf(
                Streamable.server("flac:$trackId", Int.MAX_VALUE, text(TextKey.FLAC_QUALITY), mapOf("trackId" to trackId)),
            ) + mp3
        }

    suspend fun resolve(token: String, streamable: Streamable): Streamable.Media {
        val trackId = requireNotNull(streamable.extras["trackId"]) { "Missing track ID" }
        if (streamable.id == "flac:$trackId") {
            val file = losslessFile(token, trackId) ?: error("FLAC is no longer available for this track")
            if (file.key == null) return file.url.toString().toServerMedia()
            val provider = Streamable.InputProvider { position, _ -> openLossless(file, position) }
            return Streamable.Media.Server(listOf(Streamable.Source.Raw(provider, streamable.id)), false)
        }
        // Download-info URLs are short-lived. Look up the selected bitrate again at playback time.
        val option = options(token, trackId).firstOrNull { it.bitrate == streamable.quality }
            ?: error("Selected streaming quality is no longer available")
        val url = if (option.direct) option.url else {
            val request = Request.Builder().url(option.url).build()
            signedUrl(read(request, "stream resolution"))
        }
        return url.toString().toServerMedia()
    }

    private suspend fun losslessFile(token: String, trackId: String): LosslessFile? {
        val ts = System.currentTimeMillis() / 1000
        val mac = Mac.getInstance("HmacSHA256").apply {
            init(SecretKeySpec(FILE_INFO_SIGN_KEY.toByteArray(Charsets.UTF_8), algorithm))
        }
        val message = "$ts${trackId}lossless${FILE_CODECS.replace(",", "")}encraw"
        val sign = java.util.Base64.getEncoder().withoutPadding().encodeToString(mac.doFinal(message.toByteArray(Charsets.UTF_8)))
        val url = "https://api.music.yandex.net/get-file-info".toHttpUrl().newBuilder()
            .addQueryParameter("ts", ts.toString())
            .addQueryParameter("trackId", trackId)
            .addQueryParameter("quality", "lossless")
            .addQueryParameter("codecs", FILE_CODECS)
            .addQueryParameter("transports", "encraw")
            .addQueryParameter("sign", sign)
            .build()
        val request = Request.Builder().url(url)
            .header("Authorization", "OAuth $token")
            .header("X-Yandex-Music-Client", FILE_INFO_CLIENT)
            .build()
        return try {
            http.newCall(request).await().use { response ->
                if (!response.isSuccessful) return unavailable("HTTP ${response.code}")
                parseLosslessFile(response.body.string())
            }
        } catch (_: IOException) {
            unavailable("network error")
        } catch (_: kotlinx.serialization.SerializationException) {
            unavailable("invalid JSON")
        }
    }

    internal data class LosslessFile(val url: HttpUrl, val key: ByteArray?)

    internal fun parseLosslessFile(body: String): LosslessFile? {
        val payload = Json.parseToJsonElement(body) as? JsonObject
        val result = payload?.get("result") as? JsonObject
        val info = result?.get("downloadInfo") as? JsonObject ?: return unavailable("missing downloadInfo")
        if (info.text("quality") != "lossless") return unavailable("API did not return lossless quality")
        if (info.text("codec") !in setOf("flac", "flac-mp4")) return unavailable("API did not return a FLAC codec")
        val key = info.text("key")?.takeIf { it.isNotBlank() }?.let {
            if (it.length !in setOf(32, 48, 64)) return unavailable("invalid encryption key length")
            try { it.hexToByteArray() } catch (_: IllegalArgumentException) { return unavailable("invalid encryption key format") }
        }
        val transport = info.text("transport")
        if (transport !in setOf(null, "raw", "encraw")) return unavailable("unsupported transport")
        if (transport == "encraw" && key == null) return unavailable("encraw without an encryption key")
        val alternatives = (info["urls"] as? JsonArray).orEmpty()
        val url = sequenceOf(info.text("url"))
            .plus(alternatives.asSequence().map { (it as? JsonPrimitive)?.contentOrNull })
            .mapNotNull { it?.toHttpUrlOrNull()?.takeIf { url -> url.isYandexMediaUrl() } }
            .firstOrNull() ?: return unavailable("missing or rejected CDN URL")
        return LosslessFile(url, key)
    }

    private fun unavailable(reason: String): Nothing? {
        java.util.logging.Logger.getLogger("YandexMusicPlayback").info("FLAC unavailable: $reason")
        return null
    }

    private suspend fun openLossless(file: LosslessFile, position: Long): Pair<InputStream, Long> {
        require(position >= 0)
        val start = position - position % 16
        val request = Request.Builder().url(file.url).header("Accept-Encoding", "identity").apply {
            if (start > 0) header("Range", "bytes=$start-")
        }.build()
        val response = http.newCall(request).await()
        try {
            if (!response.isSuccessful || (start > 0 && response.code != 206) ||
                (response.code == 206 && response.header("Content-Range")?.startsWith("bytes $start-") != true)
            ) throw IOException("FLAC stream request failed (HTTP ${response.code})")
            val offset = (position - start).toInt()
            val input = CipherInputStream(response.body.byteStream(), losslessCipher(requireNotNull(file.key), start))
            repeat(offset) { if (input.read() < 0) throw IOException("FLAC seek beyond end of stream") }
            val size = response.body.contentLength()
            return input to if (size < 0) -1 else size - offset
        } catch (e: Exception) {
            response.close()
            throw e
        }
    }

    internal fun losslessCipher(key: ByteArray, alignedPosition: Long): Cipher {
        val iv = ByteBuffer.allocate(16).putLong(8, alignedPosition / 16).array()
        return Cipher.getInstance("AES/CTR/NoPadding").apply {
            init(Cipher.DECRYPT_MODE, SecretKeySpec(key, "AES"), IvParameterSpec(iv))
        }
    }

    private suspend fun options(token: String, trackId: String): List<Option> {
        val url = "https://api.music.yandex.net/tracks/".toHttpUrl().newBuilder()
            .addPathSegment(trackId).addPathSegment("download-info").build()
        val request = Request.Builder().url(url).header("Authorization", "OAuth $token").build()
        val payload = Json.parseToJsonElement(read(request, "stream lookup")) as? JsonObject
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

    private suspend fun read(request: Request, operation: String): String =
        http.newCall(request).await().use { response ->
            check(response.isSuccessful) { "Yandex Music $operation failed (HTTP ${response.code})" }
            response.body.string()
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

    private fun HttpUrl.isYandexMediaUrl() = isHttps && port == 443 &&
        username.isEmpty() && password.isEmpty() && host.endsWith(".yandex.net")

    private fun JsonObject.text(key: String) = (get(key) as? JsonPrimitive)?.contentOrNull

    private companion object {
        val TS_SEGMENT = Regex("[A-Za-z0-9._~=-]+")
        // Match the Android client and codec order used by the reference downloader.
        const val FILE_CODECS = "flac,flac-mp4,mp3,aac,he-aac,aac-mp4,he-aac-mp4"
        const val FILE_INFO_CLIENT = "YandexMusicAndroid/24023621"
        const val FILE_INFO_SIGN_KEY = "p93jhgh689SBReK6ghtw62"
        const val SIGN_PREFIX = "XGRlBW9FXlekgbPrRHuSiA"
    }
}
