package com.mamba.picme.domain.capability

import com.mamba.picme.agent.core.model.command.CommandRisk
import kotlin.test.Test
import kotlin.test.assertIs

class PermissionGateTest {
    private val gate = PermissionGate()

    @Test fun unknownExternalDeclarationFailsClosed() {
        val decision = gate.authorize(
            descriptor(
                executor = CapabilityExecutorKind.MCP,
                risk = null,
                scopes = null,
                dataExit = null,
            ),
            CapabilityInvocationContext(),
        )
        assertIs<PermissionDecision.Denied>(decision)
    }

    @Test fun cloudExitPolicyIsCheckedBeforeExecution() {
        val decision = gate.authorize(
            descriptor(dataExit = DataExitPolicy.REMOTE_TEXT),
            CapabilityInvocationContext(cloudExecution = true, cloudExitAllowed = false),
        )
        assertIs<PermissionDecision.Denied>(decision)
    }

    @Test fun nativeReadOnlyCapabilityRemainsAvailable() {
        val decision = gate.authorize(descriptor(), CapabilityInvocationContext())
        assertIs<PermissionDecision.Allowed>(decision)
    }

    @Test fun destructiveCapabilityRequiresExplicitConfirmation() {
        val descriptor = descriptor(risk = CommandRisk.DESTRUCTIVE)
        assertIs<PermissionDecision.Denied>(gate.authorize(descriptor, CapabilityInvocationContext()))
        assertIs<PermissionDecision.Allowed>(
            gate.authorize(
                descriptor,
                CapabilityInvocationContext(confirmedCapabilityIds = setOf(descriptor.id)),
            ),
        )
    }

    private fun descriptor(
        executor: CapabilityExecutorKind = CapabilityExecutorKind.NATIVE,
        risk: CommandRisk? = CommandRisk.READ_ONLY,
        scopes: Set<String>? = setOf("gallery.read"),
        dataExit: DataExitPolicy? = DataExitPolicy.LOCAL_ONLY,
    ) = CapabilityDescriptor(
        id = "search_media",
        version = 1,
        inputSchemaJson = """{"type":"object"}""",
        outputSchemaJson = """{"type":"string"}""",
        executorKind = executor,
        riskLevel = risk,
        scopes = scopes,
        dataExitPolicy = dataExit,
        requiredPermissions = emptySet(),
        timeoutMs = 20_000,
        idempotent = true,
        reversible = false,
        remoteInvocable = true,
        description = "搜索照片",
    )
}
