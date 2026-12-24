package ru.kheynov.vrubay.data

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.util.LruCache
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.IOException
import java.util.concurrent.TimeUnit

private val artwork = LruCache<String, Bitmap>(24)
private val images = OkHttpClient.Builder().followRedirects(false).callTimeout(6, TimeUnit.SECONDS).build()
private val videoId = Regex("[a-zA-Z0-9_-]{11}")

internal suspend fun thumbnail(id: String): Bitmap? {
    if (!videoId.matches(id)) return null
    artwork.get(id)?.let { return it }
    return withContext(Dispatchers.IO) {
        val request = Request.Builder().url("https://i.ytimg.com/vi/$id/mqdefault.jpg").build()
        try {
            images.newCall(request).execute().use { response ->
                if (!response.isSuccessful) null else response.body?.byteStream()
                    ?.use { BitmapFactory.decodeStream(it) }?.also { artwork.put(id, it) }
            }
        } catch (_: IOException) { null }
    }
}
