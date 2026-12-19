package com.mamba.picme.domain.matting

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class IDPhotoComposerTest {

    @Test
    fun `coverCropRect computes centered crop across portrait, square, and same-aspect ratios`() {
        val portrait = IDPhotoComposer.coverCropRect(srcW = 100, srcH = 100, dstW = 50, dstH = 100)
        assertEquals(IDPhotoComposer.CropRect(25, 0, 75, 100), portrait)

        val square = IDPhotoComposer.coverCropRect(srcW = 200, srcH = 100, dstW = 100, dstH = 100)
        assertEquals(IDPhotoComposer.CropRect(50, 0, 150, 100), square)

        val sameAspect = IDPhotoComposer.coverCropRect(srcW = 200, srcH = 300, dstW = 100, dstH = 150)
        assertEquals(IDPhotoComposer.CropRect(0, 0, 200, 300), sameAspect)
    }

    @Test
    fun `subjectBounds returns null on empty alpha and locates top and horizontal center`() {
        assertNull(IDPhotoComposer.subjectBounds(FloatArray(100), width = 10, height = 10))

        val alpha = FloatArray(100)
        for (y in 2..8) for (x in 3..5) alpha[y * 10 + x] = 1f
        val bounds = IDPhotoComposer.subjectBounds(alpha, width = 10, height = 10)
        assertEquals(2, bounds?.top)
        assertEquals(4, bounds?.centerX)
    }

    @Test
    fun `subjectAwareCropRect handles headroom, horizontal centering, zoom, offsets, and clamping`() {
        // Headroom clamp & normal positioning & fallback without subject
        val topClamped = IDPhotoComposer.subjectAwareCropRect(
            1000, 2000, 295, 413,
            IDPhotoComposer.CropFraming(subject = IDPhotoComposer.SubjectBounds(top = 100, centerX = 500))
        )
        assertEquals(0, topClamped.top)
        assertEquals(1400, topClamped.bottom - topClamped.top)

        val subject = IDPhotoComposer.SubjectBounds(top = 500, centerX = 500)
        assertEquals(388, IDPhotoComposer.subjectAwareCropRect(1000, 2000, 295, 413, IDPhotoComposer.CropFraming(subject = subject)).top)
        assertEquals(300, IDPhotoComposer.subjectAwareCropRect(1000, 2000, 295, 413, IDPhotoComposer.CropFraming()).top)

        // Vertical offsets & clamping
        assertEquals(528, IDPhotoComposer.subjectAwareCropRect(1000, 2000, 295, 413, IDPhotoComposer.CropFraming(subject = subject, offsetY = 0.1f)).top)
        assertEquals(0, IDPhotoComposer.subjectAwareCropRect(1000, 2000, 295, 413, IDPhotoComposer.CropFraming(subject = subject, offsetY = -1f)).top)
        assertEquals(600, IDPhotoComposer.subjectAwareCropRect(1000, 2000, 295, 413, IDPhotoComposer.CropFraming(subject = subject, offsetY = 1f)).top)

        // Horizontal centering, offset, and clamping on wide source
        val wideCentered = IDPhotoComposer.subjectAwareCropRect(
            2000, 1000, 1000, 1000,
            IDPhotoComposer.CropFraming(subject = IDPhotoComposer.SubjectBounds(top = 100, centerX = 1500))
        )
        assertEquals(1000, wideCentered.left)
        assertEquals(2000, wideCentered.right)
        assertEquals(
            0,
            IDPhotoComposer.subjectAwareCropRect(
                2000, 1000, 1000, 1000,
                IDPhotoComposer.CropFraming(subject = IDPhotoComposer.SubjectBounds(100, 200)),
            ).left,
        )
        val wideSubject = IDPhotoComposer.SubjectBounds(top = 100, centerX = 1000)
        assertEquals(600, IDPhotoComposer.subjectAwareCropRect(2000, 1000, 1000, 1000, IDPhotoComposer.CropFraming(subject = wideSubject, offsetX = 0.1f)).left)
        assertEquals(0, IDPhotoComposer.subjectAwareCropRect(2000, 1000, 1000, 1000, IDPhotoComposer.CropFraming(subject = wideSubject, offsetX = -2f)).left)

        // Zoom with subject, without subject, corner clamp, and zoom < 1 coercion
        val zoomed = IDPhotoComposer.subjectAwareCropRect(
            1000, 2000, 295, 413,
            IDPhotoComposer.CropFraming(subject = IDPhotoComposer.SubjectBounds(top = 500, centerX = 600), zoom = 2f)
        )
        assertEquals(500, zoomed.right - zoomed.left)
        assertEquals(700, zoomed.bottom - zoomed.top)
        assertEquals(444, zoomed.top)
        assertEquals(350, zoomed.left)

        val zoomedNoSubject = IDPhotoComposer.subjectAwareCropRect(1000, 2000, 295, 413, IDPhotoComposer.CropFraming(zoom = 2f))
        assertEquals(250, zoomedNoSubject.left)
        assertEquals(650, zoomedNoSubject.top)

        val zoomedCorner = IDPhotoComposer.subjectAwareCropRect(
            1000, 2000, 295, 413,
            IDPhotoComposer.CropFraming(subject = IDPhotoComposer.SubjectBounds(top = 20, centerX = 100), zoom = 2f)
        )
        assertEquals(0, zoomedCorner.top)
        assertEquals(0, zoomedCorner.left)

        val zoomBelowOne = IDPhotoComposer.subjectAwareCropRect(1000, 2000, 295, 413, IDPhotoComposer.CropFraming(zoom = 0.5f))
        assertEquals(1000, zoomBelowOne.right - zoomBelowOne.left)
        assertEquals(1400, zoomBelowOne.bottom - zoomBelowOne.top)
    }

    @Test
    fun `clampFraming clamps out-of-range offsets, preserves in-range offset, and coerces zoom`() {
        val base = IDPhotoComposer.CropFraming(subject = IDPhotoComposer.SubjectBounds(top = 500, centerX = 500))
        assertEquals(-388f / 1400f, IDPhotoComposer.clampFraming(1000, 2000, 295, 413, base.copy(offsetY = -2f)).offsetY, 0.0001f)
        assertEquals(212f / 1400f, IDPhotoComposer.clampFraming(1000, 2000, 295, 413, base.copy(offsetY = 5f)).offsetY, 0.0001f)
        assertEquals(0.1f, IDPhotoComposer.clampFraming(1000, 2000, 295, 413, base.copy(offsetY = 0.1f)).offsetY, 0.0001f)
        assertEquals(1f, IDPhotoComposer.clampFraming(1000, 2000, 295, 413, IDPhotoComposer.CropFraming(zoom = 0.5f)).zoom, 0.0001f)
    }

    @Test
    fun `frameToSource and frameRadiusToSource map coordinates and scale radius`() {
        val crop = IDPhotoComposer.CropRect(100, 200, 300, 600)
        val center = IDPhotoComposer.frameToSource(px = 50f, py = 100f, frameW = 100f, frameH = 200f, crop = crop)
        assertEquals(200f, center.x, 0.01f)
        assertEquals(400f, center.y, 0.01f)

        val origin = IDPhotoComposer.frameToSource(px = 0f, py = 0f, frameW = 100f, frameH = 200f, crop = crop)
        assertEquals(100f, origin.x, 0.01f)
        assertEquals(200f, origin.y, 0.01f)

        assertEquals(20f, IDPhotoComposer.frameRadiusToSource(radiusPx = 10f, frameW = 100f, crop = IDPhotoComposer.CropRect(0, 0, 200, 400)), 0.01f)
    }
}
