package com.mamba.picme.domain.agent.capability.optimize.preset

import android.content.Context
import android.content.res.AssetManager
import com.mamba.picme.domain.agent.capability.optimize.analyzer.Scene
import io.mockk.every
import io.mockk.mockk
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AssetPresetRepositoryTest {

    private val validPresetsJson = """
    [
      {
        "scene": "SELFIE",
        "beauty": { "enabled": true, "smoothing": 30.0, "whitening": 20.0 },
        "filter": { "colorFilter": "WARM", "styleFilter": "NONE" },
        "adjustment": { "brightness": 5.0, "contrast": 50.0, "saturation": 100.0, "temperature": 5000.0 }
      },
      {
        "scene": "GENERAL",
        "beauty": { "enabled": false },
        "filter": { "colorFilter": "NONE" },
        "adjustment": { "brightness": 0.0 }
      }
    ]
    """.trimIndent()

    @Test
    fun `parses presets, resolves scene or GENERAL fallback, and survives asset read failure`() {
        val context = mockk<Context>(relaxed = true)
        val assetManager = mockk<AssetManager>(relaxed = true)
        every { context.assets } returns assetManager
        every { assetManager.open("presets/optimize_presets.json") } returns validPresetsJson.byteInputStream()

        val repo = AssetPresetRepository(context)
        val selfie = repo.getPreset(Scene.SELFIE)
        assertEquals("SELFIE", selfie.scene)
        assertTrue(selfie.beauty.enabled)
        assertEquals(30f, selfie.beauty.smoothing, 0.001f)
        assertEquals("WARM", selfie.filter.colorFilter)

        val fallback = repo.getPreset(Scene.FOOD)
        assertEquals("GENERAL", fallback.scene)
        assertFalse(fallback.beauty.enabled)

        val all = repo.getAllPresets()
        assertEquals(2, all.size)
        assertNotNull(all[Scene.SELFIE])
        assertNotNull(all[Scene.GENERAL])

        every { assetManager.open("presets/optimize_presets.json") } throws RuntimeException("missing")
        assertEquals("GENERAL", AssetPresetRepository(context).getPreset(Scene.PORTRAIT).scene)
    }
}
