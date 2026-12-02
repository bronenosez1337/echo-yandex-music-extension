package dev.brahmkshatriya.echo.extension.clients

import dev.brahmkshatriya.echo.common.clients.LoginClient
import dev.brahmkshatriya.echo.common.models.User
import dev.brahmkshatriya.echo.extension.api.YandexMusicApi
import dev.brahmkshatriya.echo.extension.mapping.toUser

internal class YandexMusicLoginClient(
    private val api: YandexMusicApi,
    private val session: YandexMusicSession,
) : LoginClient.CustomInput {
    override val forms = listOf(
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
        require(key == "oauth")
        val token = data[YandexMusicSession.TOKEN]?.trim().orEmpty()
        require(token.isNotEmpty() && token.all { it in '!'..'~' }) { "Enter a valid OAuth token" }
        return listOf(api.signIn(token).toUser(extras = mapOf(YandexMusicSession.TOKEN to token)))
    }

    override fun setLoginUser(user: User?) { session.user = user }
    override suspend fun getCurrentUser(): User? = session.user?.copy(extras = emptyMap())
}
