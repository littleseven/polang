package com.mamba.picme.domain.capability

import ai.koog.agents.core.tools.ToolDescriptor

data class CapabilityQueryContext(
    val cloudExitAllowed: Boolean = true,
)

class CapabilityCatalog(
    private val snapshot: List<CapabilityDescriptor>,
) {
    private val byId = snapshot.associateBy { it.id }

    fun descriptors(context: CapabilityQueryContext): List<CapabilityDescriptor> = snapshot.filter { descriptor ->
        context.cloudExitAllowed || descriptor.dataExitPolicy == DataExitPolicy.LOCAL_ONLY
    }

    fun descriptor(id: String): CapabilityDescriptor? = byId[id]

    fun koogDescriptors(): List<ToolDescriptor> = snapshot.map { it.toKoogDescriptor() }
}
