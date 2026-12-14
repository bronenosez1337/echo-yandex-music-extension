package dev.brahmkshatriya.echo.extension.clients

import dev.brahmkshatriya.echo.extension.mapping.obj
import dev.brahmkshatriya.echo.extension.mapping.text
import kotlinx.serialization.json.JsonObject

internal fun JsonObject.likedClip(): JsonObject =
    obj("clip") ?: obj("data")?.obj("clip") ?: obj("data") ?: this

internal fun JsonObject.likedClipId(): String? =
    (text("clipId") ?: text("id") ?: text("clip-id"))?.toLongOrNull()?.takeIf { it > 0 }?.toString()
