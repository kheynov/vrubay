package ru.kheynov.vrubay.ui

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class PlayerTransformTest {
    @Test fun fitsTheTvSlotAndExpandsWithoutCropping() {
        val slot = PlayerTransform.fit(1920, 1080, 40f, 96f, 1256, 747)
        assertEquals(1256f, slot.scale * 1920f, .001f)
        assertEquals(668f, 960f + slot.dx)
        assertEquals(469.5f, 540f + slot.dy)
        var previous = 0f
        for (frame in 0..60) {
            val t = slot.expandedBy(frame / 60f)
            assertTrue(t.scale > previous)
            assertTrue((1f - t.scale) * 960f >= kotlin.math.abs(t.dx) - .001f)
            assertTrue((1f - t.scale) * 540f >= kotlin.math.abs(t.dy) - .001f)
            previous = t.scale
        }
        val full = slot.expandedBy(1f)
        assertEquals(1f, full.scale)
        assertEquals(0f, full.dx, .001f)
        assertEquals(0f, full.dy, .001f)
    }

    @Test fun heightLimitedSlotKeepsItsCentreAndCanReverseMidTransition() {
        val slot = PlayerTransform.fit(1920, 1080, 32f, 80f, 1200, 540)
        assertEquals(PlayerTransform(.5f, -328f, -190f), slot.expandedBy(0f))
        assertEquals(PlayerTransform(.75f, -164f, -95f), slot.expandedBy(.5f))
        assertEquals(slot, slot.expandedBy(0f))
    }
}
