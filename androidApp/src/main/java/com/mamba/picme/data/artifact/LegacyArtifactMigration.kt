package com.mamba.picme.data.artifact

import androidx.room.withTransaction
import com.mamba.picme.agent.core.intent.IntentId
import com.mamba.picme.agent.core.mcp.McpArtifactDraftFactory
import com.mamba.picme.agent.core.model.context.ReplyLanguage
import com.mamba.picme.core.common.Logger
import com.mamba.picme.data.local.AppDatabase
import com.mamba.picme.data.local.ChatMessageEntity
import com.mamba.picme.data.local.decodeParts
import com.mamba.picme.data.local.replacePartsMessage
import com.mamba.picme.domain.artifact.ArtifactContent
import com.mamba.picme.domain.artifact.ArtifactDraft
import com.mamba.picme.domain.artifact.ArtifactKind
import com.mamba.picme.domain.artifact.ArtifactStore
import com.mamba.picme.domain.artifact.ArtifactTrustDomain
import com.mamba.picme.domain.artifact.RendererHint
import com.mamba.picme.domain.chat.MessagePart
import com.mamba.picme.domain.chat.MessagePartsCodec
import com.mamba.picme.domain.chat.ModelInputRole
import com.mamba.picme.domain.chat.OptimizeCandidateGroup
import com.mamba.picme.domain.chat.roleOf
import com.mamba.picme.domain.turn.TurnContext
import com.mamba.picme.domain.turn.TurnOrigin
import com.mamba.picme.domain.turn.TurnRuntimeOwner
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.json.Json

class LegacyArtifactMigration(
    private val db: AppDatabase,
    private val store: ArtifactStore = AndroidArtifactStore(db),
    private val beforeReplace: (ChatMessageEntity) -> Unit = {},
) {
    private val mutex = Mutex()
    private var completed = false

    suspend fun migrateBatch() {
        mutex.withLock {
            if (completed) return@withLock
            db.chatMessageDao().getAllMessages().forEach { row ->
                runCatching { migrateRow(row) }.onFailure {
                    Logger.w(TAG, "Legacy artifact migration deferred: ${row.id}: ${it.message}")
                }
            }
            completed = true
        }
    }

    private suspend fun migrateRow(row: ChatMessageEntity) {
        val role = roleOf(row.role)
        val originals = row.decodeParts()
        val drafts = originals.map { part -> draftFor(row, role, part) }
        if (drafts.all { it == null }) return
        drafts.filterNotNull().forEach { store.commit(it) }
        db.withTransaction {
            beforeReplace(row)
            val parts = originals.mapIndexed { index, part ->
                val draft = drafts[index]
                if (draft == null) {
                    part
                } else {
                    MessagePart.ArtifactRef(
                        partId = part.partId,
                        artifactId = draft.artifactId,
                        revisionId = draft.revisionId,
                        fallbackSummary = draft.fallbackSummary,
                        presentationHint = draft.rendererHint.name,
                    )
                }
            }
            db.chatMessageDao().replacePartsMessage(row, parts)
        }
    }

    private fun draftFor(
        row: ChatMessageEntity,
        role: ModelInputRole,
        part: MessagePart,
    ): ArtifactDraft? {
        val payload = when (part) {
            is MessagePart.Chart,
            is MessagePart.HtmlCard,
            is MessagePart.OpenUiCard,
            is MessagePart.InteractiveApp,
            is MessagePart.EditResult,
            -> cardPayload(row, part)
            is MessagePart.OptimizeCandidates,
            is MessagePart.CleanupPlan,
            is MessagePart.CleanupReport,
            is MessagePart.BrowserLive,
            is MessagePart.Image,
            -> toolPayload(row, role, part)
            else -> null
        } ?: return null
        return ArtifactDraft(
            artifactId = "legacy:${row.id}:${part.partId}",
            sessionId = row.sessionId,
            kind = payload.kind,
            slot = payload.kind.name.lowercase(),
            revisionId = "r1",
            content = payload.content,
            rendererHint = payload.hint,
            fallbackSummary = fallbackSummary(part),
            trustDomain = payload.trust,
            originTurnId = "legacy:${row.id}",
            taskId = null,
            metadata = payload.metadata,
        )
    }

    private fun cardPayload(row: ChatMessageEntity, part: MessagePart): DraftPayload = when (part) {
        is MessagePart.Chart -> DraftPayload(
            kind = ArtifactKind.CHART,
            hint = RendererHint.CHART,
            content = ArtifactContent.Text(part.svg, "image/svg+xml"),
        )
        is MessagePart.HtmlCard -> DraftPayload(
            kind = ArtifactKind.HTML,
            hint = RendererHint.HTML,
            content = ArtifactContent.Text(part.html, "text/html"),
            metadata = buildMap {
                part.meta.display?.let { display -> put("display", display) }
                part.meta.displayMode?.let { mode -> put("displayMode", mode.name) }
                part.meta.measuredHeightPx?.let { height -> put("measuredHeightPx", height.toString()) }
                part.meta.summary?.let { summary -> put("summary", summary) }
            },
        )
        is MessagePart.OpenUiCard -> DraftPayload(
            kind = ArtifactKind.GENUI,
            hint = RendererHint.OPENUI,
            content = ArtifactContent.Text(part.program, "application/x-openui"),
            metadata = buildMap {
                part.viewState?.let { state -> put("viewState", state) }
                part.langVersion?.let { version -> put("langVersion", version.toString()) }
            },
        )
        is MessagePart.InteractiveApp -> {
            val draft = McpArtifactDraftFactory.create(migrationContext(row), part)
            DraftPayload(
                kind = draft.kind,
                hint = draft.rendererHint,
                content = draft.content,
                metadata = draft.metadata,
                trust = draft.trustDomain,
            )
        }
        is MessagePart.EditResult -> DraftPayload(
            kind = ArtifactKind.EDIT_RESULT,
            hint = RendererHint.NATIVE_EDIT_RESULT,
            content = part.ref?.let { ref -> ArtifactContent.Reference(ref, "image/*") }
                ?: ArtifactContent.Text(part.description, "text/plain"),
            metadata = mapOf(
                "description" to part.description,
                "suggestions" to part.suggestions.joinToString("\n"),
                "saved" to part.saved.toString(),
            ),
        )
        else -> error("Not a card part: ${part::class.simpleName}")
    }

    private fun toolPayload(row: ChatMessageEntity, role: ModelInputRole, part: MessagePart): DraftPayload? = when (part) {
        is MessagePart.OptimizeCandidates -> DraftPayload(
            kind = ArtifactKind.OPTIMIZE_CANDIDATES,
            hint = RendererHint.OPTIMIZE_CANDIDATES,
            content = ArtifactContent.Text(
                Json.encodeToString(OptimizeCandidateGroup.serializer(), part.group),
                "application/json",
            ),
            metadata = mapOf("messageId" to row.id),
        )
        is MessagePart.CleanupPlan -> DraftPayload(
            kind = ArtifactKind.CLEANUP_PLAN,
            hint = RendererHint.CLEANUP_PLAN,
            content = ArtifactContent.Reference(part.planId, "application/x-cleanup-plan"),
            metadata = buildMap {
                put("planId", part.planId)
                part.notice?.let { notice -> put("notice", notice.name) }
            },
        )
        is MessagePart.CleanupReport -> DraftPayload(
            kind = ArtifactKind.CLEANUP_REPORT,
            hint = RendererHint.CLEANUP_REPORT,
            content = ArtifactContent.Text(MessagePartsCodec.encodePart(part), "application/x-cleanup-report"),
            metadata = mapOf("planId" to part.planId),
        )
        is MessagePart.BrowserLive -> DraftPayload(
            kind = ArtifactKind.BROWSER_SNAPSHOT,
            hint = RendererHint.BROWSER_SNAPSHOT,
            content = ArtifactContent.Text(MessagePartsCodec.encodePart(part), "application/x-polang-browser"),
            metadata = mapOf("sessionId" to part.sessionId),
        )
        is MessagePart.Image -> if (role == ModelInputRole.USER) {
            null
        } else {
            DraftPayload(
                kind = ArtifactKind.MEDIA,
                hint = RendererHint.NATIVE_MEDIA,
                content = ArtifactContent.Reference(part.ref, "image/*"),
                metadata = mapOf("saved" to part.saved.toString()),
            )
        }
        else -> null
    }

    private data class DraftPayload(
        val kind: ArtifactKind,
        val hint: RendererHint,
        val content: ArtifactContent,
        val metadata: Map<String, String> = emptyMap(),
        val trust: ArtifactTrustDomain = ArtifactTrustDomain.FIRST_PARTY,
    )

    private fun fallbackSummary(part: MessagePart): String = when (part) {
        is MessagePart.Chart -> "Chart"
        is MessagePart.HtmlCard -> part.meta.summary ?: "HTML"
        is MessagePart.OpenUiCard -> part.fallbackSummary
        is MessagePart.InteractiveApp -> part.summary ?: part.resultText
        is MessagePart.EditResult -> part.description
        is MessagePart.OptimizeCandidates -> part.group.scene
        is MessagePart.CleanupPlan -> part.notice?.name ?: part.planId
        is MessagePart.CleanupReport -> "${part.trashedCount} · ${part.freedBytes}"
        is MessagePart.BrowserLive -> part.resultSummary ?: part.pageTitle.ifBlank { part.currentUrl }
        is MessagePart.Image -> part.ref
        else -> ""
    }

    private fun migrationContext(row: ChatMessageEntity) = TurnContext(
        turnId = "legacy:${row.id}",
        sessionId = row.sessionId,
        origin = TurnOrigin.TASK,
        intent = IntentId.OPEN_QA,
        runtimeOwner = TurnRuntimeOwner.LOCAL,
        traceId = null,
        replyLanguage = ReplyLanguage.SIMPLIFIED_CHINESE,
    )

    private companion object {
        const val TAG = "ArtifactMigration"
    }
}
