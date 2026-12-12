package com.mamba.picme.data.indexing.geo

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ResolvedLocationTest {

    @Test
    fun `toDisplayString dedupes municipality, joins distinct parts, and returns null when empty`() {
        assertEquals(
            "北京市 海淀区 中关村",
            ResolvedLocation(province = "北京市", city = "北京市", district = "海淀区", poi = "中关村").toDisplayString()
        )
        assertEquals(
            "广东省 深圳市 南山区",
            ResolvedLocation(province = "广东省", city = "深圳市", district = "南山区").toDisplayString()
        )
        assertNull(ResolvedLocation().toDisplayString())
    }
}
