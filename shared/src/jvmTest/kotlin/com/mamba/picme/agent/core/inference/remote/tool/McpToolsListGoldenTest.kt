package com.mamba.picme.agent.core.inference.remote.tool

import org.junit.Assert.assertEquals
import org.junit.Test
import java.io.File

/**
 * MCP tools/list 投影的 golden 护栏：目录声明（名称/描述/参数）的任何漂移都会被
 * 逐字节比对拦下——MCP 形状是对外门面接缝，漂移须显式 review。
 *
 * deliberate 变更后重生 golden：
 * `POLANG_WRITE_GOLDEN=1 ./gradlew :shared:jvmTest --tests "*McpToolsListGoldenTest*"`
 * （生成结果必须人工 review 再提交，与 ToolPromptDeterminismTest 同一约定）。
 */
class McpToolsListGoldenTest {

    @Test
    fun `mcp tools list matches golden byte for byte`() {
        val actual = McpToolShape.toolsListPretty()
        writeGoldenIfRequested(GOLDEN, actual)
        assertEquals(golden(GOLDEN), actual)
    }

    private fun writeGoldenIfRequested(name: String, actual: String) {
        if (System.getProperty("polang.writeGolden") == "true" || System.getenv("POLANG_WRITE_GOLDEN") == "1") {
            File("src/jvmTest/resources/golden/$name").apply { parentFile.mkdirs() }
                .writeText(actual, Charsets.UTF_8)
        }
    }

    private fun golden(name: String): String =
        requireNotNull(javaClass.getResource("/golden/$name")) { "golden 资源缺失：$name" }
            .readText(Charsets.UTF_8)

    private companion object {
        const val GOLDEN = "mcp_tools_list_golden.json"
    }
}
