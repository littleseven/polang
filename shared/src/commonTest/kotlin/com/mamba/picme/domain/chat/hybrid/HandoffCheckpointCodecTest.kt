package com.mamba.picme.domain.chat.hybrid

import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNotEquals
import kotlin.test.assertTrue

class HandoffCheckpointCodecTest {

    private val cp = HandoffCheckpoint(
        sessionId = "s1", turnId = "t1", nextEpoch = 2, stepIndex = 3,
        modelMessages = listOf(
            CheckpointMessage(CheckpointRole.SYSTEM, "sys"),
            CheckpointMessage(CheckpointRole.USER, "找照片"),
        ),
        lastCommittedEventSeq = 7, completedToolCallIds = emptyList(),
        budget = TurnBudget(24, 3, 600_000, 1_000), openUiCorrectionsUsed = 0,
    )

    @Test
    fun `round trip preserves every field`() {
        assertEquals(cp, HandoffCheckpointCodec.decode(HandoffCheckpointCodec.encode(cp)))
    }

    @Test
    fun `canonical encoding writes defaults and nulls`() {
        val text = HandoffCheckpointCodec.encode(cp)
        assertTrue(text.contains("\"committedProgramText\":null"))
        assertTrue(text.contains("\"toolCallId\":null"))
        assertTrue(text.contains("\"protocolVersion\":1"))
    }

    @Test
    fun `unknown keys are rejected so protocol changes must bump version`() {
        val injected = HandoffCheckpointCodec.encode(cp).dropLast(1) + ",\"surprise\":1}"
        assertFailsWith<SerializationException> { HandoffCheckpointCodec.decode(injected) }
    }

    @Test
    fun `hash is independent of key order and whitespace but sensitive to content`() {
        val pretty = Json { prettyPrint = true; encodeDefaults = true }.encodeToString(HandoffCheckpoint.serializer(), cp)
        assertEquals(cp.hash(), HandoffCheckpointCodec.decode(pretty).hash())
        assertNotEquals(cp.hash(), cp.copy(stepIndex = 4).hash())
        assertEquals(64, cp.hash().length)
    }
}
