package com.mamba.picme.agent.core.inference.remote.koog

import ai.koog.agents.core.dsl.extension.ToolCalls

internal object ParallelToolCallPolicy {
    val CHAT_READ_ONLY_TOOLS = setOf(
        "get_gallery_summary",
        "recall_memory",
        "recall_chat_history",
        "list_person_relations",
        "query_tag_scan_status",
        "get_storage_story",
        "web_search",
    )

    fun canParallelize(calls: ToolCalls, allowedTools: Set<String>): Boolean =
        allowedTools.isNotEmpty() && calls.toolCalls.size >= 2 &&
            calls.toolCalls.all { call -> call.tool in allowedTools }
}
