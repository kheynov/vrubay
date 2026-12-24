package ru.kheynov.vrubay.server.http

import ru.kheynov.vrubay.server.application.reject
import kotlin.time.Duration
import kotlin.time.Duration.Companion.nanoseconds

/** Rolling window. Only server-issued profile IDs or a single shared key are used. */
internal class RequestBudget(
    private val limit: Int,
    private val window: Duration,
    private val now: () -> Long = System::nanoTime,
) {
    private val hits = object : LinkedHashMap<String, ArrayDeque<Long>>(16, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, ArrayDeque<Long>>) = size > 256
    }

    @Synchronized fun take(key: String = "") {
        val time = now()
        val recent = hits.getOrPut(key) { ArrayDeque() }
        while (recent.isNotEmpty() && (time - recent.first()).nanoseconds >= window) recent.removeFirst()
        if (recent.size >= limit) reject("rate_limited", 429)
        recent.addLast(time)
    }
}
