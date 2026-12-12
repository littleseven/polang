package com.mamba.picme.features.chat.openui

import org.junit.Assert.assertEquals
import org.junit.Test

class OpenUiFrameAspectTest {

    @Test
    fun `frameAspectOf resolves explicit prop metadata clamps and fallbacks`() {
        val cases = listOf(
            // (explicitProp, metadataRatio, fallback, expected, delta)
            listOf(1.5, 0.46f, null, 1.5, 1e-9),
            listOf(0.1, null, null, 0.5, 1e-9),
            listOf(9.9, null, null, 2.5, 1e-9),
            listOf(null, (9.0 / 19.5).toFloat(), null, 9.0 / 19.5, 1e-6),
            listOf(null, 0.001f, null, 0.3, 1e-9),
            listOf(null, 100f, null, 3.0, 1e-9),
            listOf(null, null, null, 4.0 / 3.0, 1e-9),
            listOf(null, null, 16.0 / 9.0, 16.0 / 9.0, 1e-9),
            listOf(null, 0.75f, 16.0 / 9.0, 0.75, 1e-9),
            listOf(2.0, 0.75f, 16.0 / 9.0, 2.0, 1e-9),
            listOf(null, 0.46f, 16.0 / 9.0, 0.46, 1e-6),
        )
        cases.forEach { row ->
            val explicit = row[0] as Double?
            val meta = row[1] as Float?
            val fallback = row[2] as Double?
            val expected = row[3] as Double
            val delta = row[4] as Double
            val actual = if (fallback == null) frameAspectOf(explicit, meta) else frameAspectOf(explicit, meta, fallback)
            assertEquals("explicit=$explicit meta=$meta fallback=$fallback", expected, actual, delta)
        }
    }
}
