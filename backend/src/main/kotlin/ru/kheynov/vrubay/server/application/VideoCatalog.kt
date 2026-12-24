package ru.kheynov.vrubay.server.application

import ru.kheynov.vrubay.server.domain.reject
import ru.kheynov.vrubay.server.domain.videoId
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable

@Serializable
internal data class VideoPreview(val title: String? = null, val channel: String? = null)

// Preview and queue share the same bounded cache. Never trust a title from a share intent.
internal class VideoCatalog(private val lookup: (String) -> VideoPreview) {
    private val cache = LinkedHashMap<String, VideoPreview>()
    private val io = Dispatchers.IO.limitedParallelism(4)

    suspend fun preview(id: String): VideoPreview {
        if (!videoId.matches(id)) reject("invalid_link")
        synchronized(cache) { cache[id] }?.let { return it }
        val result = withContext(io) { lookup(id) }
        if (result.title != null) synchronized(cache) {
            cache[id] = result
            if (cache.size > 128) cache.remove(cache.keys.first())
        }
        return result
    }
}

internal suspend fun Room.resolveTitles(videos: VideoCatalog) {
    for (id in pendingTitles) {
        val title = videos.preview(id).title ?: continue
        currentCoroutineContext().ensureActive()
        applyTitle(id, title)
    }
}
