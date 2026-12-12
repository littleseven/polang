package com.mamba.picme.features.chat.openui

import com.mamba.picme.domain.chat.openui.OpenUiValue
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class OpenUiActionChannelsTest {

    @Test
    fun `navigate wire names takesParam and event resolution enforce closed destination set`() {
        mapOf(
            "gallery" to OpenUiNavigateTarget.GALLERY,
            "gallery_search" to OpenUiNavigateTarget.GALLERY_SEARCH,
            "organize" to OpenUiNavigateTarget.ORGANIZE,
            "people" to OpenUiNavigateTarget.PEOPLE,
            "memory" to OpenUiNavigateTarget.MEMORY,
            "task_center" to OpenUiNavigateTarget.TASK_CENTER,
            "settings" to OpenUiNavigateTarget.SETTINGS,
            "scan_photos" to OpenUiNavigateTarget.SCAN_PHOTOS,
        ).forEach { (wire, expected) ->
            assertEquals(expected, OpenUiNavigateTarget.ofWireName(wire))
        }

        listOf("camera", "explode", "", "Gallery").forEach { unknown ->
            assertNull("wire=$unknown", OpenUiNavigateTarget.ofWireName(unknown))
        }

        val paramTaking = setOf(
            OpenUiNavigateTarget.GALLERY_SEARCH,
            OpenUiNavigateTarget.ORGANIZE,
            OpenUiNavigateTarget.SCAN_PHOTOS,
        )
        OpenUiNavigateTarget.entries.forEach { target ->
            assertEquals("${target.wireName} takesParam", target in paramTaking, target.takesParam)
        }

        assertEquals(
            OpenUiNavigateTarget.GALLERY_SEARCH to "7月的照片",
            resolveOpenUiNavigate(listOf(OpenUiValue.Str("gallery_search"), OpenUiValue.Str("7月的照片"))),
        )
        assertEquals(
            OpenUiNavigateTarget.TASK_CENTER to null,
            resolveOpenUiNavigate(listOf(OpenUiValue.Str("task_center"))),
        )
        assertEquals(
            OpenUiNavigateTarget.SCAN_PHOTOS to "f9d33db29ed6",
            resolveOpenUiNavigate(listOf(OpenUiValue.Str("scan_photos"), OpenUiValue.Str("f9d33db29ed6"))),
        )
        assertNull(resolveOpenUiNavigate(listOf(OpenUiValue.Str("explode"))))
        assertNull(resolveOpenUiNavigate(emptyList()))
        assertNull(resolveOpenUiNavigate(listOf(OpenUiValue.Num(1.0))))
    }

    @Test
    fun `write tool whitelist holds low-risk media writes only`() {
        assertEquals(
            setOf(OpenUiWriteTools.FAVORITE_MEDIA, OpenUiWriteTools.UNFAVORITE_MEDIA),
            OpenUiWriteTools.ALL,
        )
        assertTrue(!OpenUiWriteTools.ALL.contains("delete_media"))
    }
}
