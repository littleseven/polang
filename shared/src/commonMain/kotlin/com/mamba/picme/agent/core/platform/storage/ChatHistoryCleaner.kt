package com.mamba.picme.agent.core.platform.storage

/**
 * 旧 langchain4j 键空间（`memory_$sessionId`）会话历史清理抽象。
 *
 * 会话读/写由 [ChatMemoryStore]（`koog_memory_` 键前缀）承担，本接口仅承担重置会话时的
 * 旧键空间清理。Android actual = `MemoryManager`（DataStore，shared androidMain）；
 * iOS 无 `memory_` 键空间，组合根注入 no-op。
 */
fun interface ChatHistoryCleaner {
    /** 清空指定 session 的旧键空间对话历史。 */
    suspend fun clearHistory(sessionId: String)
}
