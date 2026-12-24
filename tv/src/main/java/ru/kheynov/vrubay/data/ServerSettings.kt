package ru.kheynov.vrubay.data

import android.content.Context
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.flow.first
import ru.kheynov.vrubay.application.Settings
import ru.kheynov.vrubay.protocol.ServerAddress
import java.security.SecureRandom

private val Context.settingsStore by preferencesDataStore("server_v2")
private val lastServer = stringPreferencesKey("origin")

internal class ServerSettings(context: Context) : Settings {
    private val store = context.applicationContext.settingsStore

    override suspend fun last(): String? = store.data.first()[lastServer]

    override suspend fun save(origin: String) {
        store.edit { it[lastServer] = ServerAddress.parse(origin).origin }
    }

    override suspend fun token(origin: String): String {
        val key = stringPreferencesKey("device:" + ServerAddress.parse(origin).origin)
        val result = store.edit { prefs ->
            if (prefs[key] == null) {
                val bytes = ByteArray(32).also { SecureRandom().nextBytes(it) }
                prefs[key] = "tv." + bytes.joinToString("") { "%02x".format(it) }
            }
        }
        return checkNotNull(result[key])
    }
}
