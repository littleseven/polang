package com.mamba.picme.data.local.dao

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.Query
import com.mamba.picme.data.local.entity.OptimizeFeedbackEntity

@Dao
interface OptimizeFeedbackDao {

    @Insert
    suspend fun insert(feedback: OptimizeFeedbackEntity)

    @Query("SELECT * FROM optimize_feedback ORDER BY created_at DESC")
    suspend fun getAll(): List<OptimizeFeedbackEntity>

    /** 个性化用：取某场景的用户手选记录（'user' 必须与 OptimizeFeedbackLogger.SOURCE_USER 一致） */
    @Query("SELECT * FROM optimize_feedback WHERE scene = :scene AND selection_source = 'user'")
    suspend fun getUserPicksForScene(scene: String): List<OptimizeFeedbackEntity>
}
