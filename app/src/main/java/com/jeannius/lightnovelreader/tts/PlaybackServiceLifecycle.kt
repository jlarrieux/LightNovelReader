package com.jeannius.lightnovelreader.tts

/** App-side decisions for the started and bound playback-service lifecycle. */
object PlaybackServiceLifecycle {
    enum class ProviderDecision {
        START_PREPARATION,
        REUSE_ACTIVE_SESSION,
        IGNORE_EXTERNAL_PROVIDER
    }

    enum class LastUnbindDecision {
        KEEP_STARTED_SERVICE,
        STOP_STARTED_SERVICE,
        ALLOW_FRAMEWORK_DESTROY
    }

    data class State(
        val preparationId: Long? = null,
        val playbackActive: Boolean = false,
        val started: Boolean = false,
        val cachedNextChapter: Boolean = false,
        val latestRequestId: Long = 0L
    )

    @JvmStatic
    fun onProviderSelected(inAppProvider: Boolean, playbackActive: Boolean): ProviderDecision {
        if (!inAppProvider) return ProviderDecision.IGNORE_EXTERNAL_PROVIDER
        return if (playbackActive) {
            ProviderDecision.REUSE_ACTIVE_SESSION
        } else {
            ProviderDecision.START_PREPARATION
        }
    }

    @JvmStatic
    fun shouldShowPreparationNotification(state: State): Boolean = !state.playbackActive

    @JvmStatic
    fun beginPreparation(state: State, requestId: Long): State? {
        if (requestId <= 0L || requestId < state.latestRequestId) return null
        if (requestId == state.latestRequestId) {
            return if (state.preparationId == requestId) state else null
        }
        return state.copy(
            preparationId = requestId,
            started = true,
            latestRequestId = requestId
        )
    }

    @JvmStatic
    fun isCurrentRequest(currentRequestId: Long?, requestId: Long): Boolean =
        requestId > 0L && currentRequestId == requestId

    @JvmStatic
    fun acceptsPreparation(state: State, requestId: Long): Boolean =
        isCurrentRequest(state.preparationId, requestId)

    @JvmStatic
    fun consumePreparation(state: State, requestId: Long): State? {
        if (!acceptsPreparation(state, requestId)) return null
        return state.copy(preparationId = null, playbackActive = true, started = true)
    }

    @JvmStatic
    fun cancelPreparation(state: State, requestId: Long): State? {
        if (requestId <= 0L || requestId < state.latestRequestId) return null
        if (acceptsPreparation(state, requestId)) {
            return state.copy(preparationId = null, started = state.playbackActive)
        }
        if (requestId == state.latestRequestId) return null

        // A cancellation can reach the service before its start command. Keep a
        // tombstone so the late preparation cannot revive this request.
        return state.copy(
            preparationId = null,
            started = state.playbackActive,
            latestRequestId = requestId
        )
    }

    @JvmStatic
    fun pendingPlaySurvivesOnStop(state: State, requestId: Long): Boolean =
        acceptsPreparation(state, requestId)

    @JvmStatic
    fun afterLastUnbind(state: State): LastUnbindDecision {
        if (!state.started) return LastUnbindDecision.ALLOW_FRAMEWORK_DESTROY
        if (state.playbackActive || state.preparationId != null || state.cachedNextChapter) {
            return LastUnbindDecision.KEEP_STARTED_SERVICE
        }
        return LastUnbindDecision.STOP_STARTED_SERVICE
    }

    @JvmStatic
    fun afterTerminalPlayback(state: State): State = state.copy(
        preparationId = null,
        playbackActive = false,
        started = false,
        cachedNextChapter = false
    )
}
