package ru.kheynov.vrubay.domain

// A voice click may be retried as a touch before the player's asynchronous update.
// Keep the window anchored to the first click, even across a clip or label change.
internal class ClickGuard {
    private var lastAccepted: Long? = null

    fun accept(nowMs: Long): Boolean {
        val last = lastAccepted
        if (last != null && nowMs - last < 650L) return false
        lastAccepted = nowMs
        return true
    }

    fun reset() {
        lastAccepted = null
    }
}
