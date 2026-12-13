package com.mamba.picme.domain.capability

import com.mamba.picme.domain.artifact.ArtifactDraft

data class CapabilityExecutionMetrics(
    val durationMs: Long? = null,
)

data class CapabilityResult(
    val observation: String,
    val drafts: List<ArtifactDraft> = emptyList(),
    val metrics: CapabilityExecutionMetrics = CapabilityExecutionMetrics(),
    val errorCode: String? = null,
)
