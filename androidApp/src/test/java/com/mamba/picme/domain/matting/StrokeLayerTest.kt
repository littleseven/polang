package com.mamba.picme.domain.matting

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class StrokeLayerTest {

    private fun stroke(mode: StrokeMode, x: Float, y: Float, radius: Float = 1.5f) = BrushStroke(
        mode = mode,
        radiusPx = radius,
        softness = 0f,
        points = listOf(StrokePoint(x, y))
    )

    @Test
    fun `add undo redo clear state transitions`() {
        val layer = StrokeLayer()
        assertFalse(layer.canUndo)
        layer.addStroke(stroke(StrokeMode.RESTORE, 2f, 2f))
        assertTrue(layer.canUndo)
        assertEquals(1, layer.count)
        assertTrue(layer.undo())
        assertFalse(layer.canUndo)
        assertTrue(layer.canRedo)
        assertTrue(layer.redo())
        assertEquals(1, layer.count)
        layer.undo()
        layer.addStroke(stroke(StrokeMode.ERASE, 2f, 2f))
        assertFalse(layer.canRedo)
        layer.clear()
        assertEquals(0, layer.count)
        assertFalse(layer.canUndo)
    }

    @Test
    fun `replay applies restore and erase in order without mutating input array`() {
        val base = floatArrayOf(0.3f, 0.7f)
        assertArrayEquals(base, StrokeLayer().replayOnto(base, w = 2, h = 1), 0f)

        val restoreLayer = StrokeLayer().apply { addStroke(stroke(StrokeMode.RESTORE, 2f, 2f)) }
        val zeros = FloatArray(25)
        val restored = restoreLayer.replayOnto(zeros, w = 5, h = 5)
        assertEquals(1f, restored[2 * 5 + 2], 0.001f)
        assertEquals(1f, restored[2 * 5 + 3], 0.001f)
        assertEquals(0f, restored[0], 0.001f)
        assertArrayEquals(FloatArray(25), zeros, 0f)

        val eraseLayer = StrokeLayer().apply { addStroke(stroke(StrokeMode.ERASE, 2f, 2f)) }
        val erased = eraseLayer.replayOnto(FloatArray(25) { 1f }, w = 5, h = 5)
        assertEquals(0f, erased[2 * 5 + 2], 0.001f)
        assertEquals(1f, erased[0], 0.001f)

        val orderedLayer = StrokeLayer().apply {
            addStroke(stroke(StrokeMode.RESTORE, 2f, 2f))
            addStroke(stroke(StrokeMode.ERASE, 2f, 2f))
        }
        assertEquals(0f, orderedLayer.replayOnto(FloatArray(25), w = 5, h = 5)[2 * 5 + 2], 0.001f)
    }

    @Test
    fun `replay interpolates multi-point strokes and fades soft brush toward edge`() {
        val interpLayer = StrokeLayer().apply {
            addStroke(
                BrushStroke(
                    mode = StrokeMode.ERASE,
                    radiusPx = 0.6f,
                    softness = 0f,
                    points = listOf(StrokePoint(1f, 2f), StrokePoint(4f, 2f))
                )
            )
        }
        val interp = interpLayer.replayOnto(FloatArray(25) { 1f }, w = 5, h = 5)
        assertEquals(0f, interp[2 * 5 + 1], 0.001f)
        assertEquals(0f, interp[2 * 5 + 2], 0.001f)
        assertEquals(0f, interp[2 * 5 + 3], 0.001f)
        assertEquals(0f, interp[2 * 5 + 4], 0.001f)
        assertEquals(1f, interp[0], 0.001f)

        val softLayer = StrokeLayer().apply {
            addStroke(BrushStroke(mode = StrokeMode.RESTORE, radiusPx = 2f, softness = 1f, points = listOf(StrokePoint(2f, 2f))))
        }
        val soft = softLayer.replayOnto(FloatArray(25), w = 5, h = 5)
        assertEquals(1f, soft[2 * 5 + 2], 0.001f)
        assertTrue(soft[3 * 5 + 3] in 0.001f..0.999f)
        assertEquals(0f, soft[2 * 5 + 4], 0.001f)
    }
}
