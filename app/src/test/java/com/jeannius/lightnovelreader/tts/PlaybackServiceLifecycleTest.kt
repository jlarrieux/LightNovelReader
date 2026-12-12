package com.jeannius.lightnovelreader.tts

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PlaybackServiceLifecycleTest {
    @Test
    fun startsPreparationForInAppProviderAndIgnoresExternalSelection() {
        assertEquals(
            PlaybackServiceLifecycle.ProviderDecision.START_PREPARATION,
            PlaybackServiceLifecycle.onProviderSelected(true, false)
        )
        assertEquals(
            PlaybackServiceLifecycle.ProviderDecision.IGNORE_EXTERNAL_PROVIDER,
            PlaybackServiceLifecycle.onProviderSelected(false, false)
        )
        assertTrue(
            PlaybackServiceLifecycle.shouldShowPreparationNotification(
                PlaybackServiceLifecycle.State()
            )
        )
    }

    @Test
    fun reusesActiveForegroundSessionWithoutChangingItsState() {
        val active = PlaybackServiceLifecycle.State(
            playbackActive = true,
            started = true
        )

        assertEquals(
            PlaybackServiceLifecycle.ProviderDecision.REUSE_ACTIVE_SESSION,
            PlaybackServiceLifecycle.onProviderSelected(true, active.playbackActive)
        )
        assertFalse(PlaybackServiceLifecycle.shouldShowPreparationNotification(active))
    }

    @Test
    fun verifiedPlaybackConsumesOnlyItsMatchingPreparation() {
        val prepared = PlaybackServiceLifecycle.beginPreparation(
            PlaybackServiceLifecycle.State(), 10L
        )!!

        val playing = PlaybackServiceLifecycle.consumePreparation(prepared, 10L)!!

        assertNull(playing.preparationId)
        assertTrue(playing.playbackActive)
        assertTrue(playing.started)
        assertNull(PlaybackServiceLifecycle.consumePreparation(prepared, 11L))
    }

    @Test
    fun pendingPlaySurvivesReaderOnStop() {
        val prepared = PlaybackServiceLifecycle.beginPreparation(
            PlaybackServiceLifecycle.State(), 12L
        )!!

        assertTrue(PlaybackServiceLifecycle.pendingPlaySurvivesOnStop(prepared, 12L))
    }

    @Test
    fun destroyViewCancelsOnlyItsMatchingPreparation() {
        val prepared = PlaybackServiceLifecycle.beginPreparation(
            PlaybackServiceLifecycle.State(), 14L
        )!!

        val canceled = PlaybackServiceLifecycle.cancelPreparation(prepared, 14L)!!

        assertNull(canceled.preparationId)
        assertFalse(canceled.started)
        assertNull(PlaybackServiceLifecycle.cancelPreparation(prepared, 13L))

        val canceledBeforeStart = PlaybackServiceLifecycle.cancelPreparation(
            PlaybackServiceLifecycle.State(), 15L
        )!!
        assertEquals(15L, canceledBeforeStart.latestRequestId)
        assertNull(PlaybackServiceLifecycle.beginPreparation(canceledBeforeStart, 15L))
        assertNull(canceledBeforeStart.preparationId)
        assertFalse(canceledBeforeStart.started)
    }

    @Test
    fun staleRequestCannotReplaceOrCancelNewerPreparation() {
        val first = PlaybackServiceLifecycle.beginPreparation(
            PlaybackServiceLifecycle.State(), 20L
        )!!
        val second = PlaybackServiceLifecycle.beginPreparation(first, 21L)!!

        assertNull(PlaybackServiceLifecycle.beginPreparation(second, 20L))
        assertNull(PlaybackServiceLifecycle.consumePreparation(second, 20L))
        assertNull(PlaybackServiceLifecycle.cancelPreparation(second, 20L))
        assertEquals(21L, second.preparationId)

        val canceled = PlaybackServiceLifecycle.cancelPreparation(second, 21L)!!
        assertNull(PlaybackServiceLifecycle.beginPreparation(canceled, 21L))
    }

    @Test
    fun preparationFailureAndDismissalClearOnlyTheirRequest() {
        val prepared = PlaybackServiceLifecycle.beginPreparation(
            PlaybackServiceLifecycle.State(), 30L
        )!!

        val failed = PlaybackServiceLifecycle.cancelPreparation(prepared, 30L)!!

        assertNull(failed.preparationId)
        assertFalse(failed.started)

        val active = PlaybackServiceLifecycle.State(
            preparationId = 31L,
            playbackActive = true,
            started = true
        )
        val dismissed = PlaybackServiceLifecycle.cancelPreparation(active, 31L)!!
        assertNull(dismissed.preparationId)
        assertTrue(dismissed.playbackActive)
        assertTrue(dismissed.started)
    }

    @Test
    fun refusedPreparationDoesNotAuthorizeBoundOnlyPlayback() {
        val empty = PlaybackServiceLifecycle.State()

        assertFalse(PlaybackServiceLifecycle.acceptsPreparation(empty, 40L))
        assertNull(PlaybackServiceLifecycle.consumePreparation(empty, 40L))
    }

    @Test
    fun lastUnbindKeepsPlaybackAndItsAcceptedCachedNextChapter() {
        val playingWithNextChapter = PlaybackServiceLifecycle.State(
            playbackActive = true,
            started = true,
            cachedNextChapter = true
        )

        assertEquals(
            PlaybackServiceLifecycle.LastUnbindDecision.KEEP_STARTED_SERVICE,
            PlaybackServiceLifecycle.afterLastUnbind(playingWithNextChapter)
        )
    }

    @Test
    fun terminalPlaybackStopsAndUnstartedUnboundServiceMayBeDestroyed() {
        val playing = PlaybackServiceLifecycle.State(
            preparationId = 50L,
            playbackActive = true,
            started = true,
            cachedNextChapter = true
        )
        val stopped = PlaybackServiceLifecycle.afterTerminalPlayback(playing)

        assertNull(stopped.preparationId)
        assertFalse(stopped.playbackActive)
        assertFalse(stopped.started)
        assertFalse(stopped.cachedNextChapter)
        assertEquals(
            PlaybackServiceLifecycle.LastUnbindDecision.ALLOW_FRAMEWORK_DESTROY,
            PlaybackServiceLifecycle.afterLastUnbind(PlaybackServiceLifecycle.State())
        )
        assertEquals(
            PlaybackServiceLifecycle.LastUnbindDecision.STOP_STARTED_SERVICE,
            PlaybackServiceLifecycle.afterLastUnbind(
                PlaybackServiceLifecycle.State(started = true)
            )
        )
    }
}
