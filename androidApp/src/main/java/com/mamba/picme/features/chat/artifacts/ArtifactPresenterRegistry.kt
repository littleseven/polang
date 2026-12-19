package com.mamba.picme.features.chat.artifacts

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import com.mamba.picme.domain.artifact.Artifact
import com.mamba.picme.domain.artifact.ArtifactContent
import com.mamba.picme.domain.artifact.ArtifactPayloadCodec
import com.mamba.picme.domain.artifact.ArtifactPresentationPolicy
import com.mamba.picme.domain.artifact.ArtifactRevision
import com.mamba.picme.domain.artifact.ArtifactStore
import com.mamba.picme.domain.artifact.RendererHint
import com.mamba.picme.domain.chat.HtmlCardDisplayMode
import com.mamba.picme.domain.chat.HtmlCardMeta
import com.mamba.picme.domain.chat.MessagePart
import com.mamba.picme.domain.chat.MessagePartsCodec
import com.mamba.picme.domain.chat.OptimizeCandidateGroup
import com.mamba.picme.features.chat.ChartSvgCard
import com.mamba.picme.features.chat.HtmlCard
import kotlinx.coroutines.flow.first

@Composable
fun ArtifactPresenterRegistry(
    ref: MessagePart.ArtifactRef,
    store: ArtifactStore,
    cacheKey: String,
    viewportHeightDp: Int,
    previewViewportHeightDp: Int,
    isListScrolling: Boolean,
    onOpenLink: (String) -> Unit,
    onOpenFullpage: (html: String, summary: String) -> Unit,
    onOpenMedia: (html: String, id: Long) -> Unit,
    onChartClick: (svg: String) -> Unit,
    onDisplayModeResolved: (HtmlCardDisplayMode, Int?) -> Unit,
) {
    val resolved by produceState<ResolvedArtifact?>(null, ref.artifactId, ref.revisionId) {
        val artifact = store.observe(ref.artifactId).first()
        val revision = store.revision(ref.artifactId, ref.revisionId)
        value = if (artifact == null || revision == null) null else ResolvedArtifact(artifact, revision)
    }
    val text = (resolved?.revision?.content as? ArtifactContent.Text)?.value
    val artifact = resolved?.artifact ?: return
    if (text == null) {
        Text(text = ref.fallbackSummary, color = MaterialTheme.colorScheme.onSurfaceVariant)
        return
    }
    when (ArtifactPresentationPolicy.rendererFor(artifact)) {
        RendererHint.HTML -> HtmlCard(
            html = text,
            meta = HtmlCardMeta(
                display = resolved?.revision?.metadata?.get("display"),
                displayMode = resolved?.revision?.metadata?.get("displayMode")
                    ?.let { runCatching { HtmlCardDisplayMode.valueOf(it) }.getOrNull() },
                measuredHeightPx = resolved?.revision?.metadata?.get("measuredHeightPx")?.toIntOrNull(),
                summary = resolved?.revision?.metadata?.get("summary") ?: ref.fallbackSummary,
            ),
            cacheKey = cacheKey,
            viewportHeightDp = viewportHeightDp,
            previewViewportHeightDp = previewViewportHeightDp,
            isListScrolling = isListScrolling,
            onOpenLink = onOpenLink,
            onOpenMedia = { id -> onOpenMedia(text, id) },
            onOpenFullpage = { onOpenFullpage(text, ref.fallbackSummary) },
            onDisplayModeResolved = onDisplayModeResolved,
        )
        RendererHint.CHART -> ChartSvgCard(svg = text, onClick = { onChartClick(text) })
        else -> Text(text = ref.fallbackSummary, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@Composable
fun rememberMediaArtifact(
    ref: MessagePart.ArtifactRef,
    store: ArtifactStore,
): String? = produceState<String?>(null, ref.artifactId, ref.revisionId) {
    value = (store.revision(ref.artifactId, ref.revisionId)?.content as? ArtifactContent.Reference)?.ref
}.value

@Composable
fun rememberEditArtifact(
    ref: MessagePart.ArtifactRef,
    store: ArtifactStore,
): MessagePart.EditResult? = produceState<MessagePart.EditResult?>(null, ref.artifactId, ref.revisionId) {
    val revision = store.revision(ref.artifactId, ref.revisionId)
    val content = revision?.content as? ArtifactContent.Reference
    value = content?.let {
        MessagePart.EditResult(
            partId = ref.partId,
            ref = it.ref,
            description = revision.metadata["description"] ?: ref.fallbackSummary,
            suggestions = revision.metadata["suggestions"]?.split('\n')?.filter(String::isNotBlank).orEmpty(),
        )
    }
}.value

@Composable
fun rememberCleanupPlanArtifact(
    ref: MessagePart.ArtifactRef,
    store: ArtifactStore,
): MessagePart.CleanupPlan? = produceState<MessagePart.CleanupPlan?>(null, ref.artifactId, ref.revisionId) {
    val metadata = store.revision(ref.artifactId, ref.revisionId)?.metadata ?: return@produceState
    value = MessagePart.CleanupPlan(
        partId = ref.partId,
        planId = metadata["planId"].orEmpty(),
        notice = metadata["notice"]?.let {
            runCatching { com.mamba.picme.domain.chat.CleanupPlanNotice.valueOf(it) }.getOrNull()
        },
    )
}.value

@Composable
fun rememberCleanupReportArtifact(
    ref: MessagePart.ArtifactRef,
    store: ArtifactStore,
): MessagePart.CleanupReport? = produceState<MessagePart.CleanupReport?>(null, ref.artifactId, ref.revisionId) {
    val content = store.revision(ref.artifactId, ref.revisionId)?.content as? ArtifactContent.Text
    value = content?.let { ArtifactPayloadCodec.cleanupReport(it.value) }
}.value

@Composable
fun rememberCleanupReminderArtifact(
    ref: MessagePart.ArtifactRef,
    store: ArtifactStore,
): MessagePart.CleanupReminder? = produceState<MessagePart.CleanupReminder?>(null, ref.artifactId, ref.revisionId) {
    val content = store.revision(ref.artifactId, ref.revisionId)?.content as? ArtifactContent.Text
    value = content?.let {
        MessagePartsCodec.decode("[${it.value}]")?.filterIsInstance<MessagePart.CleanupReminder>()?.singleOrNull()
    }
}.value

@Composable
fun rememberBrowserArtifact(
    ref: MessagePart.ArtifactRef,
    store: ArtifactStore,
): MessagePart.BrowserLive? = produceState<MessagePart.BrowserLive?>(null, ref.artifactId, ref.revisionId) {
    val content = store.revision(ref.artifactId, ref.revisionId)?.content as? ArtifactContent.Text
    value = content?.let { ArtifactPayloadCodec.browserSnapshot(it.value) }
}.value

@Composable
fun rememberInteractiveAppArtifact(
    ref: MessagePart.ArtifactRef,
    store: ArtifactStore,
): MessagePart.InteractiveApp? = produceState<MessagePart.InteractiveApp?>(null, ref.artifactId, ref.revisionId) {
    val revision = store.revision(ref.artifactId, ref.revisionId) ?: return@produceState
    val metadata = revision.metadata
    value = ArtifactPayloadCodec.interactiveApp(ref.partId, metadata)
}.value

@Composable
fun rememberOptimizeArtifact(
    ref: MessagePart.ArtifactRef,
    store: ArtifactStore,
): OptimizeCandidateGroup? = produceState<OptimizeCandidateGroup?>(null, ref.artifactId, ref.revisionId) {
    val content = store.revision(ref.artifactId, ref.revisionId)?.content as? ArtifactContent.Text
    value = content?.let { ArtifactPayloadCodec.optimizeCandidates(it.value) }
}.value

private data class ResolvedArtifact(
    val artifact: Artifact,
    val revision: ArtifactRevision,
)
