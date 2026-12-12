package com.mamba.picme.domain.chat.mcp

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlinx.serialization.json.add
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray

class PhotoMapClustererTest {
    @Test
    fun clustersStableCellsCentersAndMembers() {
        val regions = PhotoMapClusterer.cluster(
            listOf(
                PhotoGeoPoint(1, 1.0, 2.0, 100),
                PhotoGeoPoint(2, 1.004, 2.004, 200),
                PhotoGeoPoint(3, 1.01, 2.0, 300),
                PhotoGeoPoint(2, 1.004, 2.004, 200),
                PhotoGeoPoint(4, 91.0, 2.0, 400),
                PhotoGeoPoint(5, Double.NaN, 2.0, 500),
            ),
        )

        assertEquals(listOf("cell:100:200", "cell:101:200"), regions.map { it.id })
        assertEquals(listOf(2L, 1L), regions[0].mediaIds)
        assertEquals(2, regions[0].count)
        assertEquals(1.002, regions[0].centerLat)
        assertEquals(2.002, regions[0].centerLng)
        assertEquals(listOf(3L), regions[1].mediaIds)
    }

    @Test
    fun negativeCoordinatesUseFloorAndResultRoundTrips() {
        val region = PhotoMapClusterer.cluster(
            listOf(PhotoGeoPoint(9, -0.001, -0.001, 100)),
        ).single()
        val result = buildJsonObject {
            putJsonArray("regions") {
                add(
                    kotlinx.serialization.json.buildJsonObject {
                        put("id", region.id)
                        put("centerLat", region.centerLat)
                        put("centerLng", region.centerLng)
                        putJsonArray("mediaIds") { region.mediaIds.forEach { add(it) } }
                    },
                )
            }
            put("unlocatedCount", 7)
        }

        assertEquals("cell:-1:-1", region.id)
        assertEquals(listOf(region), PhotoMapResultCodec.regionsFromResult(result))
    }

    @Test
    fun resultRoundTripPreservesCaptureDateOrderAndRejectsInvalidCenters() {
        val region = PhotoMapClusterer.cluster(
            listOf(
                PhotoGeoPoint(1, 1.0, 2.0, 300),
                PhotoGeoPoint(2, 1.001, 2.001, 100),
            ),
        ).single()
        val result = buildJsonObject {
            putJsonArray("regions") {
                add(
                    buildJsonObject {
                        put("id", region.id)
                        put("centerLat", region.centerLat)
                        put("centerLng", region.centerLng)
                        putJsonArray("mediaIds") { region.mediaIds.forEach { add(it) } }
                    },
                )
            }
        }

        assertEquals(listOf(1L, 2L), region.mediaIds)
        assertEquals(listOf(1L, 2L), PhotoMapResultCodec.regionsFromResult(result).single().mediaIds)
        val invalid = buildJsonObject {
            putJsonArray("regions") {
                add(buildJsonObject {
                    put("id", region.id)
                    put("centerLat", Double.NaN)
                    put("centerLng", region.centerLng)
                    putJsonArray("mediaIds") { add(1L) }
                })
                add(buildJsonObject {
                    put("id", region.id)
                    put("centerLat", 91.0)
                    put("centerLng", region.centerLng)
                    putJsonArray("mediaIds") { add(2L) }
                })
            }
        }
        assertTrue(PhotoMapResultCodec.regionsFromResult(invalid).isEmpty())
    }

    @Test
    fun emptyAndInvalidInputsProduceNoRegions() {
        assertTrue(PhotoMapClusterer.cluster(emptyList()).isEmpty())
        assertTrue(PhotoMapClusterer.cluster(listOf(PhotoGeoPoint(1, 0.0, 181.0, 1))).isEmpty())
    }
}
