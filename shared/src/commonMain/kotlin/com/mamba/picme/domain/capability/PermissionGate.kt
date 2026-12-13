package com.mamba.picme.domain.capability

import com.mamba.picme.agent.core.model.command.CommandRisk

data class CapabilityInvocationContext(
    val grantedScopes: Set<String> = setOf("gallery.read"),
    val grantedPermissions: Set<String> = emptySet(),
    val cloudExecution: Boolean = false,
    val cloudExitAllowed: Boolean = true,
    val confirmedCapabilityIds: Set<String> = emptySet(),
)

sealed interface PermissionDecision {
    data object Allowed : PermissionDecision
    data class Denied(val reason: String) : PermissionDecision
}

class PermissionGate {
    fun authorize(
        descriptor: CapabilityDescriptor,
        context: CapabilityInvocationContext,
    ): PermissionDecision {
        val risk = descriptor.riskLevel
        val scopes = descriptor.scopes
        val dataExit = descriptor.dataExitPolicy
        if (risk == null || scopes == null || dataExit == null) {
            return PermissionDecision.Denied("capability_metadata_missing")
        }
        if (!context.grantedScopes.containsAll(scopes)) {
            return PermissionDecision.Denied("capability_scope_missing")
        }
        if (!context.grantedPermissions.containsAll(descriptor.requiredPermissions)) {
            return PermissionDecision.Denied("platform_permission_missing")
        }
        if (context.cloudExecution && !context.cloudExitAllowed && dataExit != DataExitPolicy.LOCAL_ONLY) {
            return PermissionDecision.Denied("cloud_exit_disabled")
        }
        if (risk != CommandRisk.READ_ONLY && descriptor.id !in context.confirmedCapabilityIds) {
            return PermissionDecision.Denied("confirmation_required")
        }
        return PermissionDecision.Allowed
    }
}
