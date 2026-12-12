package com.mamba.picme.core.common

import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Test
import java.util.Locale

class FormatBytesTest {

    private lateinit var defaultLocale: Locale

    @Before
    fun setUp() {
        defaultLocale = Locale.getDefault()
        Locale.setDefault(Locale.US)
    }

    @After
    fun tearDown() {
        Locale.setDefault(defaultLocale)
    }

    @Test
    fun `format renders B, KB, MB, and GB boundaries with expected precision`() {
        val cases = listOf(
            0L to "0 B",
            1023L to "1023 B",
            1024L to "1.0 KB",
            1572864L to "1.5 MB",
            2469606195L to "2.3 GB",
        )
        for ((bytes, expected) in cases) {
            assertEquals("bytes=$bytes", expected, FormatBytes.format(bytes))
        }
    }
}
