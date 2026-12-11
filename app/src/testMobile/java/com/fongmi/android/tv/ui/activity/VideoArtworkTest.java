package com.fongmi.android.tv.ui.activity;

import org.junit.BeforeClass;
import org.junit.Test;
import static org.junit.Assert.assertEquals;

/** Executes production Activity hooks and the real state; Android rendering/persistence are effect doubles. */
public class VideoArtworkTest {
    @BeforeClass public static void compile() throws Exception { VideoPlaybackDetailsTest.compileActivityHook(); }
    private String run(String name) throws Exception { return (String) VideoPlaybackDetailsTest.scenario.invoke(null, "art-" + name); }
    @Test public void acceptedArtworkDoesNotChangeStablePoster() throws Exception { assertEquals("A|B|B",run("accepted")); }
    @Test public void nextEpisodeWithoutArtworkRestoresStablePoster() throws Exception { assertEquals("A|A|A",run("next")); }
    @Test public void snapshotAndReopenRetainStablePoster() throws Exception { assertEquals("A|A",run("reopen")); }
    @Test public void detailRefreshPreservesTransientDisplay() throws Exception { assertEquals("C|B|B",run("refresh")); }
    @Test public void sameEpisodeRetryClearsTransientArtwork() throws Exception { assertEquals("A|A",run("retry")); }
    @Test public void requestInvalidationClearsTransientArtwork() throws Exception { assertEquals("A|true",run("invalidate")); }
    @Test public void queueArtworkWinsForRenderingAndMetadata() throws Exception { assertEquals("A|Q|Q",run("queue")); }
    @Test public void pushExplicitArtworkRemainsProtected() throws Exception { assertEquals("A|A|A",run("push")); }
    @Test public void rejectedPreparedResultDoesNotAdoptArtwork() throws Exception { assertEquals("A|A|A",run("rejected")); }
    @Test public void preparedResultUsesTransientArtwork() throws Exception { assertEquals("A|B|B",run("prepared")); }
    @Test public void deferredResultAdoptsOnlyWhenServiceReturns() throws Exception { assertEquals("A|B|A",run("deferred")); }
    @Test public void metadataUsesPlaybackEpisodeWithoutAdvancingOwnership() throws Exception { assertEquals("B|B|episode|episode",run("metadata")); }
    @Test public void stablePosterRendersBeforeEpisodeExists() throws Exception { assertEquals("A",run("initial")); }
    @Test public void staleSuccessAndFailureImageCallbacksCannotReplaceCurrentImage() throws Exception { assertEquals("latest",run("stale-image")); }
    @Test public void qualitySwitchKeepsSameEpisodeArtwork() throws Exception { assertEquals("A|B|B",run("quality")); }
    @Test public void emptyAndNullArtworkRestoreFallback() throws Exception { assertEquals("A|A|A",run("empty")); assertEquals("A|A|A",run("null")); }
    @Test public void lifecycleRejectsArtworkBeforeMutation() throws Exception { assertEquals("A|A|A",run("finishing")); assertEquals("A|A|A",run("destroyed")); }
    @Test public void invalidationDiscardsDeferredArtwork() throws Exception { assertEquals("A|true",run("deferred-invalidate")); }
    @Test public void preparedTakeoverWithoutArtworkRestoresPoster() throws Exception { assertEquals("A|A|A",run("prepared-next")); }
    @Test public void newItemWithSameEpisodeKeyDoesNotInheritArtwork() throws Exception { assertEquals("C|C|C",run("new-item")); }
    @Test public void invalidatedImageRequestCannotPaintWhileNextDetailIsPending() throws Exception { assertEquals("current",run("image-invalidate")); }
    @Test public void sameOwnerWithNewUrlRejectsBothOldCallbacks() throws Exception { assertEquals("latest",run("stale-url")); }
    @Test public void nullOwnerIsCapturedAsEmptyAndRejectedAfterInvalidation() throws Exception { assertEquals("current",run("empty-owner")); }
    @Test public void emptyUrlStartsNoCallbackAndEmptyCaptureIsInvalidated() throws Exception { assertEquals("true|false",run("empty-url")); }
}
