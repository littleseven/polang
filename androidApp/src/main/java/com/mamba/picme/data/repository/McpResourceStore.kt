package com.mamba.picme.data.repository

import android.content.Context
import com.mamba.picme.agent.core.mcp.McpResource
import java.io.File
import java.security.MessageDigest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject

class McpResourceStore(context: Context) {
    private val root = File(context.filesDir, "mcp_apps")
    private val resources = File(root, "resources")
    private val results = File(root, "results")
    private val json = Json { ignoreUnknownKeys = true }

    fun cacheResource(serverId: String, resource: McpResource): String {
        val htmlBytes = resource.text.encodeToByteArray()
        if (htmlBytes.size > MAX_MCP_RESOURCE_BYTES) throw McpResourceException("MCP App resource is too large")
        resources.mkdirs()
        val hash = sha256(htmlBytes)
        val base = "$serverId-$hash"
        atomicWrite(File(resources, "$base.html"), resource.text)
        atomicWrite(File(resources, "$base.meta.json"), resource.meta?.toString().orEmpty())
        return hash
    }

    fun cacheResult(serverId: String, result: JsonObject): String {
        val resultText = result.toString()
        if (resultText.encodeToByteArray().size > MAX_MCP_RESULT_BYTES) {
            throw McpResourceException("MCP result is too large")
        }
        results.mkdirs()
        val snapshotId = "$serverId-${java.util.UUID.randomUUID()}"
        atomicWrite(File(results, "$snapshotId.json"), resultText)
        return snapshotId
    }

    fun readResource(serverId: String, resourceHash: String, uri: String): McpResource {
        val base = "$serverId-$resourceHash"
        val html = cacheFile(resources, "$base.html")
        if (!html.isFile) throw McpResourceException("MCP App resource is unavailable")
        val metaFile = cacheFile(resources, "$base.meta.json").takeIf { it.isFile }
        val now = System.currentTimeMillis()
        html.setLastModified(now)
        metaFile?.setLastModified(now)
        return McpResource(
            uri = uri,
            mimeType = "text/html;profile=mcp-app",
            text = html.readText(),
            meta = metaFile?.readText()?.takeIf { it.isNotBlank() }?.let {
                json.parseToJsonElement(it) as? JsonObject
            },
        )
    }

    fun readResult(snapshotId: String): JsonObject {
        val file = cacheFile(results, "$snapshotId.json")
        if (!file.isFile) throw McpResourceException("MCP tool result snapshot is unavailable")
        file.setLastModified(System.currentTimeMillis())
        return json.parseToJsonElement(file.readText()) as JsonObject
    }

    internal fun rootDir(): File = root

    fun deleteResult(snapshotId: String) {
        cacheFile(results, "$snapshotId.json").delete()
    }

    fun deleteServer(serverId: String) {
        resources.listFiles()?.forEach { if (it.name.startsWith("$serverId-")) it.delete() }
        results.listFiles()?.forEach { if (it.name.startsWith("$serverId-")) it.delete() }
    }

    fun trimCache(limitBytes: Long = MAX_MCP_CACHE_BYTES, protectedFiles: Set<File> = emptySet()) {
        val resourceFiles = resources.listFiles().orEmpty().filter { it.isFile }.sortedBy { it.lastModified() }
        val resultFiles = results.listFiles().orEmpty().filter { it.isFile }.sortedBy { it.lastModified() }
        var total = (resourceFiles + resultFiles).sumOf { it.length() }
        resourceFiles.plus(resultFiles).forEach { file ->
            if (total <= limitBytes) return@forEach
            val candidates = resourcePair(file)
            if (candidates.any(protectedFiles::contains)) return@forEach
            candidates.forEach { candidate ->
                if (candidate.isFile) {
                    total -= candidate.length()
                    candidate.delete()
                }
            }
        }
    }

    private fun cacheFile(directory: File, name: String): File {
        val invalidName = name.isBlank() || name == "." || name == ".."
        if (invalidName || '/' in name || '\\' in name) throw McpResourceException("Invalid MCP cache key")
        return File(directory, name)
    }

    private fun atomicWrite(file: File, text: String) {
        if (file.isFile && file.length() == text.encodeToByteArray().size.toLong()) return
        val temp = File(file.parentFile, "${file.name}.tmp")
        temp.writeText(text)
        if (!temp.renameTo(file)) {
            temp.delete()
            throw McpResourceException("Unable to cache MCP App artifact")
        }
    }

    private fun resourcePair(file: File): List<File> = when {
        file.parentFile != resources -> listOf(file)
        file.name.endsWith(".meta.json") -> listOf(file, File(resources, file.name.removeSuffix(".meta.json") + ".html"))
        file.name.endsWith(".html") -> listOf(file, File(resources, file.name.removeSuffix(".html") + ".meta.json"))
        else -> listOf(file)
    }

    private fun sha256(bytes: ByteArray): String =
        MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }
}
