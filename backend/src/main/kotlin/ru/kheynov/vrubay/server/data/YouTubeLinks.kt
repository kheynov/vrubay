package ru.kheynov.vrubay.server.data

import ru.kheynov.vrubay.server.application.reject

import java.net.URI
import java.net.URLDecoder

private val youtube = setOf("www.youtube.com", "youtube.com", "m.youtube.com", "music.youtube.com")
internal val videoId = Regex("[A-Za-z0-9_-]{11}")

internal data class YouTubeLink(val id: String, val isLive: Boolean)

// Parse identifiers only. No fetching guest-supplied URLs.
internal fun parseYouTubeLink(raw: String): YouTubeLink {
    val value = raw.trim()
    if (value.length > 4096) reject("invalid_link")
    val uri = try { URI(value) } catch (_: java.net.URISyntaxException) { reject("invalid_link") }
    val host = uri.host?.lowercase() ?: reject("invalid_link")
    if (!uri.scheme.equals("https", true) || uri.userInfo != null || uri.port !in setOf(-1, 443)) {
        reject("invalid_link")
    }
    val path = uri.rawPath.removeSuffix("/")
    val isLive = host in youtube && path.startsWith("/live/")
    val id = when {
        isLive -> path.removePrefix("/live/")
        host == "youtu.be" -> path.removePrefix("/")
        host in youtube && path.startsWith("/shorts/") -> path.removePrefix("/shorts/")
        host in youtube && path == "/watch" -> uri.rawQuery.orEmpty().split('&')
            .filter { URLDecoder.decode(it.substringBefore('='), "UTF-8") == "v" }
            .singleOrNull()?.let { URLDecoder.decode(it.substringAfter('=', ""), "UTF-8") }
        else -> null
    }
    return YouTubeLink(id?.takeIf(videoId::matches) ?: reject("invalid_link"), isLive)
}
