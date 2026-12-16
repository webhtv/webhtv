package com.fongmi.android.tv.player.exo;

import static org.junit.Assert.*;
import androidx.media3.common.PlaybackParameters;
import org.junit.Test;

public class ExoAudioSpeedTransitionTest {
    @Test public void rapidRelease_rejectsOldReadyEvenWhenActualRateIsStillOneX() {
        ExoAudioSpeedTransition state = new ExoAudioSpeedTransition();
        ExoAudioSpeedTransition.Request three = state.request(new PlaybackParameters(3f));
        state.begin(three);
        ExoAudioSpeedTransition.Request one = state.request(PlaybackParameters.DEFAULT);
        assertTrue(state.pending());
        assertFalse(state.complete(three));
        assertTrue(state.complete(one));
        assertFalse(state.pending());
    }

    @Test public void replacingPlayer_invalidatesQueuedAcknowledgement() {
        ExoAudioSpeedTransition state = new ExoAudioSpeedTransition();
        ExoAudioSpeedTransition.Request old = state.request(new PlaybackParameters(3f));
        state.invalidate();
        assertFalse(old.isCurrent());
        assertFalse(state.complete(old));
    }

    @Test public void equalGenerationFromDifferentPlayerOwner_isRejected() {
        ExoAudioSpeedTransition first = new ExoAudioSpeedTransition();
        ExoAudioSpeedTransition second = new ExoAudioSpeedTransition();
        ExoAudioSpeedTransition.Request foreign = first.request(new PlaybackParameters(3f));
        second.request(new PlaybackParameters(3f));
        assertFalse(second.complete(foreign));
    }

    @Test public void repeatedEqualTarget_stillRejectsOlderGeneration() {
        ExoAudioSpeedTransition state = new ExoAudioSpeedTransition();
        ExoAudioSpeedTransition.Request old = state.request(new PlaybackParameters(3f));
        ExoAudioSpeedTransition.Request latest = state.request(new PlaybackParameters(3f));
        assertFalse(state.complete(old));
        assertTrue(state.complete(latest));
    }
}
