package com.fongmi.android.tv.ui.activity;

import com.fongmi.android.tv.bean.History;
import com.fongmi.android.tv.bean.TmdbItem;
import com.fongmi.android.tv.bean.Vod;
import com.fongmi.android.tv.history.HistorySourceResolver;
import com.fongmi.android.tv.utils.Task;

import org.junit.Test;

import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

public class HistoryResumeCoordinatorTest {

    @Test
    public void resumeVersionChangesWhenSeasonSnapshotAdvances() {
        History requested = history(2, 5, 100, "e5", "line#1");
        History advanced = history(2, 6, 200, "e6", "line#1");

        assertFalse(HistoryResumeCoordinator.isSameResumeVersion(requested, advanced));
    }

    @Test
    public void resumeVersionKeepsAnUnchangedSnapshot() {
        History requested = history(2, 5, 100, "e5", "line#1");
        History restored = history(2, 5, 100, "e5", "line#1");

        assertTrue(HistoryResumeCoordinator.isSameResumeVersion(requested, restored));
    }

    @Test
    public void sameNamedHistoryInAnotherConfigIsNotTheClickedResumeSnapshot() {
        History requested = history(2, 5, 100, "e5", "line#1");
        History other = history(2, 5, 100, "e5", "line#1");
        other.setCid(8);
        assertFalse(HistoryResumeCoordinator.isSameResumeVersion(requested, other));
    }

    @Test
    public void originalProgressOrStableLineChangeInvalidatesALateReply() {
        History requested = history(2, 5, 100, "e5", "line#1");
        History progressed = history(2, 5, 100, "e5", "line#1");
        progressed.setPosition(20);
        assertFalse(HistoryResumeCoordinator.isSameResumeVersion(requested, progressed));
        History switched = history(2, 5, 100, "e5", "line#2");
        assertFalse(HistoryResumeCoordinator.isSameResumeVersion(requested, switched));
        assertFalse(HistoryResumeCoordinator.isSameResumeVersion(requested, null));
    }

    @Test
    public void interruptedMatchingDoesNotSubmitAnotherCandidateLookup() throws Exception {
        Field field = Task.class.getDeclaredField("searchPool");
        field.setAccessible(true);
        ThreadPoolExecutor pool = (ThreadPoolExecutor) field.get(null);
        long submitted = pool.getTaskCount();
        Method method = HistorySourceResolver.class.getDeclaredMethod(
                "resolveCandidateBefore", History.class, Vod.class, TmdbItem.class, boolean.class, long.class);
        method.setAccessible(true);
        Thread.currentThread().interrupt();
        try {
            assertNull(method.invoke(null, new History(), new Vod(),
                    null, true, System.nanoTime() + TimeUnit.SECONDS.toNanos(10)));
            assertTrue("cancellation must preserve the interrupt flag", Thread.currentThread().isInterrupted());
        } finally {
            Thread.interrupted();
        }
        assertEquals("cancelled matching must not spawn another search task", submitted, pool.getTaskCount());
    }

    private static History history(int season, int episode, long updatedAt,
                                   String episodeUrl, String sourceBindingKey) {
        History history = new History();
        history.setCid(7);
        history.setKey("site@@@vod@@@7");
        history.setMediaType("tv");
        history.setTmdbId(88);
        history.setTmdbEpisodePosition(season, episode);
        history.setCreateTime(updatedAt);
        history.setEpisodeUrl(episodeUrl);
        history.setSourceBindingKey(sourceBindingKey);
        history.setPosition(12);
        history.setDuration(34);
        return history;
    }
}
