package com.mamba.picme.domain.artifact

object ArtifactPresentationPolicy {
    fun rendererFor(artifact: Artifact): RendererHint? {
        val trust = ArtifactTrustDomain.entries.firstOrNull { it.name == artifact.owner } ?: return null
        if (trust == ArtifactTrustDomain.THIRD_PARTY) return RendererHint.MCP_APPS
        return when (artifact.kind) {
            ArtifactKind.PHOTO_SET -> RendererHint.NATIVE_PHOTO_GRID
            ArtifactKind.GENUI -> RendererHint.OPENUI
            ArtifactKind.HTML -> RendererHint.HTML
            ArtifactKind.CHART -> RendererHint.CHART
            ArtifactKind.MCP_APP -> RendererHint.MCP_APPS
            ArtifactKind.EDIT_RESULT -> RendererHint.NATIVE_EDIT_RESULT
            ArtifactKind.OPTIMIZE_CANDIDATES -> RendererHint.OPTIMIZE_CANDIDATES
            ArtifactKind.CLEANUP_PLAN -> RendererHint.CLEANUP_PLAN
            ArtifactKind.CLEANUP_REPORT -> RendererHint.CLEANUP_REPORT
            ArtifactKind.CLEANUP_REMINDER -> RendererHint.CLEANUP_REMINDER
            ArtifactKind.BROWSER_SNAPSHOT -> RendererHint.BROWSER_SNAPSHOT
            ArtifactKind.MEDIA -> RendererHint.NATIVE_MEDIA
        }
    }
}
