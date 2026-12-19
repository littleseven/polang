package com.mamba.picme.data.repository

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.mamba.picme.agent.core.intent.IntentId
import com.mamba.picme.agent.core.mcp.McpResource
import com.mamba.picme.agent.core.mcp.McpServerConfig
import com.mamba.picme.agent.core.mcp.McpTool
import com.mamba.picme.agent.core.mcp.modelText
import com.mamba.picme.agent.core.model.context.ReplyLanguage
import com.mamba.picme.domain.artifact.ArtifactDraft
import com.mamba.picme.domain.chat.ConversationStore
import com.mamba.picme.domain.chat.McpAppDisplayMode
import com.mamba.picme.domain.chat.MessagePart
import com.mamba.picme.domain.turn.TurnArtifactContext
import com.mamba.picme.domain.turn.TurnContext
import com.mamba.picme.domain.turn.TurnOrigin
import com.mamba.picme.domain.turn.TurnPresentation
import com.mamba.picme.domain.turn.TurnRuntimeOwner
import java.io.File
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28])
class McpAppArtifactRepositoryTest {
    private lateinit var context: Context
    private lateinit var repository: McpAppArtifactRepository
    private lateinit var turns: TurnArtifactContext
    private lateinit var conversations: RecordingConversationStore
    private var remoteResource = resource("<html>remote</html>")
    private val resourceReads = mutableListOf<Pair<String, String>>()

    @Before fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        turns = TurnArtifactContext()
        turns.set(turnContext)
        conversations = RecordingConversationStore()
        resourceReads.clear()
        repository = McpAppArtifactRepository(
            resources = McpResourceStore(context),
            resourceReader = { serverId, uri -> resourceReads += serverId to uri; remoteResource },
            turnContext = turns,
            conversationStore = conversations,
        )
    }

    @Test fun largeHtmlLivesInResourceStoreWhileDraftKeepsOpaqueReference() = runTest {
        val html = "<html>" + "x".repeat(875_290) + "</html>"
        val result = resultWithText("sunny")

        val text = onResult(server, uiTool, args, resource(html), result)

        assertTrue(text.startsWith("sunny\nartifact:"))
        val draft = consumeSingleDraft()
        assertEquals(html, repository.readResource(draft.toInteractiveApp()).text)
        assertEquals(result, repository.readResult(draft.toInteractiveApp()))
        assertEquals(uiTool.inputSchema.toString(), draft.metadata["inputSchemaJson"])
        assertEquals("https://weathersg.sausheong.dev", draft.metadata["serverOrigin"])
        assertFalse(draft.content.toString().contains(html))
    }

    @Test fun plainToolResultDoesNotCreateDraft() = runTest {
        val text = onResult(server, uiTool.copy(meta = null), args, null, resultWithText("plain"))
        assertEquals("plain", text)
        assertTrue(repository.consumeDraft("missing") == null)
    }

    @Test fun noActiveTurnReturnsTextWithoutPublishingDraft() = runTest {
        turns.clear(turnContext)
        val text = onResult(server, uiTool, args, resource("<html>map</html>"), resultWithText("map"))
        assertEquals("map", text)
    }

    @Test fun displayUpdateUsesArtifactMetadataRevisionBoundary() = runTest {
        onResult(server, uiTool, args, resource("<html>map</html>"), resultWithText("map"))
        val part = consumeSingleDraft().toInteractiveApp()

        repository.updateDisplay("agent_turn-1", part.toolCallId, McpAppDisplayMode.FULLSCREEN, 640)

        assertEquals(McpAppDisplayMode.FULLSCREEN.name, conversations.metadata[part.toolCallId]?.get("displayMode"))
        assertEquals("640", conversations.metadata[part.toolCallId]?.get("measuredHeightPx"))
    }

    @Test fun missingResourceKeepsResultSnapshotAndCanReloadWithoutCallingTool() = runTest {
        onResult(server, uiTool, args, null, resultWithText("retry"))
        val part = consumeSingleDraft().toInteractiveApp()
        expectResourceFailure { repository.readResource(part) }
        assertEquals("retry", repository.readResult(part).modelText())

        remoteResource = resource("<html>new</html>")
        val reloaded = repository.reloadResource("agent_turn-1", part)

        assertEquals(listOf(server.id to part.resourceUri), resourceReads)
        assertTrue(reloaded.resourceHash != part.resourceHash)
        assertEquals("<html>new</html>", repository.readResource(reloaded).text)
        assertEquals(reloaded.resourceHash, conversations.metadata[part.toolCallId]?.get("resourceHash"))
    }

    @Test fun oversizedResourceFallsBackToRetryableDraft() = runTest {
        val html = "x".repeat(MAX_MCP_RESOURCE_BYTES + 1)
        onResult(server, uiTool, args, resource(html), resultWithText("too large"))
        val part = consumeSingleDraft().toInteractiveApp()

        assertTrue(part.resourceHash.isEmpty())
        assertEquals("too large", repository.readResult(part).modelText())
        expectResourceFailure { repository.readResource(part) }
    }

    @Test fun cacheTrimDeletesOldestResourcePairAndProtectsNewWrites() = runTest {
        val root = File(context.filesDir, "mcp_apps")
        val resources = File(root, "resources").apply { mkdirs() }
        val results = File(root, "results").apply { mkdirs() }
        val oldHtml = File(resources, "weathersg-old.html").apply { writeText("1234567890") }
        val oldMeta = File(resources, "weathersg-old.meta.json").apply { writeText("1234567890") }
        val oldResult = File(results, "weathersg-old.json").apply { writeText("1234567890") }
        val newHtml = File(resources, "weathersg-new.html").apply { writeText("1234567890") }
        val newMeta = File(resources, "weathersg-new.meta.json").apply { writeText("1234567890") }
        val newResult = File(results, "weathersg-new.json").apply { writeText("1234567890") }
        listOf(oldHtml, oldMeta, oldResult).forEach { it.setLastModified(1_000) }
        listOf(newHtml, newMeta, newResult).forEach { it.setLastModified(2_000) }

        repository.trimCache(limitBytes = 30, protectedFiles = setOf(newHtml, newMeta, newResult))

        assertTrue(!oldHtml.exists() && !oldMeta.exists())
        assertTrue(newHtml.exists() && newMeta.exists() && newResult.exists())
        assertTrue(!oldResult.exists())
    }

    @Test fun deletingSessionRemovesOnlyItsResultSnapshots() = runTest {
        onResult(server, uiTool, args, resource("<html>map</html>"), resultWithText("map"))
        val part = consumeSingleDraft().toInteractiveApp()
        val result = File(context.filesDir, "mcp_apps/results/${part.resultSnapshotId}.json")

        repository.deleteSession("default")

        assertTrue(!result.exists())
        assertEquals("<html>map</html>", repository.readResource(part).text)
    }

    @Test fun photoRegionReadsOnlyMatchingSnapshot() = runTest {
        val localServer = server.copy(id = "polang", name = "PoLang", endpoint = "local://polang")
        val localTool = uiTool.copy(
            meta = Json.parseToJsonElement(
                """{"ui":{"resourceUri":"ui://polang/photo-map/v1.html"}}"""
            ) as kotlinx.serialization.json.JsonObject,
        )
        onResult(
            localServer,
            localTool,
            args,
            resource("<html>map</html>").copy(uri = "ui://polang/photo-map/v1.html"),
            photoMapResult(),
        )
        val part = consumeSingleDraft().toInteractiveApp()

        assertEquals(listOf(2L, 1L), repository.readPhotoRegion(part, "cell:100:200")?.mediaIds)
        assertEquals(null, repository.readPhotoRegion(part, "cell:999:999"))
        assertEquals(null, repository.readPhotoRegion(part.copy(resultSnapshotId = "other-message"), "cell:100:200"))
        assertEquals(null, repository.readPhotoRegion(part.copy(serverId = "weathersg"), "cell:100:200"))
        assertEquals(null, repository.readPhotoRegion(part.copy(resultSnapshotId = "../escape"), "cell:100:200"))
        File(context.filesDir, "mcp_apps/results/${part.resultSnapshotId}.json").delete()
        assertEquals(null, repository.readPhotoRegion(part, "cell:100:200"))
    }

    @Test fun deletedServerClearsFilesWithoutCallingTool() = runTest {
        onResult(server, uiTool, args, resource("<html>map</html>"), resultWithText("map"))
        val part = consumeSingleDraft().toInteractiveApp()

        repository.deleteServer(server.id)

        expectResourceFailure { repository.readResource(part) }
        assertTrue(resourceReads.isEmpty())
    }

    private var lastMarkerId: String? = null

    private suspend fun onResult(
        server: McpServerConfig,
        tool: McpTool,
        arguments: JsonObject,
        resource: McpResource?,
        result: JsonObject,
    ): String = repository.onResult(server, tool, arguments, resource, result).also { text ->
        lastMarkerId = Regex("artifact:([A-Za-z0-9_-]+)").find(text)?.groupValues?.get(1)
    }

    private fun consumeSingleDraft(): ArtifactDraft {
        val id = lastMarkerId ?: error("No artifact marker")
        return checkNotNull(repository.consumeDraft(id))
    }

    private fun ArtifactDraft.toInteractiveApp() = MessagePart.InteractiveApp(
        partId = "p0",
        toolCallId = metadata.getValue("toolCallId"),
        serverId = metadata.getValue("serverId"),
        toolName = metadata.getValue("toolName"),
        internalToolName = metadata.getValue("internalToolName"),
        resourceUri = metadata.getValue("resourceUri"),
        resourceHash = metadata.getValue("resourceHash"),
        argumentsJson = metadata.getValue("argumentsJson"),
        inputSchemaJson = metadata.getValue("inputSchemaJson"),
        resultText = metadata.getValue("resultText"),
        resultSnapshotId = metadata.getValue("resultSnapshotId"),
        summary = metadata["summary"],
        serverOrigin = metadata.getValue("serverOrigin"),
    )

    private val turnContext = TurnContext(
        "turn-1", "default", TurnOrigin.TEXT, IntentId.OPEN_QA,
        TurnRuntimeOwner.LOCAL, null, ReplyLanguage.SIMPLIFIED_CHINESE,
    )
    private val server = McpServerConfig("weathersg", "WeatherSG", "https://weathersg.sausheong.dev/mcp")
    private val uiTool = McpTool(
        name = "show_map",
        description = "map",
        inputSchema = Json.parseToJsonElement(
            """{"type":"object","properties":{"layer":{"type":"string","enum":["all"]}}}"""
        ) as kotlinx.serialization.json.JsonObject,
        meta = Json.parseToJsonElement("""{"ui":{"resourceUri":"ui://weather/map"}}""") as kotlinx.serialization.json.JsonObject,
        annotations = buildJsonObject { put("readOnlyHint", true) },
    )
    private val args = buildJsonObject { put("layer", "all") }

    private fun resource(html: String) = McpResource(
        uri = "ui://weather/map",
        mimeType = "text/html;profile=mcp-app",
        text = html,
        meta = Json.parseToJsonElement("""{"ui":{"prefersBorder":true}}""") as kotlinx.serialization.json.JsonObject,
    )

    private fun resultWithText(text: String) = buildJsonObject {
        put("content", kotlinx.serialization.json.JsonArray(listOf(buildJsonObject {
            put("type", "text")
            put("text", text)
        })))
        put("structuredContent", buildJsonObject { put("temperature", 26) })
    }

    private fun photoMapResult() = buildJsonObject {
        put("content", kotlinx.serialization.json.JsonArray(listOf(buildJsonObject {
            put("type", "text")
            put("text", "2 photos in 1 region")
        })))
        put("structuredContent", buildJsonObject {
            put("regions", kotlinx.serialization.json.JsonArray(listOf(buildJsonObject {
                put("id", "cell:100:200")
                put("centerLat", 1.002)
                put("centerLng", 2.002)
                put("mediaIds", kotlinx.serialization.json.JsonArray(listOf(
                    kotlinx.serialization.json.JsonPrimitive(2),
                    kotlinx.serialization.json.JsonPrimitive(1),
                )))
            })))
            put("unlocatedCount", 4)
        })
    }

    private suspend fun expectResourceFailure(call: suspend () -> Unit) {
        try {
            call()
            throw AssertionError("Expected McpResourceException")
        } catch (_: McpResourceException) {
        }
    }

    private class RecordingConversationStore : ConversationStore {
        val metadata = mutableMapOf<String, MutableMap<String, String>>()
        var lastMarkerId: String? = null
        override suspend fun appendUser(sessionId: String, text: String): String = "user"
        override suspend fun appendUserParts(sessionId: String, parts: List<MessagePart>): String = "user"
        override suspend fun appendAgentText(sessionId: String, text: String, modelUsed: String?): String = "agent"
        override suspend fun commitTurn(presentation: TurnPresentation, drafts: List<ArtifactDraft>): String {
            lastMarkerId = drafts.singleOrNull()?.artifactId
            return presentation.messageId
        }
        override suspend fun replaceParts(messageId: String, parts: List<MessagePart>): String = messageId
        override suspend fun replaceArtifact(messageId: String, draft: ArtifactDraft): String = messageId
        override suspend fun readArtifact(messageId: String): ArtifactDraft? = null
        override suspend fun searchTextHistory(sessionId: String, query: String, limit: Int) = emptyList<com.mamba.picme.domain.chat.ConversationHistoryEntry>()
        override suspend fun updateArtifactMetadata(
            messageId: String,
            artifactId: String,
            updates: Map<String, String>,
        ): String {
            metadata.getOrPut(artifactId) { mutableMapOf() }.putAll(updates)
            return messageId
        }
    }
}
