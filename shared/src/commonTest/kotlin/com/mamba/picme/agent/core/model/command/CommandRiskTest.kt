package com.mamba.picme.agent.core.model.command

import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * [CommandRisk.ofMethod] 映射单测（纯数据表，全分支覆盖）。
 */
class CommandRiskTest {

    @Test
    fun `ofMethod classifies destructive reversible write and read-only commands`() {
        mapOf(
            "delete_media" to CommandRisk.DESTRUCTIVE,
            "share_media" to CommandRisk.DESTRUCTIVE,
            "execute_cleanup_plan" to CommandRisk.DESTRUCTIVE,
            "favorite_media" to CommandRisk.REVERSIBLE_WRITE,
            "select_media" to CommandRisk.REVERSIBLE_WRITE,
            "prepare_cleanup_plan" to CommandRisk.READ_ONLY,
            "get_storage_story" to CommandRisk.READ_ONLY,
            "get_gallery_summary" to CommandRisk.READ_ONLY,
            "search_media" to CommandRisk.READ_ONLY,
            "run_gallery_script" to CommandRisk.READ_ONLY,
            "no_such_method" to CommandRisk.READ_ONLY,
            "" to CommandRisk.READ_ONLY,
        ).forEach { (method, expected) ->
            assertEquals(expected, CommandRisk.ofMethod(method), "method=$method")
        }
    }
}
