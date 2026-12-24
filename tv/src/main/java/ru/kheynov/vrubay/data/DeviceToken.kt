package ru.kheynov.vrubay.data

import android.content.Context
import androidx.core.content.edit
import java.util.UUID

internal fun Context.deviceToken(origin: String): String {
    val prefs = getSharedPreferences("device", Context.MODE_PRIVATE)
    return prefs.getString(origin, null) ?: run {
        val token = "tv." + (UUID.randomUUID().toString() + UUID.randomUUID()).replace("-", "")
        prefs.edit { putString(origin, token) }
        token
    }
}
