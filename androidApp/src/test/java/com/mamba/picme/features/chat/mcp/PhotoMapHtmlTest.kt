package com.mamba.picme.features.chat.mcp

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PhotoMapHtmlTest {
    @Test
    fun htmlEnablesRetinaTilesOnHighDensityScreens() {
        val html = PhotoMapHtml(leafletJs = "", leafletCss = "").render()

        assertTrue(html.contains("detectRetina: true"))
    }

    @Test
    fun htmlBundlesMapLibraryAndOnlyAllowsOsmTiles() {
        val html = PhotoMapHtml(leafletJs = "/* bundled leaflet */", leafletCss = "/* bundled css */").render()

        assertTrue(html.contains("/* bundled leaflet */"))
        assertTrue(html.contains("/* bundled css */"))
        assertTrue(html.contains("https://tile.openstreetmap.de"))
        assertFalse(html.contains("https://tile.openstreetmap.org"))
        assertTrue(html.contains("OpenStreetMap contributors"))
        assertTrue(html.contains("ui/open-link"))
        assertTrue(html.contains("id=\"reload\""))
        assertTrue(html.contains("on('tileerror'"))
        assertTrue(html.contains("tileLayer.redraw()"))
        assertTrue(html.contains("event.origin !== 'https://mcp-app-host.invalid'"))
        assertFalse(html.contains("event.origin !== 'null'"))
        assertFalse(html.contains("encodeURIComponent(region.id)"))
        assertFalse(html.contains("<script src="))
        assertFalse(html.contains("<img"))
        assertFalse(html.contains("media://"))
        assertFalse(html.contains("LocalMediaWebViewAssets"))
    }
}
