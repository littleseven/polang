package com.mamba.picme.data.repository

import android.content.Context
import com.mamba.picme.R
import com.mamba.picme.agent.core.mcp.McpResource
import com.mamba.picme.data.local.MediaDao
import com.mamba.picme.domain.chat.mcp.PhotoGeoPoint
import com.mamba.picme.domain.chat.mcp.PhotoMapClusterer
import com.mamba.picme.domain.chat.mcp.PhotoMapRegion
import com.mamba.picme.features.chat.mcp.PhotoMapHtml
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.add
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject

fun interface PhotoMapArtifactSource {
    suspend fun build(): PhotoMapBuild
}

class PhotoMapRepository(
    private val context: Context,
    private val dao: MediaDao,
) : PhotoMapArtifactSource {
    override suspend fun build(): PhotoMapBuild = withContext(Dispatchers.IO) {
        val regions = PhotoMapClusterer.cluster(
            dao.getPhotoMapPoints().map { PhotoGeoPoint(it.id, it.latitude, it.longitude, it.captureDate) },
        )
        val unlocatedCount = dao.getUnlocatedMediaCount()
        val locatedCount = regions.sumOf { it.count }
        val summary = "$locatedCount geotagged photos in ${regions.size} regions; " +
            "$unlocatedCount photos have no location."
        val result = buildJsonObject {
            putJsonArray("content") {
                add(
                    buildJsonObject {
                        put("type", "text")
                        put("text", summary)
                    },
                )
            }
            putJsonObject("structuredContent") {
                put("regions", Json.encodeToJsonElement(ListSerializer(PhotoMapRegion.serializer()), regions))
                put("unlocatedCount", unlocatedCount)
            }
        }
        val resource = if (regions.isEmpty()) null else renderResource(unlocatedCount)
        PhotoMapBuild(resource, result)
    }

    fun renderResource(unlocatedCount: Int = 0): McpResource {
        val leafletJs = context.assets.open("photo_map/leaflet.js").bufferedReader().use { it.readText() }
        val leafletCss = context.assets.open("photo_map/leaflet.css").bufferedReader().use { it.readText() }
        return McpResource(
            uri = PHOTO_MAP_RESOURCE_URI,
            mimeType = "text/html;profile=mcp-app",
            text = PhotoMapHtml(
                leafletJs = leafletJs,
                leafletCss = leafletCss,
                title = context.getString(R.string.photo_map_title),
                unlocatedText = if (unlocatedCount > 0) {
                    context.resources.getQuantityString(R.plurals.photo_map_unlocated, unlocatedCount, unlocatedCount)
                } else {
                    ""
                },
                fullscreenText = context.getString(R.string.photo_map_fullscreen),
                retryText = context.getString(R.string.mcp_app_retry),
            ).render(),
            meta = buildJsonObject {
                putJsonObject("ui") {
                    putJsonObject("csp") {
                        putJsonArray("resourceDomains") { add(OSM_TILE_ORIGIN) }
                    }
                }
            },
        )
    }
}

data class PhotoMapBuild(
    val resource: McpResource?,
    val result: JsonObject,
)

private const val PHOTO_MAP_RESOURCE_URI = "ui://polang/photo-map/v1.html"
private const val OSM_TILE_ORIGIN = "https://tile.openstreetmap.de"
