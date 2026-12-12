package com.mamba.picme.features.chat.openui

import com.mamba.picme.domain.chat.openui.OpenUiValue
import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Test

class OpenUiStateSyncTest {

    @Test
    fun `syncWith updates incrementally preserves unchanged instances and clears on empty`() {
        val shared = OpenUiValue.Str("keep")
        val target = mutableMapOf<String, OpenUiValue>(
            "a" to OpenUiValue.Num(1.0),
            "b" to shared,
            "gone" to OpenUiValue.Bool(true),
        )
        target.syncWith(
            mapOf(
                "a" to OpenUiValue.Num(2.0),
                "b" to shared,
                "c" to OpenUiValue.Str("new"),
            )
        )
        assertEquals(
            mapOf("a" to OpenUiValue.Num(2.0), "b" to shared, "c" to OpenUiValue.Str("new")),
            target,
        )
        assertSame("未变键不得重写", shared, target["b"])

        target.syncWith(emptyMap())
        assertEquals(emptyMap<String, OpenUiValue>(), target)
    }
}
