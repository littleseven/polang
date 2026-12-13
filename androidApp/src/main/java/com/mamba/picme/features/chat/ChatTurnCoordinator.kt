package com.mamba.picme.features.chat

import com.mamba.picme.agent.core.intent.IntentId
import com.mamba.picme.domain.artifact.ArtifactDraft
import com.mamba.picme.domain.artifact.PhotoSetArtifactFactory
import com.mamba.picme.domain.chat.ConversationStore
import com.mamba.picme.domain.chat.LlmPerformance
import com.mamba.picme.domain.chat.MessagePart
import com.mamba.picme.domain.chat.openui.OpenUiProgramSummary
import com.mamba.picme.domain.turn.DeliveryPolicy
import com.mamba.picme.domain.turn.TurnArtifactBuffer
import com.mamba.picme.domain.turn.TurnArtifactContext
import com.mamba.picme.domain.turn.TurnContext
import com.mamba.picme.domain.turn.TurnOrigin
import com.mamba.picme.domain.turn.TurnPresentation
import com.mamba.picme.domain.turn.TurnRuntimeOwner
import com.mamba.picme.domain.turn.TurnProjector
import com.mamba.picme.data.repository.McpAppArtifactRepository
import com.mamba.picme.features.chat.artifacts.ArtifactDraftFactories
import com.mamba.picme.features.chat.artifacts.PhotoSetArtifactDelivery
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch

class ChatTurnCoordinator(
    private val conversationStore: ConversationStore,
    private val projector: TurnProjector = TurnProjector(),
    private val turnArtifactContext: TurnArtifactContext? = null,
    private val mcpAppArtifactRepository: McpAppArtifactRepository? = null,
    private val scope: CoroutineScope? = null,
) {
    private val buffer = TurnArtifactBuffer()
    private val photos = PhotoSetArtifactDelivery()
    private var context: TurnContext? = null

    suspend fun beginTurn(context: TurnContext, query: String) {
        buffer.clear()
        this.context = context
        turnArtifactContext?.set(context)
        photos.beginTurn(context, query)
    }

    fun onToolResult(toolName: String, resultText: String) {
        photos.onToolResult(toolName, resultText)
        val artifactId = MCP_ARTIFACT_REGEX.find(resultText)?.groupValues?.get(1)
        val draft = artifactId?.let { mcpAppArtifactRepository?.consumeDraft(it) }
        if (draft != null) {
            checkNotNull(scope) { "MCP artifact delivery requires a turn scope" }.launch { publish(draft) }
        }
    }

    fun shouldRejectHtml(): Boolean = photos.shouldRejectHtml()

    fun hasActiveTurn(): Boolean = context != null

    fun activeContextOrNull(): TurnContext? = context

    fun currentMessageId(): String = "agent_${currentContext().turnId}"

    suspend fun publishMedia(
        uri: String,
        saved: Boolean,
        modelUsed: String? = null,
        performance: LlmPerformance? = null,
    ): String = publish(ArtifactDraftFactories.media(currentContext(), uri, saved), modelUsed, performance)

    suspend fun publishEditResult(
        uri: String,
        description: String,
        suggestions: List<String>,
        modelUsed: String? = null,
        performance: LlmPerformance? = null,
    ): String = publish(
        ArtifactDraftFactories.editResult(currentContext(), uri, description, suggestions),
        modelUsed,
        performance,
    )

    suspend fun publishOptimize(
        messageId: String,
        group: com.mamba.picme.domain.chat.OptimizeCandidateGroup,
        modelUsed: String? = null,
    ): String = publish(ArtifactDraftFactories.optimize(currentContext(), messageId, group), modelUsed)

    suspend fun replaceOptimize(
        messageId: String,
        sessionId: String,
        group: com.mamba.picme.domain.chat.OptimizeCandidateGroup,
        language: com.mamba.picme.agent.core.model.context.ReplyLanguage,
    ): String {
        val context = TurnContext(
            turnId = messageId.removePrefix("agent_"),
            sessionId = sessionId,
            origin = TurnOrigin.TASK,
            intent = IntentId.EDIT_IMAGE,
            runtimeOwner = TurnRuntimeOwner.LOCAL,
            traceId = null,
            replyLanguage = language,
        )
        val current = conversationStore.readArtifact(messageId) ?: return messageId
        val replacement = ArtifactDraftFactories.optimize(context, messageId, group).copy(
            artifactId = current.artifactId,
            sessionId = current.sessionId,
            originTurnId = current.originTurnId,
            taskId = current.taskId,
        )
        return conversationStore.replaceArtifact(messageId, replacement)
    }

    suspend fun publishHtml(html: String, summary: String?, display: String? = null): String =
        publish(ArtifactDraftFactories.html(currentContext(), html, summary, display))

    suspend fun publishChart(svg: String): String = publish(ArtifactDraftFactories.chart(currentContext(), svg))

    suspend fun publish(
        draft: ArtifactDraft,
        modelUsed: String? = null,
        performance: LlmPerformance? = null,
    ): String {
        buffer.put(draft)
        return projectAndCommit(modelUsed = modelUsed, performance = performance)
    }

    suspend fun publishDetached(
        context: TurnContext,
        draft: ArtifactDraft,
        modelUsed: String? = null,
        performance: LlmPerformance? = null,
    ): String {
        check(this.context == null) { "A detached artifact cannot replace an active turn" }
        beginTurn(context, "")
        return publish(draft, modelUsed, performance).also { clearTransientState() }
    }

    suspend fun appendText(
        sessionId: String,
        text: String,
        modelUsed: String? = null,
        performance: LlmPerformance? = null,
        reasoning: List<MessagePart.Reasoning> = emptyList(),
        sources: List<MessagePart.SourceUrl> = emptyList(),
    ): String {
        val turnId = java.util.UUID.randomUUID().toString()
        val content = reasoning + MessagePart.Text("p0", text) + sources
        return conversationStore.commitTurn(
            TurnPresentation(turnId, sessionId, content, performance, modelUsed = modelUsed),
            emptyList(),
        )
    }

    suspend fun finish(
        text: String,
        deliverables: Set<IntentId>,
        reasoning: List<MessagePart.Reasoning>,
        sources: List<MessagePart.SourceUrl>,
        performance: LlmPerformance?,
        allowGenUi: Boolean = true,
        modelUsed: String? = null,
    ) {
        photos.draft(deliverables)?.let { draft ->
            buffer.put(draft)
            projectAndCommit(
                reasoning = reasoning,
                sources = sources,
                performance = performance,
                modelUsed = modelUsed,
                slots = listOf(PhotoSetArtifactFactory.SLOT),
            )
            return
        }
        if (allowGenUi && OpenUiProgramSummary.looksLikeProgram(text)) {
            buffer.put(ArtifactDraftFactories.genui(currentContext(), text))
        }
        projectAndCommit(
            text = text.takeIf { it.isNotBlank() && (!allowGenUi || !OpenUiProgramSummary.looksLikeProgram(text)) },
            reasoning = reasoning,
            sources = sources,
            performance = performance,
            modelUsed = modelUsed,
        )
    }

    suspend fun clearTransientState() {
        buffer.clear()
        context?.let { turnArtifactContext?.clear(it) }
        context = null
        photos.clear()
    }

    private suspend fun projectAndCommit(
        text: String? = null,
        reasoning: List<MessagePart.Reasoning> = emptyList(),
        sources: List<MessagePart.SourceUrl> = emptyList(),
        performance: LlmPerformance? = null,
        modelUsed: String? = null,
        slots: List<String>? = null,
    ): String {
        val bufferedDrafts = buffer.drafts()
        val orderedSlots = slots ?: bufferedDrafts.map { it.slot }
        val drafts = bufferedDrafts.filter { it.slot in orderedSlots }
        val policy = if (orderedSlots.isEmpty()) {
            DeliveryPolicy.singleSlot("empty")
        } else {
            DeliveryPolicy.slots(orderedSlots)
        }
        val presentation = projector.project(
            context = currentContext(),
            policy = policy,
            buffer = buffer,
            textParts = listOfNotNull(text?.let { MessagePart.Text("txt-0", it) }),
            sources = sources,
            performance = performance,
            reasoning = reasoning,
        )
        return conversationStore.commitTurn(presentation.copy(modelUsed = modelUsed), drafts)
    }

    private fun currentContext(): TurnContext = checkNotNull(context) { "Turn has not started" }

    private companion object {
        val MCP_ARTIFACT_REGEX = Regex("(?:^|\\n)artifact:([A-Za-z0-9_-]+)(?:\\s|$)")
    }
}
