package ru.kheynov.vrubay.presentation

import android.os.SystemClock
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import ru.kheynov.vrubay.application.Settings
import ru.kheynov.vrubay.data.TvClient

internal class PartyViewModel(settings: Settings) : ViewModel() {
    private val store = PartyStore(viewModelScope, settings, TvClient.Companion::probe, ::TvClient, SystemClock::elapsedRealtime)
    val state = store.state
    val effects = store.effects
    fun accept(intent: Intent) = store.accept(intent)
}
