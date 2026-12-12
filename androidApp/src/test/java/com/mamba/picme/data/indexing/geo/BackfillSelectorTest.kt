package com.mamba.picme.data.indexing.geo

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class BackfillSelectorTest {

    @Test
    fun `resolve returns city and display name on hit and null on missing coords or empty index`() {
        val offline = OfflineGeocoder(AdminCentroidIndex(listOf(Centroid("广东省", "深圳市", "福田区", 22.54, 114.06))))
        val (city, name) = BackfillResolver.resolve(22.53, 113.97, offline)!!
        assertEquals("深圳市", city)
        assertEquals("广东省 深圳市 福田区", name)

        val empty = OfflineGeocoder(AdminCentroidIndex(emptyList()))
        assertNull(BackfillResolver.resolve(null, null, empty))
        assertNull(BackfillResolver.resolve(22.53, 113.97, empty))
    }
}
