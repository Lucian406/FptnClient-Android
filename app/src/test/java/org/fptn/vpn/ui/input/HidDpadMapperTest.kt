package org.fptn.vpn.ui.input

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class HidDpadMapperTest {

    @Test
    fun `neutral axes produce no action`() {
        val mapper = HidDpadMapper()

        assertNull(mapper.update(DEVICE, 0f, 0f, 0L))
        assertNull(mapper.update(DEVICE, 0.49f, -0.49f, 10L))
        assertFalse(mapper.isHolding)
        assertNull(mapper.timeUntilNextRepeatMs(10L))
    }

    @Test
    fun `each cardinal direction produces a non-repeat action`() {
        val mapper = HidDpadMapper()

        assertEquals(
            HidDpadAction(HidDpadDirection.UP, isRepeat = false),
            mapper.update(DEVICE, 0f, -1f, 0L),
        )
        assertNull(mapper.update(DEVICE, 0f, 0f, 1L))
        assertEquals(
            HidDpadAction(HidDpadDirection.DOWN, isRepeat = false),
            mapper.update(DEVICE, 0f, 1f, 2L),
        )
        assertNull(mapper.update(DEVICE, 0f, 0f, 3L))
        assertEquals(
            HidDpadAction(HidDpadDirection.LEFT, isRepeat = false),
            mapper.update(DEVICE, -0.8f, 0f, 4L),
        )
        assertNull(mapper.update(DEVICE, 0f, 0f, 5L))
        assertEquals(
            HidDpadAction(HidDpadDirection.RIGHT, isRepeat = false),
            mapper.update(DEVICE, 0.8f, 0f, 6L),
        )
    }

    @Test
    fun `hysteresis keeps the held direction until the axis falls below release threshold`() {
        val mapper = HidDpadMapper(pressThreshold = 0.5f, releaseThreshold = 0.3f)

        assertEquals(
            HidDpadAction(HidDpadDirection.RIGHT, isRepeat = false),
            mapper.update(DEVICE, 0.5f, 0f, 0L),
        )
        assertNull(mapper.update(DEVICE, 0.31f, 0f, 10L))
        assertEquals(HidDpadDirection.RIGHT, mapper.heldDirection)
        assertNull(mapper.update(DEVICE, 0.3f, 0f, 20L))
        assertEquals(HidDpadDirection.RIGHT, mapper.heldDirection)

        assertNull(mapper.update(DEVICE, 0.29f, 0f, 30L))
        assertNull(mapper.heldDirection)
        assertFalse(mapper.isHolding)
    }

    @Test
    fun `diagonal input uses the dominant axis`() {
        val mapper = HidDpadMapper()

        assertEquals(
            HidDpadAction(HidDpadDirection.RIGHT, isRepeat = false),
            mapper.update(DEVICE, 0.9f, -0.6f, 0L),
        )
        mapper.reset()
        assertEquals(
            HidDpadAction(HidDpadDirection.UP, isRepeat = false),
            mapper.update(DEVICE, 0.6f, -0.9f, 10L),
        )
    }

    @Test
    fun `diagonal tie prefers horizontal initially and the held axis afterwards`() {
        val mapper = HidDpadMapper()

        assertEquals(
            HidDpadAction(HidDpadDirection.RIGHT, isRepeat = false),
            mapper.update(DEVICE, 0.8f, 0.8f, 0L),
        )
        mapper.reset()
        assertEquals(
            HidDpadAction(HidDpadDirection.UP, isRepeat = false),
            mapper.update(DEVICE, 0f, -1f, 10L),
        )
        assertNull(mapper.update(DEVICE, 0.8f, -0.8f, 20L))
        assertEquals(HidDpadDirection.UP, mapper.heldDirection)
        assertEquals(
            HidDpadAction(HidDpadDirection.DOWN, isRepeat = false),
            mapper.update(DEVICE, -0.8f, 0.8f, 30L),
        )
        assertEquals(HidDpadDirection.DOWN, mapper.heldDirection)
    }

    @Test
    fun `axis below press threshold does not become a direction even while another axis is held`() {
        val mapper = HidDpadMapper(pressThreshold = 0.5f, releaseThreshold = 0.3f)

        assertEquals(
            HidDpadAction(HidDpadDirection.RIGHT, isRepeat = false),
            mapper.update(DEVICE, 0.8f, 0f, 0L),
        )
        assertNull(mapper.update(DEVICE, 0.8f, 0.45f, 10L))
        assertEquals(HidDpadDirection.RIGHT, mapper.heldDirection)
    }

    @Test
    fun `holding a direction repeats after initial delay then at repeat interval`() {
        val mapper = HidDpadMapper(
            initialRepeatDelayMs = 450L,
            repeatIntervalMs = 110L,
        )

        assertEquals(
            HidDpadAction(HidDpadDirection.DOWN, isRepeat = false),
            mapper.update(DEVICE, 0f, 1f, 1000L),
        )
        assertEquals(450L, mapper.timeUntilNextRepeatMs(1000L))
        assertNull(mapper.repeatDue(1449L))
        assertEquals(
            HidDpadAction(HidDpadDirection.DOWN, isRepeat = true),
            mapper.repeatDue(1450L),
        )
        assertEquals(110L, mapper.timeUntilNextRepeatMs(1450L))
        assertNull(mapper.repeatDue(1559L))
        assertEquals(
            HidDpadAction(HidDpadDirection.DOWN, isRepeat = true),
            mapper.repeatDue(1560L),
        )
    }

    @Test
    fun `repeated axis updates for the same direction do not emit duplicates or reset repeat timing`() {
        val mapper = HidDpadMapper(initialRepeatDelayMs = 450L, repeatIntervalMs = 110L)

        assertEquals(
            HidDpadAction(HidDpadDirection.LEFT, isRepeat = false),
            mapper.update(DEVICE, -0.8f, 0f, 0L),
        )
        assertNull(mapper.update(DEVICE, -0.9f, 0f, 200L))
        assertNull(mapper.update(DEVICE, -0.7f, 0f, 400L))
        assertEquals(
            HidDpadAction(HidDpadDirection.LEFT, isRepeat = true),
            mapper.repeatDue(450L),
        )
    }

    @Test
    fun `changing direction emits a new non-repeat action and restarts repeat delay`() {
        val mapper = HidDpadMapper(initialRepeatDelayMs = 450L, repeatIntervalMs = 110L)

        assertEquals(
            HidDpadAction(HidDpadDirection.RIGHT, isRepeat = false),
            mapper.update(DEVICE, 1f, 0f, 0L),
        )
        assertEquals(
            HidDpadAction(HidDpadDirection.UP, isRepeat = false),
            mapper.update(DEVICE, 0f, -1f, 100L),
        )
        assertNull(mapper.repeatDue(549L))
        assertEquals(
            HidDpadAction(HidDpadDirection.UP, isRepeat = true),
            mapper.repeatDue(550L),
        )
    }

    @Test
    fun `releasing the stick cancels pending repeats`() {
        val mapper = HidDpadMapper(initialRepeatDelayMs = 450L)

        mapper.update(DEVICE, 1f, 0f, 0L)
        assertNull(mapper.update(DEVICE, 0f, 0f, 100L))

        assertFalse(mapper.isHolding)
        assertNull(mapper.repeatDue(1000L))
        assertNull(mapper.timeUntilNextRepeatMs(1000L))
    }

    @Test
    fun `changing input device resets held state and repeat timing`() {
        val mapper = HidDpadMapper(initialRepeatDelayMs = 450L, repeatIntervalMs = 110L)

        assertEquals(
            HidDpadAction(HidDpadDirection.RIGHT, isRepeat = false),
            mapper.update(1, 1f, 0f, 0L),
        )
        assertEquals(
            HidDpadAction(HidDpadDirection.RIGHT, isRepeat = false),
            mapper.update(2, 1f, 0f, 50L),
        )
        assertNull(mapper.repeatDue(499L))
        assertEquals(
            HidDpadAction(HidDpadDirection.RIGHT, isRepeat = true),
            mapper.repeatDue(500L),
        )
        assertNull(mapper.update(2, 0f, 0f, 600L))
        assertEquals(
            HidDpadAction(HidDpadDirection.LEFT, isRepeat = false),
            mapper.update(1, -1f, 0f, 700L),
        )
    }

    @Test
    fun `reset clears held direction and makes the next press non-repeat`() {
        val mapper = HidDpadMapper()

        mapper.update(DEVICE, 1f, 0f, 0L)
        mapper.reset()

        assertFalse(mapper.isHolding)
        assertNull(mapper.repeatDue(1000L))
        assertEquals(
            HidDpadAction(HidDpadDirection.RIGHT, isRepeat = false),
            mapper.update(DEVICE, 1f, 0f, 1100L),
        )
    }

    @Test
    fun `non-finite axis values are ignored and release the held direction`() {
        val mapper = HidDpadMapper()

        assertEquals(
            HidDpadAction(HidDpadDirection.RIGHT, isRepeat = false),
            mapper.update(DEVICE, 1f, 0f, 0L),
        )
        assertNull(mapper.update(DEVICE, Float.NaN, 0f, 10L))
        assertFalse(mapper.isHolding)
        assertNull(mapper.update(DEVICE, 0f, Float.POSITIVE_INFINITY, 20L))
        assertFalse(mapper.isHolding)
    }

    @Test
    fun `invalid thresholds and timings are rejected`() {
        assertTrue(runCatching { HidDpadMapper(pressThreshold = 0f) }.isFailure)
        assertTrue(runCatching { HidDpadMapper(pressThreshold = Float.NaN) }.isFailure)
        assertTrue(runCatching { HidDpadMapper(pressThreshold = 0.5f, releaseThreshold = 0.5f) }.isFailure)
        assertTrue(runCatching { HidDpadMapper(initialRepeatDelayMs = -1L) }.isFailure)
        assertTrue(runCatching { HidDpadMapper(repeatIntervalMs = 0L) }.isFailure)
    }

    private companion object {
        const val DEVICE = 42
    }
}
