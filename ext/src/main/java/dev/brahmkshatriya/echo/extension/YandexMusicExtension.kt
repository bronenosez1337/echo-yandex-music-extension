package dev.brahmkshatriya.echo.extension

import dev.brahmkshatriya.echo.common.clients.ExtensionClient
import dev.brahmkshatriya.echo.common.clients.LoginClient
import dev.brahmkshatriya.echo.common.clients.SearchFeedClient
import dev.brahmkshatriya.echo.common.helpers.ContinuationCallback.Companion.await
import dev.brahmkshatriya.echo.common.models.Feed
import dev.brahmkshatriya.echo.common.models.Shelf
import dev.brahmkshatriya.echo.common.models.User
import dev.brahmkshatriya.echo.common.settings.Setting
import dev.brahmkshatriya.echo.common.settings.Settings
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import okhttp3.OkHttpClient
import okhttp3.Request

class YandexMusicExtension : ExtensionClient, LoginClient.CustomInput, SearchFeedClient {


    private fun JsonObject.text(key: String) = (get(key) as? JsonPrimitive)?.contentOrNull
    override suspend fun loadSearchFeed(query: String): Feed<Shelf> {
        TODO("Not yet implemented")
    }

///region LoginClient.CustomInput

    private val http = OkHttpClient.Builder().followRedirects(false).build()
    private var currentUser: User? = null


    override val forms = listOf(
        LoginClient.Form(
            key = "oauth",
            label = "Yandex Music OAuth token",
            icon = LoginClient.InputField.Type.Password,
            inputFields = listOf(LoginClient.InputField(
                type = LoginClient.InputField.Type.Password,
                key = TOKEN,
                label = "OAuth token",
                isRequired = true,
            )),
        ),
    )

    override suspend fun onLogin(key: String, data: Map<String, String?>): List<User> {
        require(key == "oauth")
        val token = data[TOKEN]?.trim().orEmpty()
        require(token.isNotEmpty() && token.all { it in '!'..'~' }) { "Enter a valid OAuth token" }
        val request = Request.Builder()
            .url("https://api.music.yandex.net/account/status")
            .header("Authorization", "OAuth $token")
            .build()
        val account = http.newCall(request).await().use { response ->
            check(response.isSuccessful) { "Yandex Music sign-in failed (HTTP ${response.code})" }
            val body = response.body.string()
            val result = (Json.parseToJsonElement(body) as? JsonObject)?.get("result") as? JsonObject
            result?.get("account") as? JsonObject ?: error("Yandex Music returned no account")
        }
        val id = account.text("uid") ?: error("Yandex Music returned no account ID")
        val name = account.text("displayName")?.takeIf { it.isNotBlank() }
            ?: account.text("login")?.takeIf { it.isNotBlank() } ?: "Yandex Music"
        return listOf(User(id = id, name = name, extras = mapOf(TOKEN to token)))
    }

    override fun setLoginUser(user: User?) { currentUser = user }
    override suspend fun getCurrentUser(): User? = currentUser?.copy(extras = emptyMap())
    override suspend fun getSettingItems(): List<Setting> = emptyList()
    override fun setSettings(settings: Settings) = Unit



    private companion object { const val TOKEN = "token" }

///endregion

}
