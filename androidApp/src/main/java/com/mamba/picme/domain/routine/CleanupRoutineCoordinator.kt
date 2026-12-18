package com.mamba.picme.domain.routine

import com.mamba.picme.core.common.Logger
import com.mamba.picme.domain.cleanup.CleanupRoutinePlanStateSource
import com.mamba.picme.domain.cleanup.CleanupProtectionSource
import com.mamba.picme.domain.organize.AppSource
import com.mamba.picme.domain.organize.CleanupCandidateGroup
import com.mamba.picme.domain.organize.CleanupCandidateGrouper
import com.mamba.picme.domain.organize.CleanupSuggestionKind
import com.mamba.picme.domain.repository.OrganizeRepository
import kotlinx.coroutines.CancellationException

fun interface CleanupRoutineAnalysis {
    suspend fun run()
}

class CleanupRoutineCoordinator(
    private val routineRepository: CleanupRoutineRepository,
    private val organizeRepository: OrganizeRepository,
    private val protectionSource: CleanupProtectionSource,
    private val planState: CleanupRoutinePlanStateSource,
    private val analysis: CleanupRoutineAnalysis,
    private val now: () -> Long = { System.currentTimeMillis() },
    private val reschedule: suspend (CleanupSchedule) -> Unit = {},
) {

    @Suppress("TooGenericExceptionCaught")
    suspend fun runDue(cycleId: String): CleanupRoutineSummary? {
        var schedule: CleanupSchedule? = null
        return try {
            val snapshot = routineRepository.snapshot()
            schedule = snapshot.schedule
            analysis.run()
            val analyzedAt = now()
            val items = organizeRepository.loadItems()
            val groups = CleanupCandidateGrouper.group(items, analyzedAt, protectionSource.snapshot())
            val candidateCount = groups.sumOf { group -> group.preselectedUris.size }
            val reclaimBytes = groups.sumOf { group -> group.preselectedBytes }
            val previous = snapshot.lastShownSummary
            val summary = CleanupRoutineSummary(
                cycleId = cycleId,
                candidateCount = candidateCount,
                reclaimBytes = reclaimBytes,
                newCandidateCount = (candidateCount - (previous?.candidateCount ?: 0)).coerceAtLeast(0),
                deltaBytes = (reclaimBytes - (previous?.reclaimBytes ?: 0L)).coerceAtLeast(0L),
                topSources = topSources(groups),
                analyzedAt = analyzedAt,
            )
            val shouldRemind = shouldCreateReminder(
                current = summary,
                previous = previous,
                lastCompletedAt = planState.latestCompletedAt(),
                executing = planState.hasActiveExecution(),
                now = analyzedAt,
            )
            if (shouldRemind && snapshot.pending?.summary?.cycleId != cycleId) {
                routineRepository.savePending(summary)
            }
            summary
        } catch (cancellation: CancellationException) {
            throw cancellation
        } catch (error: Exception) {
            Logger.w(TAG, "cleanup routine failed cycle=$cycleId", error)
            null
        } finally {
            schedule?.let { current ->
                runCatching { reschedule(current) }
                    .onFailure { error -> Logger.w(TAG, "cleanup routine reschedule failed", error) }
            }
        }
    }

    private fun topSources(groups: List<CleanupCandidateGroup>): List<AppSource> = groups
        .asSequence()
        .filter { group -> group.kind == CleanupSuggestionKind.APP_NOISE && group.preselectedBytes > 0L }
        .sortedByDescending { group -> group.preselectedBytes }
        .mapNotNull { group -> group.source }
        .distinct()
        .take(TOP_SOURCE_LIMIT)
        .toList()

    private companion object {
        const val TAG = "PoLang:CleanupRoutine"
        const val TOP_SOURCE_LIMIT = 3
    }
}
