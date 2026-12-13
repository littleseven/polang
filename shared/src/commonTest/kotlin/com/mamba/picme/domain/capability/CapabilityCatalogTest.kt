package com.mamba.picme.domain.capability

import com.mamba.picme.agent.core.inference.remote.tool.cloudCapabilityDescriptors
import com.mamba.picme.agent.core.model.command.CommandRisk
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class CapabilityCatalogTest {
    @Test fun directoryAndKoogProjectionShareTheSameDescriptorSnapshot() {
        val local = descriptor("local", DataExitPolicy.LOCAL_ONLY)
        val remote = descriptor("remote", DataExitPolicy.REMOTE_TEXT)
        val catalog = CapabilityCatalog(listOf(local, remote))

        assertEquals(local, catalog.descriptor("local"))
        assertEquals(listOf(local), catalog.descriptors(CapabilityQueryContext(cloudExitAllowed = false)))
        assertEquals(listOf(local, remote), catalog.descriptors(CapabilityQueryContext(cloudExitAllowed = true)))
        assertEquals(listOf("local", "remote"), catalog.koogDescriptors().map { it.name })
    }

    @Test fun cloudToolDeclarationsProjectToDescriptorsWithSchemaAndRisk() {
        val descriptors = cloudCapabilityDescriptors()
        val search = descriptors.first { it.id == "search_media" }

        assertEquals(CommandRisk.READ_ONLY, search.riskLevel)
        assertEquals(setOf("gallery.read"), search.scopes)
        assertEquals(DataExitPolicy.TEXT_METADATA, search.dataExitPolicy)
        val koog = CapabilityCatalog(descriptors).koogDescriptors().first { it.name == "search_media" }
        assertEquals(listOf("query", "person", "fromMs", "toMs", "hasFace", "mediaType"), koog.requiredParameters.map { it.name })
    }

    @Test fun unknownCapabilityIsAbsent() {
        assertNull(CapabilityCatalog(emptyList()).descriptor("unknown"))
    }

    private fun descriptor(id: String, dataExit: DataExitPolicy) = CapabilityDescriptor(
        id = id,
        version = 1,
        inputSchemaJson = """{"type":"object"}""",
        outputSchemaJson = """{"type":"string"}""",
        executorKind = CapabilityExecutorKind.NATIVE,
        riskLevel = CommandRisk.READ_ONLY,
        scopes = setOf("gallery.read"),
        dataExitPolicy = dataExit,
        requiredPermissions = emptySet(),
        timeoutMs = 20_000,
        idempotent = true,
        reversible = false,
        remoteInvocable = true,
        description = id,
    )
}
