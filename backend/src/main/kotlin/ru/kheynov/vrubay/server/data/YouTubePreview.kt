package ru.kheynov.vrubay.server.data

import ru.kheynov.vrubay.server.application.VideoPreview
import kotlinx.serialization.json.*
import java.io.IOException
import java.net.URI
import javax.net.ssl.HttpsURLConnection

internal fun fetchPreview(id: String): VideoPreview {
    val url = URI("https://www.youtube.com/oembed?format=json&url=https%3A%2F%2Fwww.youtube.com%2Fwatch%3Fv%3D$id")
    val connection = url.toURL().openConnection() as HttpsURLConnection
    return try {
        connection.instanceFollowRedirects = false
        connection.connectTimeout = 3000
        connection.readTimeout = 3000
        if (connection.responseCode != 200) return VideoPreview()
        val bytes = connection.inputStream.use { it.readNBytes(32768) }
        val data = Json.parseToJsonElement(bytes.decodeToString()).jsonObject
        fun field(name: String) = data[name]?.jsonPrimitive?.contentOrNull
            ?.trim()?.take(180)?.takeIf { it.isNotBlank() }
        VideoPreview(field("title"), field("author_name"))
    } catch (_: IOException) {
        VideoPreview()
    } catch (_: IllegalArgumentException) {
        VideoPreview()
    } finally {
        connection.disconnect()
    }
}
