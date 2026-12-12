package com.mamba.picme.domain.tag

import android.graphics.RectF
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class FaceFocusTest {

    @Test
    fun `computeFaceFocusY handles empty, single face, multi-face envelope, and clamping`() {
        assertNull(computeFaceFocusY(emptyList(), bitmapHeight = 1000))
        assertEquals(0.4f, computeFaceFocusY(listOf(FaceRoi(RectF(100f, 300f, 200f, 500f))), 1000)!!, 1e-4f)
        assertEquals(
            0.5f,
            computeFaceFocusY(listOf(FaceRoi(RectF(10f, 200f, 100f, 400f)), FaceRoi(RectF(10f, 600f, 100f, 800f))), 1000)!!,
            1e-4f
        )
        assertEquals(0.95f, computeFaceFocusY(listOf(FaceRoi(RectF(0f, -100f, 10f, 2000f))), 1000)!!, 1e-4f)
    }
}
