package com.mamba.picme.domain.chat.cloud

data class CloudDeviceToolRequest(
    val requestId: String,
    val tool: String,
    val argsJson: String,
)
