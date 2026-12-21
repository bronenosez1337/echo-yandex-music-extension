package dev.brahmkshatriya.echo.extension.clients

import dev.brahmkshatriya.echo.extension.i18n.TextKey
import dev.brahmkshatriya.echo.extension.i18n.MenuLocalization.text
import dev.brahmkshatriya.echo.common.clients.LoginClient
import dev.brahmkshatriya.echo.common.helpers.WebViewRequest
import dev.brahmkshatriya.echo.common.models.ImageHolder.Companion.toImageHolder
import dev.brahmkshatriya.echo.common.models.NetworkRequest
import dev.brahmkshatriya.echo.common.models.User
import dev.brahmkshatriya.echo.extension.api.YandexMusicOAuth
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import java.security.SecureRandom
import dev.brahmkshatriya.echo.extension.api.YandexMusicApi
import dev.brahmkshatriya.echo.extension.mapping.toUser
import dev.brahmkshatriya.echo.extension.session.YandexMusicSession

internal class YandexMusicLoginClient(
    private val api: YandexMusicApi,
    private val session: YandexMusicSession,
) : LoginClient.CustomInput, LoginClient.WebView {
    override val forms get() = listOf(
        LoginClient.Form(
            key = "oauth",
            label = text(TextKey.OAUTH_FORM),
            icon = LoginClient.InputField.Type.Password,
            inputFields = listOf(LoginClient.InputField(
                type = LoginClient.InputField.Type.Password,
                key = YandexMusicSession.TOKEN,
                label = text(TextKey.OAUTH_TOKEN),
                isRequired = true,
            )),
        ),
    )

    override suspend fun onLogin(key: String, data: Map<String, String?>): List<User> {
        val token = when (key) {
            "oauth" -> data[YandexMusicSession.TOKEN]?.trim().orEmpty()
            else -> error("Unknown login method")
        }
        return loginWithToken(token)
    }

    private suspend fun loginWithToken(token: String): List<User> {
        require(token.isNotEmpty() && token.all { it in '!'..'~' }) { text(TextKey.INVALID_OAUTH_TOKEN) }
        val user = api.signIn(token).toUser(extras = mapOf(YandexMusicSession.TOKEN to token))
        return listOf(user.copy(cover = api.profile.avatarUrl(token)?.toImageHolder()))
    }

    override val webViewRequest: WebViewRequest<List<User>>
        get() = implicitLoginRequest()

    private fun implicitLoginRequest(): WebViewRequest<List<User>> {
        val state = ByteArray(32).also(SecureRandom()::nextBytes).toHexString()
        val callback = Regex("^https://music\\.yandex\\.ru/#(?:[^#]+)$")
        return object : WebViewRequest.Headers<List<User>> {
            override val initialUrl = NetworkRequest(YandexMusicOAuth.implicitAuthorizationUrl(state), headers = mapOf(
                "User-Agent" to "Mozilla/5.0 (Linux; Android 10; K) AppleWebKit/537.36 " +
                    "(KHTML, like Gecko) Chrome/158.0.0.0 Mobile Safari/537.36",
            ))
            override val stopUrlRegex = callback
            override val interceptUrlRegex = callback
            override val dontCache = true
            override val maxTimeout = 10 * 60 * 1000L

            override suspend fun onStop(requests: List<NetworkRequest>): List<User> {
                val fragment = requests.lastOrNull { callback.matches(it.url) }?.url?.substringAfter('#')
                    ?: error("Missing Yandex OAuth redirect fragment")
                val params = "https://music.yandex.ru/?$fragment".toHttpUrlOrNull()
                    ?: error("Invalid Yandex OAuth redirect fragment")
                check(params.queryParameterValues("state") == listOf(state)) { "Invalid Yandex OAuth state" }
                check(params.queryParameterValues("error").isEmpty()) { "Yandex OAuth authorization was not granted" }
                val token = params.queryParameterValues("access_token").singleOrNull()?.takeIf { it.isNotBlank() }
                    ?: error("Missing Yandex OAuth token")
                return loginWithToken(token)
            }
        }
    }

    override fun setLoginUser(user: User?) { session.user = user }
    override suspend fun getCurrentUser(): User? = session.user?.copy(extras = emptyMap())
}
