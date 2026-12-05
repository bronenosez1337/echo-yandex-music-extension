package dev.brahmkshatriya.echo.extension.api

import dev.brahmkshatriya.echo.common.helpers.ContinuationCallback.Companion.await
import dev.brahmkshatriya.echo.extension.mapping.text
import kotlinx.coroutines.delay
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.FormBody
import okhttp3.OkHttpClient
import okhttp3.Request
import java.util.UUID

internal class YandexMusicDeviceAuth(private val http: OkHttpClient) {
    fun implicitAuthorizationUrl(state: String): String {
        check(CLIENT_ID.isNotBlank()) { "Yandex OAuth is not configured" }
        return "https://oauth.yandex.ru/authorize".toHttpUrl().newBuilder()
            .addQueryParameter("response_type", "token")
            .addQueryParameter("client_id", CLIENT_ID)
            .addQueryParameter("redirect_uri", "https://music.yandex.ru/")
            .addQueryParameter("state", state)
            .build().toString()
    }

//    suspend fun authorize(showCode: suspend (String, String) -> Unit): String {
//        check(CLIENT_ID.isNotBlank()) { "Device Flow is not configured. Use the manual OAuth token form." }
//        val (status, code) = post("/device/code", FormBody.Builder()
//            .add("client_id", CLIENT_ID)
//            .add("device_id", UUID.randomUUID().toString().replace("-", "").take(10))
//            .add("device_name", "YandexMusicAPI"))
//        check(status in 200..299) { "Device code request failed (HTTP $status)" }
//        val deviceCode = code.required("device_code", "deviceCode")
//        val userCode = code.required("user_code", "userCode")
//        val verificationUrl = code.required("verification_url", "verificationUrl")
//        val expiry = code.required("expires_in", "expiresIn").toIntOrNull()?.takeIf { it > 0 }
//            ?: error("Invalid device code expiry")
//        var interval = (code?.text("interval")?.toIntOrNull() ?: 5).coerceAtLeast(1).toLong()
//        return withTimeoutOrNull(expiry * 1000L) {
//            showCode(verificationUrl, userCode)
//            var token: String? = null
//            var lastOutcome: String? = null
//            while (token == null) {
//                delay(interval * 1000L)
//                val (pollStatus, result) = post("/token", FormBody.Builder()
//                    .add("grant_type", "device_code").add("code", deviceCode)
//                    .add("client_id", CLIENT_ID).apply {
//                        if (CLIENT_SECRET.isNotBlank()) add("client_secret", CLIENT_SECRET)
//                    })
//                val outcome = when {
//                    pollStatus in 200..299 -> "success response"
//                    result?.text("error") == "authorization_pending" -> "pending"
//                    result?.text("error") == "slow_down" -> "slow down"
//                    else -> "failed"
//                }
//                if (outcome != lastOutcome) {
//                    println("YandexDeviceAuth: POST /token HTTP $pollStatus ($outcome)")
//                    lastOutcome = outcome
//                }
//                when {
//                    pollStatus in 200..299 -> {
//                        token = result.required("access_token", "accessToken")
//                        println("YandexDeviceAuth: token received")
//                    }
//                    result?.text("error") == "authorization_pending" -> Unit
//                    result?.text("error") == "slow_down" -> interval += 5
//                    result?.text("error") == "access_denied" -> error("Device authorization denied")
//                    result?.text("error") == "expired_token" -> error("Device authorization expired")
//                    else -> error("Device token request failed (HTTP $pollStatus)")
//                }
//            }
//            token
//        } ?: error("Device authorization expired")
//    }

//    private suspend fun post(path: String, form: FormBody.Builder): Pair<Int, JsonObject?> {
//        val request = Request.Builder().url("https://oauth.yandex.ru$path").post(form.build()).build()
//        return http.newCall(request).await().use { response ->
//            val root = try {
//                Json.parseToJsonElement(response.body.string()) as? JsonObject
//            } catch (_: SerializationException) {
//                null
//            }
//            response.code to ((root?.get("result") as? JsonObject) ?: root)
//        }
//    }
//
//    private fun JsonObject?.required(snake: String, camel: String): String =
//        (this?.text(snake) ?: this?.text(camel))?.takeIf { it.isNotBlank() }
//            ?: error("Invalid device authorization response: missing $snake")

    private companion object {
        const val CLIENT_ID = "23cabbbdc6cd418abb4b39c32c41195d"
//        const val CLIENT_SECRET = "53bc75238f0c4d08a118e51fe9203300"
    }
}
