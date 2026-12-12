package com.mamba.picme.domain.chat.mcp

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class PhotoMapLinksTest {
    @Test
    fun acceptsOnlyExactLocalRegionLink() {
        assertEquals("cell:100:200", PhotoMapLinks.regionId("https://gallery.polang.invalid/regions/cell:100:200"))
    }

    @Test
    fun rejectsForgedOrAmbiguousLinks() {
        assertNull(PhotoMapLinks.regionId("http://gallery.polang.invalid/regions/cell:100:200"))
        assertNull(PhotoMapLinks.regionId("https://evil.test/regions/cell:100:200"))
        assertNull(PhotoMapLinks.regionId("https://gallery.polang.invalid/regions/cell:100:200/extra"))
        assertNull(PhotoMapLinks.regionId("https://gallery.polang.invalid/regions/cell:100:200?x=1"))
        assertNull(PhotoMapLinks.regionId("https://gallery.polang.invalid/regions/cell:100:200#x"))
        assertNull(PhotoMapLinks.regionId("https://gallery.polang.invalid/regions/"))
        assertNull(PhotoMapLinks.regionId("https://gallery.polang.invalid/other/cell:100:200"))
    }
}
