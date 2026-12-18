package com.mamba.picme.domain.artifact

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class ArtifactPresentationPolicyTest {
    @Test
    fun thirdPartyCannotEscalateToNativeOrFirstPartyRenderer() {
        ArtifactKind.entries.forEach { kind ->
            RendererHint.entries.forEach { hint ->
                assertEquals(
                    RendererHint.MCP_APPS,
                    ArtifactPresentationPolicy.rendererFor(artifact(kind, hint, ArtifactTrustDomain.THIRD_PARTY)),
                )
            }
        }
    }

    @Test
    fun firstPartyRendererIsDerivedFromKindNotUntrustedHint() {
        val expected = mapOf(
            ArtifactKind.PHOTO_SET to RendererHint.NATIVE_PHOTO_GRID,
            ArtifactKind.GENUI to RendererHint.OPENUI,
            ArtifactKind.HTML to RendererHint.HTML,
            ArtifactKind.CHART to RendererHint.CHART,
            ArtifactKind.MCP_APP to RendererHint.MCP_APPS,
            ArtifactKind.EDIT_RESULT to RendererHint.NATIVE_EDIT_RESULT,
            ArtifactKind.OPTIMIZE_CANDIDATES to RendererHint.OPTIMIZE_CANDIDATES,
            ArtifactKind.CLEANUP_PLAN to RendererHint.CLEANUP_PLAN,
            ArtifactKind.CLEANUP_REPORT to RendererHint.CLEANUP_REPORT,
            ArtifactKind.CLEANUP_REMINDER to RendererHint.CLEANUP_REMINDER,
            ArtifactKind.BROWSER_SNAPSHOT to RendererHint.BROWSER_SNAPSHOT,
            ArtifactKind.MEDIA to RendererHint.NATIVE_MEDIA,
        )
        expected.forEach { (kind, hint) ->
            val forgedHint = if (hint == RendererHint.HTML) RendererHint.NATIVE_MEDIA else RendererHint.HTML
            assertEquals(hint, ArtifactPresentationPolicy.rendererFor(artifact(kind, forgedHint, ArtifactTrustDomain.FIRST_PARTY)))
        }
        assertNull(ArtifactPresentationPolicy.rendererFor(artifact(ArtifactKind.HTML, RendererHint.HTML, ArtifactTrustDomain.FIRST_PARTY).copy(owner = "unknown")))
    }

    private fun artifact(kind: ArtifactKind, hint: RendererHint, trust: ArtifactTrustDomain) = Artifact(
        artifactId = "a",
        sessionId = "s",
        kind = kind,
        title = "title",
        owner = trust.name,
        originTurnId = "t",
        taskId = null,
        currentRevisionId = "r1",
        createdAt = 1,
        updatedAt = 1,
        rendererHint = hint,
        fallbackSummary = "summary",
    )
}
