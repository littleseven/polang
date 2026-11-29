package com.mamba.picme.domain.trash

import com.mamba.picme.domain.dedup.DedupTrashManager
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class DedupTrashBackendTest {

    private fun manager(canManageMedia: Boolean, silentResult: List<String>? = emptyList()): DedupTrashManager = mockk {
        every { canManageMedia() } returns canManageMedia
        every { silentTrash(listOf("a")) } returns silentResult.orEmpty()
    }

    @Test
    fun `canSilentTrash needs both the user switch and MANAGE_MEDIA`() = runTest {
        assertTrue(DedupTrashBackend(manager(canManageMedia = true)) { true }.canSilentTrash())
        assertFalse(DedupTrashBackend(manager(canManageMedia = true)) { false }.canSilentTrash())
        assertFalse(DedupTrashBackend(manager(canManageMedia = false)) { true }.canSilentTrash())
    }

    @Test
    fun `canSilentTrash agrees with trySilentTrash availability`() = runTest {
        val manager = manager(canManageMedia = true, silentResult = listOf("a"))
        val enabled = DedupTrashBackend(manager) { true }
        assertTrue(enabled.canSilentTrash())
        assertTrue(enabled.trySilentTrash(listOf("a")) != null)
        val disabled = DedupTrashBackend(manager) { false }
        assertFalse(disabled.canSilentTrash())
        assertNull(disabled.trySilentTrash(listOf("a")))
    }
}
