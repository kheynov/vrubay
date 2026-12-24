package ru.kheynov.vrubay.application

import ru.kheynov.vrubay.protocol.*
import kotlinx.coroutines.flow.Flow
import java.io.IOException

internal interface TvGateway {
    suspend fun register()
    suspend fun open()
    suspend fun control(partyId: String, command: Transport)
    fun messages(): Flow<ServerMessage>
    fun reportDisplay(load: ServerMessage.Load, fullscreen: Boolean)
    fun report(event: TvEvent)
}

internal class HttpFailure(val status: Int) : IOException("HTTP $status")
