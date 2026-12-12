package com.mamba.picme.features.tagviewer

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class TagJsonParserTest {

    @Test
    fun `invalid blank or empty inputs return null`() {
        listOf(null, "", "   ", "not a json", "{broken", "[]").forEach { input ->
            assertNull("input=$input", TagJsonParser.parse(input))
        }
    }

    @Test
    fun `valid full partial pass1 blank-value and legacy array json parse as expected`() {
        val full = TagJsonParser.parse(
            """
            {"face":{"count":2,"selfie":false,"groupPhoto":true,"personIds":[10,20]},
             "scene":"海滩","activity":"游泳",
             "objects":["人","伞"],"tags":["夏天","度假"],
             "summary":"海边游泳的人"}
            """.trimIndent()
        )!!
        assertEquals("海滩", full.scene)
        assertEquals("游泳", full.activity)
        assertEquals(listOf("人", "伞"), full.objects)
        assertEquals(listOf("夏天", "度假"), full.tags)
        assertEquals("海边游泳的人", full.summary)
        assertEquals(2, full.face?.count)
        assertEquals(false, full.face?.selfie)
        assertEquals(true, full.face?.groupPhoto)
        assertEquals(listOf(10L, 20L), full.face?.personIds)

        val partial = TagJsonParser.parse("""{"scene":"餐厅"}""")!!
        assertEquals("餐厅", partial.scene)
        assertEquals("", partial.activity)
        assertTrue(partial.objects.isEmpty())
        assertTrue(partial.tags.isEmpty())
        assertEquals("", partial.summary)
        assertNull(partial.face)

        val pass1 = TagJsonParser.parse("""{"face":{"count":0}}""")!!
        assertEquals("", pass1.scene)
        assertEquals(0, pass1.face?.count)

        val blanks = TagJsonParser.parse("""{"scene":"  ","activity":""}""")!!
        assertEquals("", blanks.scene)
        assertEquals("", blanks.activity)

        val legacy = TagJsonParser.parse("""["猫","户外","食物"]""")
        assertNotNull(legacy)
        assertEquals("", legacy!!.scene)
        assertEquals(emptyList<String>(), legacy.objects)
        assertEquals(listOf("猫", "户外", "食物"), legacy.tags)
    }
}
