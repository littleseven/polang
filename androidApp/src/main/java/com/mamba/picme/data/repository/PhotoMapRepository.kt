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

class PhotoMapRepository(
    private val context: Context,
    private val dao: MediaDao,
) {
    suspend fun build(): PhotoMapBuild = withContext(Dispatchers.IO) {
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
        val resource = if (regions.isEmpty()) {
            null
        } else {
            McpResource(
                uri = PHOTO_MAP_RESOURCE_URI,
                mimeType = "text/html;profile=mcp-app",
                text = PhotoMapHtml(
                    leafletJs = context.assets.open("photo_map/leaflet.js").reader().readText(),
                    leafletCss = context.assets.open("photo_map/leaflet.css").reader().readText(),
                    title = context.getString(R.string.photo_map_title),
                    unlocatedText = context.resources.getQuantityString(
                        R.plurals.photo_map_unlocated,
                        unlocatedCount,
                        unlocatedCount,
                    ),
                    fullscreenText = context.getString(R.string.photo_map_fullscreen),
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
        PhotoMapBuild(resource, result)
    }
}

data class PhotoMapBuild(
    val resource: McpResource?,
    val result: JsonObject,
)

private const val PHOTO_MAP_RESOURCE_URI = "ui://polang/photo-map/v1.html"
private const val OSM_TILE_ORIGIN = "https://tile.openstreetmap.org"
