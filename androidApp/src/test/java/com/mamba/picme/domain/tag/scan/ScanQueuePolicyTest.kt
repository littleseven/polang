package com.mamba.picme.domain.tag.scan

import com.mamba.picme.data.local.entity.TagScanPass
import org.junit.Assert.assertEquals
import org.junit.Test

class ScanQueuePolicyTest {

    @Test
    fun `default, conservative, and overnight policies preserve two-phase pass split`() {
        val defaultPolicy = ScanQueuePolicy()
        assertEquals(listOf(TagScanPass.FACE_DETECTION, TagScanPass.DBSCAN), defaultPolicy.passes)
        assertEquals(listOf(TagScanPass.IMAGE_TAGGING), defaultPolicy.deferredPasses)
        assertEquals(listOf(TagScanPass.IMAGE_TAGGING), ScanQueuePolicy.conservative().deferredPasses)
        assertEquals(listOf(TagScanPass.IMAGE_TAGGING), ScanQueuePolicy.overnight().deferredPasses)
    }
}
