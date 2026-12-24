package ru.kheynov.vrubay.protocol

import kotlin.test.*

class AddressTest {
    @Test fun canonicalOriginsAreSharedByTvAndServer() {
        for (host in listOf("10.0.0.3", "172.16.0.1", "172.31.22.1", "192.168.1.50")) {
            val address = ServerAddress.parse("$host:65535")
            assertEquals("http://$host:65535", address.origin)
            assertEquals(address.origin, ServerAddress.parse(address.origin + "/").origin)
            assertFalse(address.secure)
        }
        assertEquals("https://music.example.com", ServerAddress.parse(" HTTPS://Music.Example.com:443/ ").origin)
        assertEquals("music.example.com:8443", ServerAddress.parse("https://music.example.com:8443").authority)
        assertEquals("http://10.1.2.3", ServerAddress.parse("10.1.2.3:80").origin)
    }

    @Test fun rejectsAmbiguityAndNonLocalCleartext() {
        for (value in listOf("", "http://example.com:8080", "http://127.0.0.1:8080", "ftp://192.168.0.2:55",
            "172.32.0.1:55", "172.15.0.1:55", "10.0.0.300:9", "10.0.1:9", "010.0.0.1:123", "10.0.0.1",
            "10.0.0.1:0", "10.0.0.1:65536", "10.0.0.1:8#x", "https://name:pw@example.com",
            "https://example.com/path", "https://example.com?x", "https://example.com:")) {
            assertFailsWith<IllegalArgumentException>(value) { ServerAddress.parse(value) }
        }
    }
}
