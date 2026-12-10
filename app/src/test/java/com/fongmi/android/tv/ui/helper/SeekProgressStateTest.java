package com.fongmi.android.tv.ui.helper;

import org.junit.Test;
import static org.junit.Assert.*;

public class SeekProgressStateTest {
    @Test public void oldReadyBeforeBufferingDoesNotCompleteSeek() {
        SeekProgressState s = new SeekProgressState();
        long id = s.begin(100, false);
        assertFalse(s.update(id, false, true, false));
        assertTrue(s.isPending());
        assertFalse(s.shouldShow(id, 299));
        assertTrue(s.shouldShow(id, 300));
    }
    @Test public void fastRecoveryCancelsDelayedShow() {
        SeekProgressState s = new SeekProgressState();
        long id = s.begin(0, false);
        assertFalse(s.update(id, true, false, false));
        assertTrue(s.update(id, false, true, false));
        assertFalse(s.shouldShow(id, 200));
        assertFalse(s.isPending());
    }
    @Test public void visibleSeekHasNoMinimumDuration() {
        SeekProgressState s = new SeekProgressState();
        long id = s.begin(0, true);
        assertTrue(s.shouldShow(id, 200));
        assertTrue(s.update(id, false, true, false));
        assertFalse(s.shouldShow(id, 201));
    }
    @Test public void replacedRequestRejectsOldTimersAndUpdates() {
        SeekProgressState s = new SeekProgressState();
        long a = s.begin(0, true);
        long b = s.begin(100, true);
        assertFalse(s.update(a, false, true, false));
        assertFalse(s.shouldShow(a, 500));
        assertTrue(s.isPending());
        assertTrue(s.shouldShow(b, 300));
        assertTrue(s.update(b, false, true, false));
    }
    @Test public void newRequestDoesNotInheritCompletedBufferingEvidence() {
        SeekProgressState s = new SeekProgressState();
        long a = s.begin(0, true);
        assertTrue(s.update(a, false, true, false));
        long b = s.begin(50, false);
        assertFalse(s.update(b, false, true, false));
        assertTrue(s.isPending());
    }
    @Test public void cancelInvalidatesAllScheduledWork() {
        SeekProgressState s = new SeekProgressState();
        long id = s.begin(0, true);
        s.cancel();
        assertFalse(s.shouldShow(id, 1000));
        assertFalse(s.update(id, false, true, false));
        assertFalse(s.isPending());
    }
    @Test public void terminalStateCancelsRatherThanLeavingSpinner() {
        SeekProgressState s = new SeekProgressState();
        long id = s.begin(0, false);
        assertTrue(s.update(id, false, false, true));
        assertFalse(s.isPending());
    }
    @Test public void readyDoesNotRequirePlayingOrNoBackgroundLoading() {
        SeekProgressState s = new SeekProgressState();
        long id = s.begin(0, true);
        assertTrue(s.update(id, false, true, false));
    }
}
