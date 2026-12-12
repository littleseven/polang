package com.mamba.picme.data.indexing.geo

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class OfflineGeocoderTest {

    @Test
    fun `parseCentroids and lookup resolve nearest location and return null on empty index`() {
        val json = """[{"province":"北京市","city":"北京市","district":"海淀区","lat":39.96,"lon":116.30}]"""
        val list = OfflineGeocoder.parseCentroids(json)
        assertEquals(1, list.size)
        assertEquals("海淀区", list[0].district)
        assertEquals(39.96, list[0].lat, 0.0)

        val geo = OfflineGeocoder(AdminCentroidIndex(list))
        val r = geo.lookup(39.95, 116.29)!!
        assertEquals("北京市", r.city)
        assertEquals(39.95, r.latitude!!, 0.0)

        assertNull(OfflineGeocoder(AdminCentroidIndex(emptyList())).lookup(30.0, 120.0))
    }
}
