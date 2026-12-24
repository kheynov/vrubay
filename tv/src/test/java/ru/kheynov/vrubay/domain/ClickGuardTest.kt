package ru.kheynov.vrubay.domain

import kotlin.test.*

class ClickGuardTest {
    @Test fun ignoresVoiceRetriesWithoutExtendingTheWindow() {
        val clicks = ClickGuard()
        assertTrue(clicks.accept(0))
        assertFalse(clicks.accept(305))
        assertFalse(clicks.accept(478))
        assertTrue(clicks.accept(650))
    }

    @Test fun independentButtonsAndPhysicalKeyPressesAreImmediate() {
        val play = ClickGuard()
        val skip = ClickGuard()
        assertTrue(play.accept(1000))
        assertTrue(skip.accept(1001))
        assertFalse(play.accept(1030))
        play.reset()
        assertTrue(play.accept(1050))
    }
}
