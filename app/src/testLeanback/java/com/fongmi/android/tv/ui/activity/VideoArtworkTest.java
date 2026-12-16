package com.fongmi.android.tv.ui.activity;

import static org.junit.Assert.assertEquals;

import org.junit.BeforeClass;
import org.junit.Test;

/** Exact Activity methods and shared state; Android rendering/persistence are deterministic proxies. */
public class VideoArtworkTest {
    @BeforeClass public static void compileActivity() throws Exception {
        VideoPlaybackDetailsTest.compileActivityHook();
    }

    private String run(String name) throws Exception {
        return (String) VideoPlaybackDetailsTest.artworkScenario.invoke(null, name);
    }

    @Test public void acceptedArtworkDoesNotReplaceStablePoster() throws Exception {
        assertEquals("B|A|B", run("accepted"));
        assertEquals("B", run("emitted"));
    }
    @Test public void nextEpisodeAndSameEpisodeRetryRestoreStablePoster() throws Exception {
        assertEquals("A|A|A", run("next"));
        assertEquals("A|A|A", run("retry"));
    }
    @Test public void emptyAcceptedResultClearsTemporaryArtwork() throws Exception {
        assertEquals("A|A|A", run("empty-result"));
    }
    @Test public void stableDetailRefreshPersistsWithoutErasingOverride() throws Exception {
        assertEquals("B|C|B", run("details"));
        assertEquals("B|C|C|B", run("details-persisted"));
    }
    @Test public void snapshotAndReopenProxyKeepStablePosterAndIntent() throws Exception {
        assertEquals("B|A|A|A|id|intent-pic", run("saved"));
    }
    @Test public void queueAndExplicitPushArtworkRetainPriority() throws Exception {
        assertEquals("Q|A|Q", run("queue"));
        assertEquals("old-pic|old-pic|old-pic", run("push"));
    }
    @Test public void newItemInvalidationRemovesOldEpisodeOverride() throws Exception {
        assertEquals("C|C|C", run("new-item"));
    }
    @Test public void preparedAndLifecycleGatesRemainAuthoritative() throws Exception {
        assertEquals("B|A|B", run("prepared"));
        for(String name : new String[]{"stale","finishing","destroyed","prepared-no-service"})
            assertEquals(name,"A|A|A",run(name));
    }
    @Test public void deferredResultIsAppliedOnlyWhenReplayedAndNotAfterInvalidation() throws Exception {
        assertEquals("A|A|true|B|A",run("deferred"));
        assertEquals("A|A|true",run("deferred-invalidated"));
    }
    @Test public void metadataUsesPlayingEpisodeNotNewUiSelection() throws Exception {
        assertEquals("B|A|B",run("metadata-selection"));
    }
    @Test public void qualitySwitchPreservesEpisodeArtworkAndMetadata() throws Exception {
        assertEquals("B|A|B",run("quality"));
    }
    @Test public void initialArtworkKeepsExplicitPushPriority() throws Exception {
        assertEquals("detail|old-pic",run("initial-priority"));
    }
    @Test public void initialArtworkWorksWithoutEpisodeOrHistory() throws Exception {
        assertEquals("A",run("initial"));
        assertEquals("A",run("initial-no-history"));
        assertEquals("A",run("initial-after-invalidation"));
    }
    @Test public void oldImageSuccessAndFailureCannotReplaceCurrentArtwork() throws Exception {
        for(String name : new String[]{"callback-episode","callback-retry","callback-detail","callback-failure","callback-invalidated","callback-empty"})
            assertEquals(name,"new",run(name));
    }
    @Test public void invalidationRejectsPostedOldArtworkColor() throws Exception {
        assertEquals("new",run("color-invalidated"));
        assertEquals("new",run("color-detail"));
    }
}
