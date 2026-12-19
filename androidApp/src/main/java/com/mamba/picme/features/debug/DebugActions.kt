package com.mamba.picme.features.debug

data class DebugActions(
    val onPauseResume: () -> Unit,
    val onStop: () -> Unit,
    val onPopulatePerson: () -> Unit,
    val onPopulateLandscape: () -> Unit,
    val onPopulateSwimwear: () -> Unit,
    val onPopulateSexy: () -> Unit,
    val onClearData: () -> Unit,
    val onRunCleanupRoutine: () -> Unit,
    val onScreenshot: () -> Unit,
)
