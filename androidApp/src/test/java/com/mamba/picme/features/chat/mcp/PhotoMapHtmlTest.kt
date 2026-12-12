package com.mamba.picme.features.chat.mcp

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PhotoMapHtmlTest {
    @Test
    fun htmlBundlesMapLibraryAndOnlyAllowsOsmTiles() {
        val html = PhotoMapHtml(leafletJs = "/* bundled leaflet */", leafletCss = "/* bundled css */").render()

        assertTrue(html.contains("/* bundled leaflet */"))
        assertTrue(html.contains("/* bundled css */"))
        assertTrue(html.contains("https://tile.openstreetmap.org"))
        assertTrue(html.contains("OpenStreetMap contributors"))
        assertTrue(html.contains("ui/open-link"))
        assertFalse(html.contains("<script src="))
        assertFalse(html.contains("<img"))
        assertFalse(html.contains("media://"))
        assertFalse(html.contains("LocalMediaWebViewAssets"))
    }
}
