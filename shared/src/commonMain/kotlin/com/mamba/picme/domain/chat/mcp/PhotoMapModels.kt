package com.mamba.picme.domain.chat.mcp

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.longOrNull

@Serializable
data class PhotoGeoPoint(
    val id: Long,
    val latitude: Double,
    val longitude: Double,
    val captureDate: Long,
)

@Serializable
data class PhotoMapRegion(
    val id: String,
    val centerLat: Double,
    val centerLng: Double,
    val mediaIds: List<Long>,
) {
    val count: Int get() = mediaIds.size
}

object PhotoMapResultCodec {
    fun regionsFromResult(result: JsonObject): List<PhotoMapRegion> {
        val container = (result["structuredContent"] as? JsonObject) ?: result
        return (container["regions"] as? JsonArray).orEmpty().mapNotNull { element ->
            val value = element as? JsonObject ?: return@mapNotNull null
            val id = (value["id"] as? JsonPrimitive)?.contentOrNull?.takeIf { it.isNotBlank() }
                ?: return@mapNotNull null
            val centerLat = (value["centerLat"] as? JsonPrimitive)?.doubleOrNull
                ?: return@mapNotNull null
            val centerLng = (value["centerLng"] as? JsonPrimitive)?.doubleOrNull
                ?: return@mapNotNull null
            if (!centerLat.isFinite() || centerLat !in -90.0..90.0 ||
                !centerLng.isFinite() || centerLng !in -180.0..180.0
            ) {
                return@mapNotNull null
            }
            val mediaIds = (value["mediaIds"] as? JsonArray).orEmpty()
                .mapNotNull { (it as? JsonPrimitive)?.longOrNull }
                .distinct()
            if (mediaIds.isEmpty()) return@mapNotNull null
            PhotoMapRegion(id, centerLat, centerLng, mediaIds)
        }
    }
}
