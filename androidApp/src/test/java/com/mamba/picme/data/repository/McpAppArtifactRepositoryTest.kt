package com.mamba.picme.data.repository

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.mamba.picme.agent.core.mcp.McpResource
import com.mamba.picme.agent.core.mcp.McpServerConfig
import com.mamba.picme.agent.core.mcp.McpTool
import com.mamba.picme.agent.core.mcp.modelText
import com.mamba.picme.data.local.AppDatabase
import com.mamba.picme.data.local.decodeParts
import com.mamba.picme.domain.chat.McpAppDisplayMode
import com.mamba.picme.domain.chat.MessagePart
import java.io.File
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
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
    private lateinit var db: AppDatabase
    private lateinit var repository: McpAppArtifactRepository
    private lateinit var remoteResource: McpResource
    private val resourceReads = mutableListOf<Pair<String, String>>()

    @Before fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        db = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java).allowMainThreadQueries().build()
        remoteResource = resource("<html>remote</html>")
        resourceReads.clear()
        repository = McpAppArtifactRepository(
            context = context,
            dao = db.chatMessageDao(),
            resourceReader = { serverId, uri ->
                resourceReads += serverId to uri
                remoteResource
            },
        ) { "default" }
    }

    @After fun tearDown() { db.close() }

    @Test
    fun largeHtmlLivesInFilesWhileRoomKeepsSmallPart() = runTest {
        val html = "<html>" + "x".repeat(875_290) + "</html>"
        val result = resultWithText("sunny")

        val text = repository.onResult(server, uiTool, args, resource(html), result)

        assertEquals("sunny", text)
        val row = db.chatMessageDao().getMessagesBySession("default").first().single()
        val part = row.decodeParts().single() as MessagePart.InteractiveApp
        assertTrue(row.partsJson.length < 4_000)
        assertEquals(html, repository.readResource(part).text)
        assertEquals(result, repository.readResult(part))
        assertEquals(uiTool.inputSchema.toString(), part.inputSchemaJson)
        assertEquals("sunny", result.modelText())
    }

    @Test
    fun plainToolResultDoesNotCreateCard() = runTest {
        val text = repository.onResult(server, uiTool.copy(meta = null), args, null, resultWithText("plain"))
        assertEquals("plain", text)
        assertTrue(db.chatMessageDao().getMessagesBySession("default").first().isEmpty())
    }

    @Test
    fun displayUpdateChangesOnlyTargetPart() = runTest {
        repository.onResult(server, uiTool, args, resource("<html>map</html>"), resultWithText("map"))
        val row = db.chatMessageDao().getMessagesBySession("default").first().single()
        val part = row.decodeParts().single() as MessagePart.InteractiveApp

        repository.updateDisplay(row.id, part.partId, McpAppDisplayMode.FULLSCREEN, 640)

        val updated = db.chatMessageDao().getMessageById(row.id)!!.decodeParts().single() as MessagePart.InteractiveApp
        assertEquals(McpAppDisplayMode.FULLSCREEN, updated.displayMode)
        assertEquals(640, updated.measuredHeightPx)
        assertEquals(part.resourceHash, updated.resourceHash)
    }

    @Test
    fun oversizedResourceIsRejectedWithoutWritingRow() = runTest {
        val html = "x".repeat(MAX_MCP_RESOURCE_BYTES + 1)
        expectResourceFailure {
            repository.onResult(server, uiTool, args, resource(html), resultWithText("too large"))
        }
        assertTrue(db.chatMessageDao().getMessagesBySession("default").first().isEmpty())
    }

    @Test
    fun reloadReadsRemoteResourceAndUpdatesPartHashWithoutCallingTool() = runTest {
        repository.onResult(server, uiTool, args, resource("<html>old</html>"), resultWithText("map"))
        val row = db.chatMessageDao().getMessagesBySession("default").first().single()
        val original = row.decodeParts().single() as MessagePart.InteractiveApp
        File(context.filesDir, "mcp_apps/resources/${server.id}-${original.resourceHash}.html").delete()
        remoteResource = resource("<html>new</html>")

        val reloaded = repository.reloadResource(original)

        assertEquals(listOf(server.id to original.resourceUri), resourceReads)
        assertTrue(reloaded.resourceHash != original.resourceHash)
        assertEquals("<html>new</html>", repository.readResource(reloaded).text)
        val persisted = db.chatMessageDao().getMessageById(row.id)!!
            .decodeParts().single() as MessagePart.InteractiveApp
        assertEquals(reloaded.resourceHash, persisted.resourceHash)
        assertEquals(original.resultSnapshotId, persisted.resultSnapshotId)
    }

    @Test
    fun deletedServerClearsFilesButKeepsTextPart() = runTest {
        repository.onResult(server, uiTool, args, resource("<html>map</html>"), resultWithText("map"))
        val row = db.chatMessageDao().getMessagesBySession("default").first().single()
        val part = row.decodeParts().single() as MessagePart.InteractiveApp

        repository.deleteServer(server.id)

        expectResourceFailure { repository.readResource(part) }
        assertEquals("map", row.decodeParts().single().let { (it as MessagePart.InteractiveApp).resultText })
        assertNotNull(db.chatMessageDao().getMessageById(row.id))
    }

    private val server = McpServerConfig("weathersg", "WeatherSG", "https://weathersg.sausheong.dev/mcp")
    private val uiTool = McpTool(
        name = "show_map",
        description = "map",
        inputSchema = Json.parseToJsonElement("""{
          "type": "object",
          "properties": {"layer": {"type": "string", "enum": ["all"]}}
        }""") as kotlinx.serialization.json.JsonObject,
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

    private suspend fun expectResourceFailure(call: suspend () -> Unit) {
        try {
            call()
            throw AssertionError("Expected McpResourceException")
        } catch (_: McpResourceException) {
        }
    }
}
