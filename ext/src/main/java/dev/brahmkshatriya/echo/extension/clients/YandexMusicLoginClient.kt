package dev.brahmkshatriya.echo.extension.clients

import dev.brahmkshatriya.echo.common.clients.LoginClient
import dev.brahmkshatriya.echo.common.helpers.WebViewClient
import dev.brahmkshatriya.echo.common.helpers.WebViewRequest
import dev.brahmkshatriya.echo.common.models.NetworkRequest
import dev.brahmkshatriya.echo.common.models.User
import dev.brahmkshatriya.echo.common.providers.WebViewClientProvider
import dev.brahmkshatriya.echo.extension.api.YandexMusicDeviceAuth
//import kotlinx.coroutines.CompletableDeferred
//import kotlinx.coroutines.async
//import kotlinx.coroutines.coroutineScope
//import kotlinx.coroutines.launch
//import kotlinx.serialization.json.JsonPrimitive
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okio.ByteString.Companion.toByteString
import java.security.SecureRandom
import dev.brahmkshatriya.echo.extension.api.YandexMusicApi
import dev.brahmkshatriya.echo.extension.mapping.toUser

internal class YandexMusicLoginClient(
    private val api: YandexMusicApi,
    private val session: YandexMusicSession,
    private val deviceAuth: YandexMusicDeviceAuth,
) : LoginClient.CustomInput, WebViewClientProvider {
    private var browser: WebViewClient? = null

    override fun setWebViewClient(webViewClient: WebViewClient) {
        browser = webViewClient
    }

    override val forms = listOf(
        LoginClient.Form("implicit", "WebView (Implicit)", LoginClient.InputField.Type.Url, emptyList()),
//        LoginClient.Form(
//            key = "device",
//            label = "WebView (Device Flow)",
//            icon = LoginClient.InputField.Type.Url,
//            inputFields = emptyList(),
//        ),
        LoginClient.Form(
            key = "oauth",
            label = "Yandex Music OAuth token",
            icon = LoginClient.InputField.Type.Password,
            inputFields = listOf(LoginClient.InputField(
                type = LoginClient.InputField.Type.Password,
                key = YandexMusicSession.TOKEN,
                label = "OAuth token",
                isRequired = true,
            )),
        ),
    )

    override suspend fun onLogin(key: String, data: Map<String, String?>): List<User> {
        val token = when (key) {
            "oauth" -> data[YandexMusicSession.TOKEN]?.trim().orEmpty()
            //"device" -> deviceLogin()
            "implicit" -> implicitLogin()
            else -> error("Unknown login method")
        }
        require(token.isNotEmpty() && token.all { it in '!'..'~' }) { "Enter a valid OAuth token" }
        return listOf(api.signIn(token).toUser(extras = mapOf(YandexMusicSession.TOKEN to token)))
    }

    private suspend fun implicitLogin(): String {
        val webView = checkNotNull(browser) { "This Echo version cannot open the login WebView" }
        val state = ByteArray(32).also(SecureRandom()::nextBytes).toByteString().hex()
        val callback = Regex("^https://music\\.yandex\\.ru/#(?:[^#]+)$")
        return checkNotNull(webView.await(true, "Yandex Music", object : WebViewRequest.Headers<String> {
            override val initialUrl = NetworkRequest(deviceAuth.implicitAuthorizationUrl(state), headers = mapOf(
                "User-Agent" to "Mozilla/5.0 (Linux; Android 10; K) AppleWebKit/537.36 " +
                    "(KHTML, like Gecko) Chrome/158.0.0.0 Mobile Safari/537.36",
            ))
            override val stopUrlRegex = callback
            override val interceptUrlRegex = callback
            override val dontCache = true
            override val maxTimeout = 10 * 60 * 1000L

            override suspend fun onStop(requests: List<NetworkRequest>): String {
                val fragment = requests.lastOrNull { callback.matches(it.url) }?.url?.substringAfter('#')
                    ?: error("Missing Yandex OAuth redirect fragment")
                val params = "https://music.yandex.ru/?$fragment".toHttpUrlOrNull()
                    ?: error("Invalid Yandex OAuth redirect fragment")
                check(params.queryParameterValues("state") == listOf(state)) { "Invalid Yandex OAuth state" }
                check(params.queryParameterValues("error").isEmpty()) { "Yandex OAuth authorization was not granted" }
                return params.queryParameterValues("access_token").singleOrNull()?.takeIf { it.isNotBlank() }
                    ?: error("Missing Yandex OAuth token")
            }
        }).getOrThrow()) { "Yandex OAuth did not return a token" }
    }

//    private suspend fun deviceLogin(): String = coroutineScope {
//        val webView = checkNotNull(browser) { "This Echo version cannot open the login WebView" }
//        val verification = CompletableDeferred<Pair<String, String>>()
//        val token = async { deviceAuth.authorize { url, code -> verification.complete(url to code) } }
//        val (url, code) = verification.await()
//        val address = url.toHttpUrlOrNull()
//        check(address != null && address.isHttps && address.host in setOf(
//            "ya.ru", "yandex.ru", "www.yandex.ru", "oauth.yandex.ru", "passport.yandex.ru",
//        ) && address.username.isEmpty() && address.password.isEmpty()) {
//            "Invalid Yandex verification address"
//        }
//        val finish = "https://yandex-device-login.invalid/finish"
//        val page = """
//            <!doctype html><html lang="ru"><meta charset="utf-8">
//            <meta name="viewport" content="width=device-width, initial-scale=1">
//            <title>Вход в Яндекс Музыку</title>
//            <style>body{font:1.1rem system-ui;margin:2rem;color-scheme:light dark}
//            input{font:1.5rem monospace;width:100%;max-width:15rem}a{display:inline-block;padding:.6rem 0}</style>
//            <h2>Вход в Яндекс Музыку</h2>
//            <label>Код подтверждения (можно скопировать вручную):<br><input readonly value="${html(code)}"></label>
//            <p><a href="${html(address.toString())}">Открыть подтверждение Яндекса</a></p>
//            <p>Вход завершится после подтверждения кода. Вернитесь в Echo кнопкой «Назад», если окно осталось открытым.</p>
//            <p><a href="$finish">Закрыть окно</a></p></html>
//        """.trimIndent()
//        val dataUrl = "data:text/html;base64," + Base64.getEncoder().encodeToString(page.toByteArray())
//        val browserWait = launch {
//            webView.await(true, "Yandex Music", object : WebViewRequest.Evaluate<String> {
//                override val initialUrl = NetworkRequest(dataUrl, headers = mapOf(
//                    "User-Agent" to "Mozilla/5.0 (Linux; Android 10; K) AppleWebKit/537.36 " +
//                        "(KHTML, like Gecko) Chrome/158.0.0.0 Mobile Safari/537.36",
//                ))
//                override val stopUrlRegex = Regex("^(?:${Regex.escape(finish)}|https://id\\.yandex\\.ru/)(?:[?#].*)?$")
//                override val javascriptToEvaluateOnPageStart = deviceCodeAutofill(code)
//                override val javascriptToEvaluate = "function() { return 'closed'; }"
//                override val dontCache = true
//                // OAuth itself expires according to the server; this is only Echo's WebView limit.
//                override val maxTimeout = 15 * 60 * 1000L
//
//                override suspend fun onStop(url: NetworkRequest, data: String?) = "closed"
//            }).getOrThrow()
//        }
//        try {
//            token.await()
//        } finally {
//            browserWait.cancel()
//        }
//    }

//    private fun deviceCodeAutofill(code: String) = """
//        function() {
//            if (location.origin !== 'https://oauth.yandex.ru' ||
//                !/^\/device(?:\/|$)/.test(location.pathname)) return;
//            const code = ${JsonPrimitive(code)};
//            let attempts = 0;
//            const timer = setInterval(() => {
//                if (++attempts >= 80) clearInterval(timer);
//                const fields = [...document.querySelectorAll(
//                    'form.enter-code-screen__form input#codeField[name="codeField"][type="text"], ' +
//                    'input[name="user_code"], input[name="userCode"], input[name="code"], ' +
//                    'input[autocomplete="one-time-code"]'
//                )].filter(input => ['text', 'tel', 'number', 'search'].includes(input.type) &&
//                    !input.disabled && !input.readOnly && input.getClientRects().length > 0 &&
//                    (input.maxLength < 0 || input.maxLength >= code.length));
//                if (fields.length !== 1) return;
//                clearInterval(timer);
//                const input = fields[0];
//                if (input.value !== '') return;
//                Object.getOwnPropertyDescriptor(HTMLInputElement.prototype, 'value').set.call(input, code);
//                input.dispatchEvent(new Event('input', { bubbles: true }));
//                input.dispatchEvent(new Event('change', { bubbles: true }));
//            }, 250);
//        }
//    """.trimIndent()

//    private fun html(value: String) = value.replace("&", "&amp;").replace("<", "&lt;")
//        .replace(">", "&gt;").replace("\"", "&quot;")

    override fun setLoginUser(user: User?) { session.user = user }
    override suspend fun getCurrentUser(): User? = session.user?.copy(extras = emptyMap())
}
