package com.mamba.picme.domain.model

import org.junit.Assert.assertEquals
import org.junit.Test

class RemoteChannelTypeTest {

    @Test
    fun `fromStored parses case-insensitively and falls back to FEISHU on invalid or null`() {
        val cases = listOf(
            "FEISHU" to RemoteChannelType.FEISHU,
            "TELEGRAM" to RemoteChannelType.TELEGRAM,
            "NONE" to RemoteChannelType.NONE,
            "telegram" to RemoteChannelType.TELEGRAM,
            "Feishu" to RemoteChannelType.FEISHU,
            "garbage" to RemoteChannelType.FEISHU,
            null to RemoteChannelType.FEISHU,
        )
        for ((input, expected) in cases) {
            assertEquals("input=$input", expected, RemoteChannelType.fromStored(input))
        }
    }
}
