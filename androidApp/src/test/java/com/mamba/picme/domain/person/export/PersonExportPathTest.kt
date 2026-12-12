package com.mamba.picme.domain.person.export

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PersonExportPathTest {

    @Test
    fun `folder and file names sanitize unsafe chars, disambiguate collisions, and cap code points`() {
        assertEquals("张三-12", personExportFolderName(12, "张三", hasNameCollision = true))
        assertEquals("a_b_c_d_e_f_g_h_i_j", personExportFolderName(7, "  a/b\\c:d*e?f\"g<h>i|j  "))
        assertEquals("Person-7", personExportFolderName(7, ".."))

        val capped = personExportFolderName(9, "😀".repeat(60), hasNameCollision = true)
        assertEquals(48, capped.codePointCount(0, capped.length))
        assertTrue(capped.endsWith("-9"))

        assertEquals("PoLang_-1201.JPG", personExportFileName(-1201, "旅行.JPG"))
        assertEquals("PoLang_42.jpg", personExportFileName(42, "没有扩展名"))
    }

    @Test
    fun `isPersonExportPath matches only paths strictly under export root`() {
        assertTrue(isPersonExportPath("Pictures/PoLang/Exports/张三"))
        assertTrue(isPersonExportPath("/storage/emulated/0/Pictures/PoLang/Exports/张三/"))
        assertFalse(isPersonExportPath("Pictures/PoLang/ExportsBackup/张三"))
        assertFalse(isPersonExportPath("Pictures/PoLang/Edited/张三"))
    }
}
