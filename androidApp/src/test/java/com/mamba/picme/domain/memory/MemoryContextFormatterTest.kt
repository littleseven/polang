package com.mamba.picme.domain.memory

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class MemoryContextFormatterTest {

    @Test
    fun `formatMemoryContext handles empty, selfName, relations, and facts sections`() {
        assertEquals("", formatMemoryContext(emptyList(), emptyList()))
        assertEquals("", formatMemoryContext(emptyList(), emptyList(), selfName = "  "))

        val selfOnly = formatMemoryContext(emptyList(), emptyList(), selfName = "测试用户")
        assertTrue(selfOnly.contains("本人姓名：测试用户"))
        assertFalse(selfOnly.contains("关系："))
        assertFalse(selfOnly.contains("事实："))

        val relOnly = formatMemoryContext(listOf(RelationLine("小宝", "女儿")), emptyList())
        assertTrue(relOnly.contains("关系：小宝=女儿"))
        assertFalse(relOnly.contains("事实："))

        val factWithCat = formatMemoryContext(emptyList(), listOf(FactLine("小宝对花粉过敏", "健康", createdAt = 100L)))
        assertTrue(factWithCat.contains("事实："))
        assertTrue(factWithCat.contains("- 小宝对花粉过敏（健康）"))
        assertFalse(factWithCat.contains("关系："))

        val factNoCat = formatMemoryContext(emptyList(), listOf(FactLine("喜欢低饱和度滤镜", null, createdAt = 1L)))
        assertTrue(factNoCat.contains("- 喜欢低饱和度滤镜"))
        assertFalse(factNoCat.contains("（）"))

        val both = formatMemoryContext(
            listOf(RelationLine("小宝", "女儿")),
            listOf(FactLine("喜欢猫", null, createdAt = 1L))
        )
        assertTrue(both.contains("关系：小宝=女儿"))
        assertTrue(both.contains("- 喜欢猫"))
    }

    @Test
    fun `facts are sorted by createdAt descending`() {
        val facts = listOf(
            FactLine("旧事实", null, createdAt = 100L),
            FactLine("新事实", null, createdAt = 300L),
            FactLine("中事实", null, createdAt = 200L)
        )
        val out = formatMemoryContext(emptyList(), facts)
        val newIdx = out.indexOf("新事实")
        val midIdx = out.indexOf("中事实")
        val oldIdx = out.indexOf("旧事实")
        assertTrue("newer must come first", newIdx < midIdx && midIdx < oldIdx)
    }

    @Test
    fun `budget truncation keeps newest facts and appends recall hint with shown count`() {
        val longFacts = (1..5).map { FactLine("这是第$it 条比较长的事实内容用于撑爆预算", null, createdAt = it.toLong()) }
        val longOut = formatMemoryContext(emptyList(), longFacts, charBudget = 120)
        assertTrue(longOut.contains("共 5 条"))
        assertTrue(longOut.contains("recall_memory"))
        assertTrue(longOut.contains("第5"))
        assertFalse(longOut.contains("第1"))

        val shortFacts = (1..5).map { FactLine("事实$it", null, createdAt = it.toLong()) }
        val shortOut = formatMemoryContext(emptyList(), shortFacts, charBudget = 45)
        assertTrue(Regex("已显示最近 \\d+ 条").containsMatchIn(shortOut))
    }
}
