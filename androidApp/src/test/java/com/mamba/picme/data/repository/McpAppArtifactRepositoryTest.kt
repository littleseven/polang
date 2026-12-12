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
import com.mamba.picme.data.local.replacePartsMessage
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
        assertEquals("https://weathersg.sausheong.dev", part.serverOrigin)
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
    fun missingResourcePersistsRetryableTextPartAndResultSnapshot() = runTest {
        val text = repository.onResult(server, uiTool, args, null, resultWithText("retry"))

        assertEquals("retry", text)
        val part = db.chatMessageDao().getMessagesBySession("default").first().single()
            .decodeParts().single() as MessagePart.InteractiveApp
        assertTrue(part.resourceHash.isEmpty())
        expectResourceFailure { repository.readResource(part) }
        assertEquals("retry", repository.readResult(part).modelText())
    }

    @Test
    fun oversizedResourceFallsBackToRetryableTextPart() = runTest {
        val html = "x".repeat(MAX_MCP_RESOURCE_BYTES + 1)

        val text = repository.onResult(server, uiTool, args, resource(html), resultWithText("too large"))

        assertEquals("too large", text)
        val part = db.chatMessageDao().getMessagesBySession("default").first().single()
            .decodeParts().single() as MessagePart.InteractiveApp
        assertTrue(part.resourceHash.isEmpty())
        assertEquals("too large", repository.readResult(part).modelText())
    }

    @Test
    fun reloadReadsRemoteResourceAndUpdatesPartHashWithoutCallingTool() = runTest {
        repository.onResult(server, uiTool, args, resource("<html>old</html>"), resultWithText("map"))
        val row = db.chatMessageDao().getMessagesBySession("default").first().single()
        val original = row.decodeParts().single() as MessagePart.InteractiveApp
        File(context.filesDir, "mcp_apps/resources/${server.id}-${original.resourceHash}.html").delete()
        remoteResource = resource("<html>new</html>")

        val reloaded = repository.reloadResource(row.id, original)

        assertEquals(listOf(server.id to original.resourceUri), resourceReads)
        assertTrue(reloaded.resourceHash != original.resourceHash)
        assertEquals("<html>new</html>", repository.readResource(reloaded).text)
        val persisted = db.chatMessageDao().getMessageById(row.id)!!
            .decodeParts().single() as MessagePart.InteractiveApp
        assertEquals(reloaded.resourceHash, persisted.resourceHash)
        assertEquals(original.resultSnapshotId, persisted.resultSnapshotId)
    }

    @Test
    fun reloadUsesMessageIdAndPreservesLatestDisplayStateInMultiPartMessage() = runTest {
        repository.onResult(server, uiTool, args, resource("<html>old</html>"), resultWithText("map"))
        val row = db.chatMessageDao().getMessagesBySession("default").first().single()
        val original = row.decodeParts().single() as MessagePart.InteractiveApp
        val displayed = original.copy(displayMode = McpAppDisplayMode.FULLSCREEN, measuredHeightPx = 640)
        db.chatMessageDao().replacePartsMessage(
            row,
            listOf(MessagePart.Text(partId = "intro", markdown = "weather"), displayed),
        )
        remoteResource = resource("<html>new</html>")

        val reloaded = repository.reloadResource(row.id, original)

        assertEquals(McpAppDisplayMode.FULLSCREEN, reloaded.displayMode)
        assertEquals(640, reloaded.measuredHeightPx)
        val parts = db.chatMessageDao().getMessageById(row.id)!!.decodeParts()
        assertEquals("weather", (parts[0] as MessagePart.Text).markdown)
        assertEquals(reloaded.resourceHash, (parts[1] as MessagePart.InteractiveApp).resourceHash)
    }

    @Test
    fun cacheTrimDeletesOldestResourcePairAndProtectsNewWrites() = runTest {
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

    @Test
    fun deletingSessionRemovesOnlyItsResultSnapshots() = runTest {
        repository.onResult(server, uiTool, args, resource("<html>map</html>"), resultWithText("map"))
        val part = db.chatMessageDao().getMessagesBySession("default").first().single()
            .decodeParts().single() as MessagePart.InteractiveApp
        val result = File(context.filesDir, "mcp_apps/results/${part.resultSnapshotId}.json")

        repository.deleteSession("default")

        assertTrue(!result.exists())
        assertEquals("<html>map</html>", repository.readResource(part).text)
    }

    @Test
    fun photoRegionReadsOnlyMatchingSnapshot() = runTest {
        val localServer = server.copy(id = "polang", name = "PoLang", endpoint = "local://polang")
        val localTool = uiTool.copy(
            meta = Json.parseToJsonElement("""{"ui":{"resourceUri":"ui://polang/photo-map/v1.html"}}""")
                as kotlinx.serialization.json.JsonObject,
        )
        repository.onResult(
            localServer,
            localTool,
            args,
            resource("<html>map</html>").copy(uri = "ui://polang/photo-map/v1.html"),
            photoMapResult(),
        )
        val part = db.chatMessageDao().getMessagesBySession("default").first().single()
            .decodeParts().single() as MessagePart.InteractiveApp

        val region = repository.readPhotoRegion(part, "cell:100:200")

        assertEquals(listOf(2L, 1L), region?.mediaIds)
        assertEquals(null, repository.readPhotoRegion(part, "cell:999:999"))
        assertEquals(null, repository.readPhotoRegion(part.copy(resultSnapshotId = "other-message"), "cell:100:200"))
        assertEquals(null, repository.readPhotoRegion(part.copy(serverId = "weathersg"), "cell:100:200"))
        assertEquals(null, repository.readPhotoRegion(part.copy(resultSnapshotId = "../escape"), "cell:100:200"))
        File(context.filesDir, "mcp_apps/results/${part.resultSnapshotId}.json").delete()
        assertEquals(null, repository.readPhotoRegion(part, "cell:100:200"))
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
}
