package com.mamba.picme.domain.tag

import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * 校验 [TaggerModelSelector]：Florence-2 为默认首选，未下载回退 Qwen3-VL-2B；手动指定可覆盖。
 */
class TaggerModelSelectionTest {

    @Test
    fun `resolve selects preferred, fallback, manual override, and removed-model auto routing`() {
        assertEquals("florence2_base", TaggerModelSelector.defaultKey)

        val allAvailable: (String) -> Boolean = { true }
        val onlyQwen: (String) -> Boolean = { it == "qwen3_vl_2b" }
        val noneAvailable: (String) -> Boolean = { false }

        val cases = listOf(
            Triple(null, allAvailable, "florence2_base"),
            Triple("", allAvailable, "florence2_base"),
            Triple(TaggerModelSelector.AUTO, allAvailable, "florence2_base"),
            Triple("nonsense", allAvailable, "florence2_base"),
            Triple("smolvlm_500m", allAvailable, "florence2_base"),
            Triple("smolvlm_256m", allAvailable, "florence2_base"),
            Triple("lfm2_vl_450m", allAvailable, "florence2_base"),
            Triple("florence2_base", allAvailable, "florence2_base"),
            Triple("qwen3_vl_2b", allAvailable, "qwen3_vl_2b"),
            Triple(TaggerModelSelector.AUTO, onlyQwen, "qwen3_vl_2b"),
            Triple("florence2_base", onlyQwen, "qwen3_vl_2b"),
            Triple(TaggerModelSelector.AUTO, noneAvailable, TaggerModelSelector.defaultKey),
        )
        for ((pref, avail, expected) in cases) {
            assertEquals("pref=$pref", expected, TaggerModelSelector.resolve(pref, avail))
        }
    }
}
