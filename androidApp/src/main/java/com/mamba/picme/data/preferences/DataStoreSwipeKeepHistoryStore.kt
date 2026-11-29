package com.mamba.picme.data.preferences

import android.content.Context
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringSetPreferencesKey
import com.mamba.picme.domain.swipe.SwipeKeepHistoryStore
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map

/**
 * [SwipeKeepHistoryStore] 的 DataStore 生产实现：复用 user_preferences 存储，
 * key = `swipe_keep_history` stringSet（条目 `"uri|epochMs"`，30 天 TTL 裁剪由
 * 领域层 [com.mamba.picme.domain.swipe.SwipeKeepHistory] 纯函数负责）。
 */
class DataStoreSwipeKeepHistoryStore(private val context: Context) : SwipeKeepHistoryStore {

    private val key = stringSetPreferencesKey("swipe_keep_history")

    override suspend fun load(): Set<String> =
        context.dataStore.data.first()[key] ?: emptySet()

    override suspend fun save(entries: Set<String>) {
        context.dataStore.edit { prefs -> prefs[key] = entries }
    }

    /**
     * 条目变化的响应式流。读失败不降级为空集而是让异常上抛（与 [load] 同口径，fail closed）：
     * KEEP 抑制集一旦被静默清空，首页清理建议会把用户保留过的照片重新默认勾选；
     * 上抛后由首页 hub 管线既有的 `.catch` 整体降级为 EMPTY（隐藏 Hero / 建议），方案生成则直接失败。
     */
    override fun observe(): Flow<Set<String>> =
        context.dataStore.data
            .map { preferences -> preferences[key] ?: emptySet() }
            .distinctUntilChanged()
}
