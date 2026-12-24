package ru.kheynov.vrubay.protocol

import kotlinx.serialization.json.*
import kotlin.test.*

class ProtocolTest {
    @Test fun sharedExamplesRoundTrip() {
        val input = checkNotNull(javaClass.getResourceAsStream("/examples.json")).bufferedReader().use { it.readText() }
        val samples = wire.parseToJsonElement(input).jsonObject
        for (name in listOf("state", "position", "seek")) {
            val value = samples.getValue(name)
            val event = wire.decodeFromJsonElement<ServerMessage>(value)
            assertEquals(value, wire.encodeToJsonElement<ServerMessage>(event))
            if (event is ServerMessage.State) assertEquals(PROTOCOL_VERSION, event.snapshot.version)
        }
        val request = samples.getValue("submit")
        assertEquals(request, wire.encodeToJsonElement(wire.decodeFromJsonElement<Request>(request)))
    }
}
