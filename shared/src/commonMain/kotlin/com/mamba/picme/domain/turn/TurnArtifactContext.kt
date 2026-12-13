package com.mamba.picme.domain.turn

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

class TurnArtifactContext {
    private val mutableCurrent = MutableStateFlow<TurnContext?>(null)
    val current: StateFlow<TurnContext?> = mutableCurrent.asStateFlow()

    fun set(context: TurnContext) {
        mutableCurrent.value = context
    }

    fun clear(context: TurnContext) {
        if (mutableCurrent.value?.turnId == context.turnId) mutableCurrent.value = null
    }
}
