package ru.kheynov.vrubay.server.application

import ru.kheynov.vrubay.server.data.videoId
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import ru.kheynov.vrubay.protocol.VideoPreview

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

internal suspend fun PartyEngine.resolveTitles(videos: VideoCatalog) {
    metadata.consume(::activeState) { id ->
        val title = videos.preview(id).title ?: return@consume
        currentCoroutineContext().ensureActive()
        applyTitle(id, title)
    }
}
