package com.mamba.picme.domain.person.export

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PersonExportPathTest {
    @Test
    fun `duplicate cluster names receive stable person suffix`() {
        assertEquals("张三-12", personExportFolderName(12, "张三", hasNameCollision = true))
    }

    @Test
    fun `unsafe path characters are replaced and names are trimmed`() {
        assertEquals("a_b_c_d_e_f_g_h_i_j", personExportFolderName(7, "  a/b\\c:d*e?f\"g<h>i|j  "))
        assertEquals("Person-7", personExportFolderName(7, ".."))
    }

    @Test
    fun `folder name is limited to 48 code points including suffix`() {
        val name = "😀".repeat(60)
        val result = personExportFolderName(9, name, hasNameCollision = true)
        assertEquals(48, result.codePointCount(0, result.length))
        assertTrue(result.endsWith("-9"))
    }

    @Test
    fun `output name is stable and keeps safe extension`() {
        assertEquals("PoLang_-1201.JPG", personExportFileName(-1201, "旅行.JPG"))
        assertEquals("PoLang_42.jpg", personExportFileName(42, "没有扩展名"))
    }

    @Test
    fun `export path detection accepts relative and absolute paths only below export root`() {
        assertTrue(isPersonExportPath("Pictures/PoLang/Exports/张三"))
        assertTrue(isPersonExportPath("/storage/emulated/0/Pictures/PoLang/Exports/张三/"))
        assertFalse(isPersonExportPath("Pictures/PoLang/ExportsBackup/张三"))
        assertFalse(isPersonExportPath("Pictures/PoLang/Edited/张三"))
    }
}
