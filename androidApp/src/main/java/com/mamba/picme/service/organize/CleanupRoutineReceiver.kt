package com.mamba.picme.service.organize

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import com.mamba.picme.PoLangApplication
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

class CleanupRoutineReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val app = context.applicationContext as? PoLangApplication ?: return
        app.applicationScope.launch {
            val schedule = app.container.cleanupRoutineRepository.schedule.first()
            app.container.cleanupRoutineScheduler.reschedule(schedule)
            if (isCleanupRoutineAction(intent.action)) {
                val cycleId = intent.getStringExtra(CLEANUP_ROUTINE_CYCLE_ID_EXTRA) ?: return@launch
                app.container.cleanupRoutineCoordinator.runDue(cycleId)
            }
        }
    }
}
