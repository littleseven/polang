package com.mamba.picme.domain.chat.mcp

import kotlin.math.floor

object PhotoMapClusterer {
    fun cluster(points: List<PhotoGeoPoint>): List<PhotoMapRegion> {
        val cells = mutableMapOf<Pair<Int, Int>, MutableList<PhotoGeoPoint>>()
        points.distinctBy { it.id }
            .filter { it.latitude.isFinite() && it.longitude.isFinite() }
            .filter { it.latitude in MIN_LATITUDE..MAX_LATITUDE && it.longitude in MIN_LONGITUDE..MAX_LONGITUDE }
            .forEach { point ->
                val key = floor(point.latitude * GRID_SCALE).toInt() to floor(point.longitude * GRID_SCALE).toInt()
                cells.getOrPut(key) { mutableListOf() } += point
            }
        return cells.map { (cell, members) ->
            PhotoMapRegion(
                id = "cell:${cell.first}:${cell.second}",
                centerLat = members.map { it.latitude }.average(),
                centerLng = members.map { it.longitude }.average(),
                mediaIds = members
                    .sortedWith(compareByDescending<PhotoGeoPoint> { it.captureDate }.thenByDescending { it.id })
                    .map { it.id },
            )
        }.sortedWith(compareByDescending<PhotoMapRegion> { it.count }.thenBy { it.id })
    }
}

private const val GRID_SCALE = 100
private const val MIN_LATITUDE = -90.0
private const val MAX_LATITUDE = 90.0
private const val MIN_LONGITUDE = -180.0
private const val MAX_LONGITUDE = 180.0
