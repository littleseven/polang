package com.mamba.picme.domain.tag.scan

import com.mamba.picme.data.local.entity.TagScanPass
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 扫描态主状态卡状态机映射（spec 2026-10-01-scan-progress-ux-redesign §7 边界态矩阵）。
 */
class ScanCardUiModelTest {

    private fun session(
        state: ScanSessionState,
        pass: TagScanPass? = TagScanPass.IMAGE_TAGGING,
        processed: Int = 128,
        total: Int = 500,
        failed: Int = 0,
        etaMs: Long? = 360_000L,
    ) = TagScanSessionProgress(
        sessionId = "s1", state = state, currentPass = pass,
        processed = processed, total = total, pending = total - processed,
        failed = failed, estimatedRemainingMs = etaMs,
    )

    @Test
    fun `RUNNING maps every pass to its stage and omits narrative when total is zero`() {
        val passCases = listOf(
            null to ScanStage.PREPARING,
            TagScanPass.FACE_DETECTION to ScanStage.FACE,
            TagScanPass.DBSCAN to ScanStage.CLUSTER,
            TagScanPass.IMAGE_TAGGING to ScanStage.CONTENT,
            TagScanPass.MOBILE_CLIP_ENCODING to ScanStage.SEMANTIC,
        )
        for ((pass, expectedStage) in passCases) {
            val model = scanCardUiModel(session(ScanSessionState.RUNNING, pass = pass))!!
            assertEquals("pass=$pass", expectedStage, model.stage)
            assertEquals(ScanCardAction.PAUSE, model.primaryAction)
            assertTrue(model.cancelEnabled)
            assertFalse(model.isPaused)
            assertFalse(model.isTerminalWithFailures)
            assertEquals(ScanNarrative(128, 500, 360_000L), model.narrative)
        }

        assertNull(scanCardUiModel(session(ScanSessionState.RUNNING, processed = 0, total = 0))!!.narrative)
    }

    @Test
    fun `non-running and terminal session states map actions, visibility, and narratives`() {
        val pausing = scanCardUiModel(session(ScanSessionState.PAUSING))!!
        assertEquals(ScanCardAction.NONE, pausing.primaryAction)
        assertTrue(pausing.cancelEnabled)
        assertFalse(pausing.isPaused)

        val paused = scanCardUiModel(session(ScanSessionState.PAUSED))!!
        assertTrue(paused.isPaused)
        assertEquals(ScanCardAction.RESUME, paused.primaryAction)
        assertTrue(paused.cancelEnabled)
        assertEquals(ScanNarrative(128, 500, null), paused.narrative)

        val cancelling = scanCardUiModel(session(ScanSessionState.CANCELLING))!!
        assertEquals(ScanCardAction.NONE, cancelling.primaryAction)
        assertFalse(cancelling.cancelEnabled)

        val failedTerminal = scanCardUiModel(session(ScanSessionState.COMPLETED, processed = 498, failed = 2))!!
        assertTrue(failedTerminal.isTerminalWithFailures)
        assertEquals(ScanCardAction.RETRY_FAILED, failedTerminal.primaryAction)
        assertFalse(failedTerminal.cancelEnabled)
        assertEquals(2, failedTerminal.failedCount)
        assertNull(failedTerminal.narrative)

        assertNull(scanCardUiModel(session(ScanSessionState.COMPLETED, processed = 500)))
        assertNull(scanCardUiModel(session(ScanSessionState.CANCELLED)))
        assertNull(scanCardUiModel(session(ScanSessionState.IDLE)))
    }

    @Test
    fun `retainedCurrentPass keeps previous pass for active states and clears for terminal states`() {
        for (state in listOf(ScanSessionState.PAUSED, ScanSessionState.PAUSING)) {
            assertEquals(
                TagScanPass.FACE_DETECTION,
                retainedCurrentPass(state, incoming = null, previous = TagScanPass.FACE_DETECTION),
            )
        }
        for (state in listOf(ScanSessionState.IDLE, ScanSessionState.CANCELLED, ScanSessionState.COMPLETED)) {
            assertNull(retainedCurrentPass(state, incoming = null, previous = TagScanPass.FACE_DETECTION))
        }
        assertEquals(
            TagScanPass.IMAGE_TAGGING,
            retainedCurrentPass(ScanSessionState.RUNNING, incoming = TagScanPass.IMAGE_TAGGING, previous = TagScanPass.FACE_DETECTION),
        )
        assertNull(retainedCurrentPass(ScanSessionState.RUNNING, incoming = null, previous = null))
    }
}
