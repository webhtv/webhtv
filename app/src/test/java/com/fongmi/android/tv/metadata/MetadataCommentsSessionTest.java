package com.fongmi.android.tv.ui.helper;

import android.app.Application;
import androidx.fragment.app.FragmentActivity;
import com.fongmi.android.tv.api.config.VodConfig;
import com.fongmi.android.tv.metadata.DetailMetadata;
import com.fongmi.android.tv.metadata.DetailMetadata.*;
import com.fongmi.android.tv.metadata.MetadataComments.Entry;
import com.fongmi.android.tv.metadata.MetadataComments.Kind;
import com.fongmi.android.tv.metadata.MetadataComments.Page;
import com.fongmi.android.tv.metadata.MetadataCommentsState;
import com.fongmi.android.tv.metadata.MetadataCommentsState.Status;
import com.fongmi.android.tv.metadata.MetadataPreferences;
import com.fongmi.android.tv.metadata.MetadataProvider;
import com.fongmi.android.tv.metadata.MetadataRepository;
import com.github.catvod.Init;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.android.controller.ActivityController;
import org.robolectric.annotation.Config;
import org.robolectric.annotation.ConscryptMode;
import org.robolectric.annotation.LooperMode;
import org.robolectric.shadows.ShadowLooper;
import org.robolectric.util.ReflectionHelpers;
import java.time.Clock;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import static org.junit.Assert.*;

@RunWith(RobolectricTestRunner.class)
@ConscryptMode(ConscryptMode.Mode.OFF)
@Config(sdk = 28, application = Application.class)
@LooperMode(LooperMode.Mode.PAUSED)
public class MetadataCommentsSessionTest {
    @Test public void withoutCommentsRendererBindUpdateAndPhotosNeverScheduleComments() throws Exception {
        try (Fixture f = new Fixture()) {
            f.bind("1");
            f.drain();
            f.session.updateTmdb(DetailMetadata.EMPTY);
            f.drain();
            assertTrue(f.photoCalls > 0);
            assertTrue(f.commentCalls.isEmpty());
            assertNull(ReflectionHelpers.getField(f.session, "commentsDialog"));
        }
    }

    @Test public void registeredRendererAutomaticallyLoadsShortCommentsBeforePhotosFinish() throws Exception {
        try (Fixture f = new Fixture()) {
            f.registerComments();
            f.bind("1");
            f.work.removeFirst().run();
            assertEquals(Status.LOADING, f.latest().shortComments().status());
            assertEquals(Status.IDLE, f.latest().reviews().status());
            f.awaitPending();
            ShadowLooper.idleMainLooper();
            assertEquals(List.of(Kind.SHORT), f.commentCalls);
            assertEquals(Status.READY, f.latest().shortComments().status());
            assertEquals("1-SHORT", f.latest().shortComments().entries().get(0).text());
            assertEquals("comments must not await the photo job", 0, f.photoCalls);
            assertFalse("photo job remains independently queued", f.work.isEmpty());
            f.drain();
            assertTrue(f.photoCalls > 0);
            assertEquals(List.of(Kind.SHORT), f.commentCalls);
        }
    }

    @Test public void typedDoubanPinLoadsCommentsWhileGenericMetadataRemainsQueued() throws Exception {
        try (Fixture f = new Fixture()) {
            f.assertCommentsBeforeGenericMetadata();
            assertTrue(f.commentQueries.isEmpty());
        }
    }

    @Test public void unpinnedExactMatchLoadsCommentsWhileGenericMetadataRemainsQueued() throws Exception {
        try (Fixture f = new Fixture()) {
            f.pin = null;
            f.assertCommentsBeforeGenericMetadata();
            assertEquals(List.of(new Query("Fixture", 2024, MediaType.MOVIE, "en")), f.commentQueries);
        }
    }

    @Test public void nonDoubanPinWaitsForVerifiedSelectedSnapshot() throws Exception {
        try (Fixture f = new Fixture()) {
            f.pin = new Identity(Source.BANGUMI, MediaType.MOVIE, "92");
            f.registerComments();
            f.bind("1");
            ShadowLooper.idleMainLooper();
            assertNull(f.pending());
            assertTrue(f.commentCalls.isEmpty());
            assertTrue(f.commentQueries.isEmpty());
            assertEquals(0, f.selectedDetailCalls);
            f.drain();
            assertEquals(Status.READY, f.latest().shortComments().status());
            assertEquals(List.of(Kind.SHORT), f.commentCalls);
            assertEquals(List.of(new Query("Verified title", 2021, MediaType.MOVIE, "en")), f.commentQueries);
            assertTrue(f.selectedDetailCalls > 0);
        }
    }

    @Test public void staleEarlyCallbackDoesNotStartComments() throws Exception {
        for (String action : List.of("invalidate", "reset", "close", "resource", "revision", "pin", "disabled")) {
            try (Fixture f = new Fixture()) {
                ArrayDeque<Runnable> ui = new ArrayDeque<>();
                long[] revision = {0};
                boolean[] enabled = {true};
                List<String> starts = new ArrayList<>();
                DetailMetadataSession.Engine engine = new DetailMetadataSession.Engine(f.repository, f.work::add, ui::add,
                        requested -> f.active, () -> enabled[0], () -> revision[0], ignored -> {});
                ReflectionHelpers.setField(engine, "onResolved", (Runnable) () -> starts.add("started"));
                f.active = new Resource("config", "site", "1");
                engine.bind(f.active, new Query("Fixture", 2024, MediaType.MOVIE, "en"), DetailMetadata.EMPTY, null);
                assertFalse("early callback must be queued: " + action, ui.isEmpty());
                switch (action) {
                    case "invalidate" -> engine.invalidate();
                    case "reset" -> engine.reset();
                    case "close" -> engine.close();
                    case "resource" -> f.active = new Resource("config", "site", "2");
                    case "revision" -> revision[0]++;
                    case "pin" -> f.pin = new Identity(Source.DOUBAN, MediaType.MOVIE, "302");
                    case "disabled" -> enabled[0] = false;
                }
                while (!ui.isEmpty()) ui.removeFirst().run();
                assertTrue(action + " must discard the stale start", starts.isEmpty());
                engine.close();
            }
        }
    }

    @Test public void inlineAndDialogSharePagesAndReviewsRemainLazyUntilSelected() throws Exception {
        try (Fixture f = new Fixture()) {
            f.registerComments();
            f.bind("1");
            f.drain();
            assertEquals(List.of(Kind.SHORT), f.commentCalls);
            f.session.showCommentsDialog(Kind.SHORT);
            f.drain();
            assertNotNull(ReflectionHelpers.getField(f.session, "commentsDialog"));
            assertEquals("opening loaded short tab must not reload", List.of(Kind.SHORT), f.commentCalls);
            f.session.selectComments(Kind.REVIEW);
            f.drain();
            assertEquals(List.of(Kind.SHORT, Kind.REVIEW), f.commentCalls);
            assertEquals(Status.READY, f.latest().reviews().status());
            f.session.requestComments(Kind.REVIEW);
            f.drain();
            assertEquals("exhausted shared page is retained", 2, f.commentCalls.size());
        }
    }

    @Test public void bindResetStopAndCloseCancelSharedCommentsAndDismissPanel() throws Exception {
        for (String action : List.of("bind", "reset", "stop", "close")) {
            try (Fixture f = new Fixture()) {
                f.registerComments();
                f.bind("1");
                f.drain();
                f.session.showCommentsDialog(Kind.SHORT);
                f.blockReviews = true;
                f.session.selectComments(Kind.REVIEW);
                assertTrue(action + " starts review request", f.reviewStarted.await(5, TimeUnit.SECONDS));
                Future<?> pending = f.pending();
                assertNotNull(pending);
                switch (action) {
                    case "bind" -> f.bind("2");
                    case "reset" -> f.session.reset();
                    case "stop" -> f.session.onStop(f.activity);
                    case "close" -> f.session.close();
                }
                assertTrue(action + " cancels shared request", pending.isCancelled());
                assertTrue(action + " interrupts provider", f.reviewInterrupted.await(5, TimeUnit.SECONDS));
                assertNull(action + " clears open panel", ReflectionHelpers.getField(f.session, "commentsDialog"));
                f.drain();
                assertTrue(action + " drops the old review", f.states.stream()
                        .flatMap(state -> state.reviews().entries().stream())
                        .noneMatch(entry -> entry.text().equals("1-REVIEW")));
                if (action.equals("bind")) assertEquals("2-SHORT", f.latest().shortComments().entries().get(0).text());
            }
        }
    }

    @Test public void rebindDiscardsCompletedPageWaitingForUiDelivery() throws Exception {
        try (Fixture f = new Fixture()) {
            f.registerComments();
            f.bind("1");
            f.work.removeFirst().run();
            f.awaitPending();
            assertEquals(Status.LOADING, f.latest().shortComments().status());
            f.bind("2");
            f.drain();
            assertEquals("2-SHORT", f.latest().shortComments().entries().get(0).text());
            assertTrue(f.states.stream().flatMap(state -> state.shortComments().entries().stream())
                    .noneMatch(entry -> entry.text().equals("1-SHORT")));
        }
    }

    @Test public void confirmedSameDoubanIdentityKeepsRowsWithoutReadOrRender() throws Exception {
        for (boolean automatic : List.of(false, true)) {
            try (Fixture f = new Fixture()) {
                if (automatic) f.pin = null;
                f.registerComments();
                f.bind("1");
                f.drain();
                f.session.selectComments(Kind.REVIEW);
                f.drain();
                int count = f.states.size();
                f.confirm(new Identity(Source.DOUBAN, MediaType.MOVIE, "301"));
                f.drain();
                assertEquals("no comment renderer callback after equivalent confirmation", count, f.states.size());
                assertEquals(List.of(Kind.SHORT, Kind.REVIEW), f.commentCalls);
            }
        }
    }

    @Test public void confirmingSamePinKeepsAnInFlightLongReview() throws Exception {
        for (boolean automatic : List.of(false, true)) try (Fixture f = new Fixture()) {
            if (automatic) f.pin = null;
            f.registerComments();
            f.bind("1");
            f.drain();
            f.blockReviews = true;
            f.session.selectComments(Kind.REVIEW);
            assertTrue(f.reviewStarted.await(5, TimeUnit.SECONDS));
            Future<?> pending = f.pending();
            int count = f.states.size();
            f.confirm(new Identity(Source.DOUBAN, MediaType.MOVIE, "301"));
            assertSame(pending, f.pending());
            assertFalse(pending.isCancelled());
            assertEquals(count, f.states.size());
            f.release.countDown();
            f.drain();
            assertEquals(Status.READY, f.latest().reviews().status());
        }
    }

    @Test public void verifiedEquivalentProviderKeepsAnInFlightReview() throws Exception {
        try (Fixture f = new Fixture()) {
            Identity selected = new Identity(Source.BANGUMI, MediaType.MOVIE, "7");
            f.pin = selected;
            f.selectedTitle = "Fixture";
            f.selectedYear = 2024;
            f.bind("1"); f.drain();
            assertTrue(f.selectedDetailCalls > 0);
            f.repository.clear(f.active);
            f.registerComments(); f.bind("1"); f.drain();
            f.blockReviews = true;
            f.session.selectComments(Kind.REVIEW);
            assertTrue(f.reviewStarted.await(5, TimeUnit.SECONDS));
            Future<?> pending = f.pending();
            int renders = f.states.size();
            f.confirm(selected);
            assertSame(pending, f.pending());
            assertFalse(pending.isCancelled());
            assertEquals(renders, f.states.size());
            f.release.countDown();
            f.drain();
            assertEquals(Status.READY, f.latest().reviews().status());
            assertEquals(1, f.commentQueries.size());
            assertEquals(List.of(Kind.SHORT, Kind.REVIEW), f.commentCalls);
        }
    }

    @Test public void equivalentHostRebindKeepsCommentControllerAndPagination() throws Exception {
        try (Fixture f = new Fixture()) {
            f.total = 3;
            f.registerComments(); f.bind("1"); f.drain();
            f.session.requestComments(Kind.SHORT); f.drain();
            assertEquals(2, f.latest().shortComments().entries().size());
            Object controller = ReflectionHelpers.getField(f.session, "comments");
            int count = f.states.size();
            f.confirm(f.pin); f.drain();
            assertEquals(count, f.states.size());
            f.session.showCommentsDialog(Kind.SHORT);
            Object dialog = ReflectionHelpers.getField(f.session, "commentsDialog");
            assertNotNull(dialog);
            count = f.states.size();
            f.bind("1"); f.drain();
            assertSame(controller, ReflectionHelpers.getField(f.session, "comments"));
            assertSame(dialog, ReflectionHelpers.getField(f.session, "commentsDialog"));
            assertEquals(count, f.states.size());
            f.session.requestComments(Kind.SHORT); f.drain();
            assertEquals(List.of(0, 1, 2), f.offsets);
        }
    }

    @Test public void changedDoubanIdAndFailedOrExplicitlyClearedCommentsReload() throws Exception {
        try (Fixture f = new Fixture()) {
            f.registerComments(); f.bind("1"); f.drain();
            f.confirm(new Identity(Source.DOUBAN, MediaType.MOVIE, "999")); f.drain();
            assertEquals("999", f.identities.get(f.identities.size() - 1));
            assertEquals(2, f.commentCalls.size());
            f.repository.clearCache();
            f.failComments = true;
            f.confirm(f.pin); f.drain();
            assertEquals(Status.ERROR, f.latest().shortComments().status());
            f.failComments = false;
            f.confirm(f.pin); f.drain();
            assertEquals(Status.READY, f.latest().shortComments().status());
            assertEquals(4, f.commentCalls.size());
        }
    }

    @Test public void aNewProviderWithIdenticalVerifiedEvidenceDoesNotRepeatDoubanRequests() throws Exception {
        try (Fixture f = new Fixture()) {
            f.pin = null;
            f.selectedTitle = "Fixture";
            f.selectedYear = 2024;
            f.registerComments(); f.bind("1"); f.drain();
            f.confirm(new Identity(Source.BANGUMI, MediaType.MOVIE, "7")); f.drain();
            assertTrue(f.selectedDetailCalls > 0);
            assertEquals(1, f.commentQueries.size());
            assertEquals(List.of(Kind.SHORT), f.commentCalls);
            assertEquals(Status.READY, f.latest().shortComments().status());
        }
    }

    @Test public void nonDoubanChangedTrustedEvidenceRevalidatesWithoutServingWrongIdentity() throws Exception {
        try (Fixture f = new Fixture()) {
            f.pin = new Identity(Source.BANGUMI, MediaType.MOVIE, "7");
            f.registerComments(); f.bind("1"); f.drain();
            int count = f.states.size();
            f.confirm(f.pin); f.drain();
            assertEquals(count, f.states.size());
            assertEquals(1, f.commentQueries.size());
            f.selectedTitle = "Different verified title";
            f.now.set(TimeUnit.DAYS.toMillis(2));
            f.matchId = "999";
            f.confirm(f.pin); f.drain();
            assertEquals("Different verified title", f.commentQueries.get(1).title());
            assertEquals("999", f.identities.get(f.identities.size() - 1));
        }
    }

    private static final class Fixture implements AutoCloseable {
        private final boolean enabled;
        private final com.fongmi.android.tv.bean.Config previousConfig;
        private final ActivityController<FragmentActivity> activityController;
        private final FragmentActivity activity;
        private final DetailMetadataSession session;
        private final ArrayDeque<Runnable> work = new ArrayDeque<>();
        private final List<Kind> commentCalls = new ArrayList<>();
        private final List<Query> commentQueries = new ArrayList<>();
        private final MetadataRepository repository;
        private Identity pin = new Identity(Source.DOUBAN, MediaType.MOVIE, "301");
        private int selectedDetailCalls;
        private final List<MetadataCommentsState> states = new ArrayList<>();
        private final CountDownLatch reviewStarted = new CountDownLatch(1), reviewInterrupted = new CountDownLatch(1);
        private final CountDownLatch release = new CountDownLatch(1);
        private boolean blockReviews;
        private int photoCalls, total = 1;
        private final List<Integer> offsets = new ArrayList<>();
        private final List<String> identities = new ArrayList<>();
        private boolean failComments;
        private String selectedTitle = "Verified title", matchId = "301";
        private int selectedYear = 2021;
        private final java.util.concurrent.atomic.AtomicLong now = new java.util.concurrent.atomic.AtomicLong();
        private final Clock clock = new Clock() {
            public java.time.ZoneId getZone() { return java.time.ZoneOffset.UTC; }
            public Clock withZone(java.time.ZoneId zone) { return this; }
            public java.time.Instant instant() { return java.time.Instant.ofEpochMilli(now.get()); }
            public long millis() { return now.get(); }
        };
        private Resource active;

        Fixture() {
            Init.set(RuntimeEnvironment.getApplication());
            enabled = MetadataPreferences.isEnabled();
            MetadataPreferences.setEnabled(true);
            previousConfig = ReflectionHelpers.getField(VodConfig.get(), "config");
            ReflectionHelpers.setField(VodConfig.get(), "config", new com.fongmi.android.tv.bean.Config().interfaceKey("config"));
            MetadataProvider provider = new MetadataProvider() {
                public Source source() { return Source.DOUBAN; }
                public Availability availability(Resource resource) { return Availability.AVAILABLE; }
                public List<Candidate> search(Resource resource, Query query) { return List.of(); }
                public List<Candidate> searchComments(Resource resource, Query query) {
                    commentQueries.add(query);
                    return List.of(new Candidate(new Identity(Source.DOUBAN, MediaType.MOVIE, matchId), query.title(), query.year(), ""));
                }
                public DetailMetadata detail(Resource resource, Identity identity, String language) { return DetailMetadata.EMPTY; }
                public List<String> photos(Resource resource, Identity identity, String language) {
                    photoCalls++;
                    return List.of("https://example.org/photo.jpg");
                }
                public Page comments(Resource resource, Identity identity, Kind kind, int offset, String language) throws InterruptedException {
                    commentCalls.add(kind);
                    offsets.add(offset);
                    identities.add(identity.id());
                    if (failComments) throw new IllegalStateException("fixture comments failure");
                    if (kind == Kind.REVIEW && blockReviews) {
                        reviewStarted.countDown();
                        try { release.await(); }
                        catch (InterruptedException error) { reviewInterrupted.countDown(); throw error; }
                    }
                    Entry entry = new Entry(Source.DOUBAN, kind, resource.vodId() + kind + offset, "Fixture review",
                            resource.vodId() + "-" + kind, "Fixture author", 4, 5, "2026-08-20", 0, 0,
                            "https://movie.douban.com/subject/301/");
                    return new Page(kind, List.of(entry), total, offset, 1);
                }
            };
            MetadataProvider selected = new MetadataProvider() {
                public Source source() { return Source.BANGUMI; }
                public Availability availability(Resource resource) { return Availability.AVAILABLE; }
                public List<Candidate> search(Resource resource, Query query) { return List.of(); }
                public DetailMetadata detail(Resource resource, Identity identity, String language) {
                    selectedDetailCalls++;
                    return new DetailMetadata(selectedTitle, "", "", "", selectedYear, "", "", "", "", null);
                }
            };
            repository = new MetadataRepository(List.of(provider, selected), new MetadataRepository.Bindings() {
                public Identity get(Resource resource) { return pin; }
                public void put(Resource resource, Identity identity) { pin = identity; }
                public void clear(Resource resource) { pin = null; }
            }, source -> true, clock);
            activityController = Robolectric.buildActivity(FragmentActivity.class).setup();
            activity = activityController.get();
            session = new DetailMetadataSession(activity, ignored -> {}, ignored -> {}, repository, work::add, requested -> active);
        }

        void assertCommentsBeforeGenericMetadata() throws Exception {
            registerComments();
            bind("1");
            assertNotNull("comments must start without running generic work", pending());
            awaitPending();
            ShadowLooper.idleMainLooper();
            assertEquals(Status.READY, latest().shortComments().status());
            assertEquals(Status.IDLE, latest().reviews().status());
            assertEquals("1-SHORT", latest().shortComments().entries().get(0).text());
            assertEquals(List.of(Kind.SHORT), commentCalls);
            assertEquals("generic metadata is still queued", 1, work.size());
            assertEquals(0, photoCalls);
            drain();
            assertEquals("generic completion must not fetch comments twice", List.of(Kind.SHORT), commentCalls);
        }
        void confirm(Identity identity) {
            session.showMatchDialog(null);
            Object dialog = ReflectionHelpers.getField(session, "dialog");
            assertTrue(repository.pin(active, identity));
            Runnable changed = ReflectionHelpers.getField(dialog, "changed");
            ReflectionHelpers.callInstanceMethod(dialog, "dismiss");
            changed.run();
        }
        void registerComments() { session.setCommentsRenderer(states::add); }
        MetadataCommentsState latest() { return states.get(states.size() - 1); }
        Future<?> pending() {
            Object comments = ReflectionHelpers.getField(session, "comments");
            return comments == null ? null : ReflectionHelpers.getField(comments, "pending");
        }
        void awaitPending() throws Exception {
            Future<?> pending = pending();
            if (pending != null) pending.get(5, TimeUnit.SECONDS);
        }
        void bind(String id) {
            active = new Resource("config", "site", id);
            session.bind(active, new Query("Fixture", 2024, MediaType.MOVIE, "en"), DetailMetadata.EMPTY, null);
        }
        void drain() throws Exception {
            while (!work.isEmpty()) work.removeFirst().run();
            awaitPending();
            ShadowLooper.idleMainLooper();
        }
        @Override public void close() {
            session.close();
            release.countDown();
            activityController.pause().stop().destroy();
            ReflectionHelpers.setField(VodConfig.get(), "config", previousConfig);
            MetadataPreferences.setEnabled(enabled);
        }
    }
}
