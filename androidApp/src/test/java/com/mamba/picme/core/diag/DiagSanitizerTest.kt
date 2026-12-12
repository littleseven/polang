package com.mamba.picme.core.diag

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class DiagSanitizerTest {

    @Test
    fun `sanitize redacts emails, tokens, filesystem paths, content uris, and gps coordinates while preserving clean logs`() {
        val exactCases = listOf(
            "user a@b.com logged in" to "user <email> logged in",
            "auth=pl-0123456789abcdef0123456789abcdef" to "auth=<token>",
            "loaded content://media/external/images/media/42" to "loaded <path>",
            "loc=31.23040,121.47370" to "loc=<coord>",
            "PoLang:Camera Preview started at 30fps" to "PoLang:Camera Preview started at 30fps",
        )
        for ((input, expected) in exactCases) {
            assertEquals("input=$input", expected, DiagSanitizer.sanitize(input))
        }

        val pathsOut = DiagSanitizer.sanitize("saved /storage/emulated/0/DCIM/IMG.jpg and /data/data/com.mamba.picme/x")
        assertTrue("path redacted: $pathsOut", !pathsOut.contains("/storage/") && !pathsOut.contains("/data/data/"))
    }
}
