package com.mamba.picme.features.debug.openui

import org.junit.Assert.assertEquals
import org.junit.Test

class ParsePreviewSessionIdTest {

    @Test
    fun `parsePreviewSessionId handles deep links bare uuids and invalid inputs`() {
        val cases = listOf(
            "polang://openui-preview?session=6d38f3dd-7332-4f80-9fad-d5286fcbb71a" to "6d38f3dd-7332-4f80-9fad-d5286fcbb71a",
            "  6d38f3dd-7332-4f80-9fad-d5286fcbb71a  " to "6d38f3dd-7332-4f80-9fad-d5286fcbb71a",
            "polang://openui-preview?from=qr&session=abcd1234-ef56&x=1" to "abcd1234-ef56",
            "" to null,
            "   " to null,
            "hello world" to null,
            "polang://openui-preview" to null,
        )
        cases.forEach { (input, expected) ->
            assertEquals("input=$input", expected, parsePreviewSessionId(input))
        }
    }
}
