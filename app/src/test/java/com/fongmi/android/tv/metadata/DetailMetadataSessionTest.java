package com.fongmi.android.tv.ui.helper;

import com.fongmi.android.tv.metadata.DetailMetadata;
import com.fongmi.android.tv.metadata.DetailMetadata.*;
import com.fongmi.android.tv.metadata.MetadataProvider;
import com.fongmi.android.tv.metadata.MetadataRepository;
import org.junit.Test;
import java.time.Clock;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.Executor;
import static org.junit.Assert.*;

@org.junit.runner.RunWith(org.robolectric.RobolectricTestRunner.class)
@org.robolectric.annotation.ConscryptMode(org.robolectric.annotation.ConscryptMode.Mode.OFF)
@org.robolectric.annotation.Config(sdk = 28, application = android.app.Application.class)
public class DetailMetadataSessionTest {
    private static final Resource ONE = new Resource("config-a", "site", "1");
    private static final Resource TWO = new Resource("config-a", "site", "2");
    private static final Query QUERY = new Query("Fixture", 2024, MediaType.MOVIE, "en");
    private final Queue work = new Queue();
    private final Queue ui = new Queue();
    private final List<DetailMetadata> renders = new ArrayList<>();
    private String config = "config-a";
    private boolean enabled = true;
    private Availability available = Availability.AVAILABLE;
    private int searches;
    private final Map<Resource, Identity> pins = new HashMap<>();
    private final MetadataRepository repository = new MetadataRepository(List.of(new MetadataProvider() {
        public Source source() { return Source.DOUBAN; }
        public Availability availability(Resource resource) { return available; }
        public List<Candidate> search(Resource resource, Query query) {
            searches++;
            return List.of(new Candidate(new Identity(Source.DOUBAN, MediaType.MOVIE, "7"), "Fixture", 2024, ""));
        }
        public DetailMetadata detail(Resource resource, Identity identity, String language) { return data("Resolved " + identity.id()); }
    }), new MetadataRepository.Bindings() {
        public Identity get(Resource resource) { return pins.get(resource); }
        public void put(Resource resource, Identity identity) { pins.put(resource, identity); }
        public void clear(Resource resource) { pins.remove(resource); }
    }, source -> enabled, Clock.systemUTC());
    private final DetailMetadataSession.Engine session = new DetailMetadataSession.Engine(repository, work, ui,
            resource -> new Resource(config, resource.siteKey(), resource.vodId()), () -> enabled, renders::add);

    @Test public void nativeTmdbMatchKeepsTheSelectedMediaTypeAndId() {
        var movie = DetailMetadataSession.nativeTmdbMatch(
                new Candidate(new Identity(Source.TMDB, MediaType.MOVIE, "7"), "Movie", 2024, "poster"));
        var tv = DetailMetadataSession.nativeTmdbMatch(
                new Candidate(new Identity(Source.TMDB, MediaType.TV, "8"), "Series", 0, ""));
        assertEquals(7, movie.getTmdbId());
        assertEquals("movie", movie.getMediaType());
        assertEquals("poster", movie.getPosterUrl());
        assertEquals(8, tv.getTmdbId());
        assertEquals("tv", tv.getMediaType());
    }

    @Test public void nativeTmdbMatchRejectsOtherSourcesAndUnsupportedIdentities() {
        for (Identity identity : List.of(
                new Identity(Source.DOUBAN, MediaType.MOVIE, "7"),
                new Identity(Source.BANGUMI, MediaType.TV, "7"),
                new Identity(Source.TMDB, MediaType.UNKNOWN, "7"),
                new Identity(Source.TMDB, MediaType.TV, "4294967296"))) {
            assertNull(DetailMetadataSession.nativeTmdbMatch(new Candidate(identity, "Fixture", 0, "")));
        }
    }

    @Test public void resolvesOffUiAndRendersOnlyAfterDispatch() {
        session.bind(ONE, QUERY, data("Raw"), null);
        assertTrue(renders.isEmpty()); assertEquals(0, searches);
        work.next(); assertTrue(renders.isEmpty()); ui.next();
        assertEquals("Resolved 7", last().title());
    }
    @Test public void rebindingRevokesAlreadyQueuedResult() {
        session.bind(ONE, QUERY, data("First"), null); work.next();
        session.bind(TWO, QUERY, data("Second"), data("Latest TMDB")); ui.next();
        assertTrue(renders.isEmpty()); work.next(); ui.next();
        assertEquals("Latest TMDB", last().title());
    }
    @Test public void updateTmdbRevokesOlderOverlay() {
        session.bind(ONE, QUERY, data("Raw"), null); work.next();
        session.updateTmdb(data("New TMDB")); ui.next(); assertTrue(renders.isEmpty());
        work.next(); ui.next(); assertEquals("New TMDB", last().title());
    }
    @Test public void newPinRejectsAnAlreadyResolvedResult() {
        session.bind(ONE, QUERY, data("Raw"), null); work.next();
        repository.pin(ONE, new Identity(Source.DOUBAN, MediaType.MOVIE, "9")); ui.next();
        assertTrue(renders.isEmpty()); session.refresh(); work.next(); ui.next();
        assertEquals("Resolved 9", last().title());
    }
    @Test public void configurationChangeDiscardsOldResult() {
        session.bind(ONE, QUERY, data("Raw"), null); work.next(); config = "config-b"; ui.next();
        assertTrue(renders.isEmpty()); assertFalse(session.isBound());
    }
    @Test public void disabledMasterRevertsLegacyAndDoesNotFetch() {
        enabled = false; session.bind(ONE, QUERY, data("Raw"), data("Embedded")); ui.drain();
        assertNull(last()); assertTrue(work.tasks.isEmpty()); assertEquals(0, searches);
    }
    @Test public void sourceSwitchDiscardsQueuedOverlay() {
        session.bind(ONE, QUERY, data("Raw"), null); work.next(); available = Availability.DISABLED; ui.next();
        assertNull(last()); assertEquals(1, renders.size());
    }
    @Test public void resetAndCloseRevokePendingResults() {
        session.bind(ONE, QUERY, data("Raw"), null); work.next(); session.reset(); ui.drain();
        assertFalse(session.isBound()); assertNull(last());
        session.bind(ONE, QUERY, data("Raw"), null); work.next(); session.close(); ui.next();
        int count = renders.size(); session.bind(ONE, QUERY, data("Raw"), null);
        assertFalse(session.isBound()); assertEquals(count, renders.size());
    }
    @Test public void clearOnlyCurrentPinThenResolveDefault() {
        Identity identity = new Identity(Source.DOUBAN, MediaType.MOVIE, "9");
        repository.pin(ONE, identity); repository.pin(TWO, identity);
        session.bind(ONE, QUERY, data("Raw"), null); repository.clear(ONE); session.refresh();
        assertNull(repository.pinned(ONE)); assertEquals(identity, repository.pinned(TWO));
        work.drain(); ui.drain(); assertEquals("Resolved 7", last().title());
    }
    @Test public void resetCallbackCannotOverwriteNewBinding() {
        session.reset();
        session.bind(ONE, QUERY, data("Raw"), null);
        ui.drain(); assertTrue(renders.isEmpty());
        work.drain(); ui.drain(); assertEquals("Resolved 7", last().title());
    }
    @Test public void masterSwitchDuringRequestRevertsOverlay() {
        session.bind(ONE, QUERY, data("Raw"), null); work.next();
        enabled = false; ui.next(); assertNull(last());
    }
    @Test public void missingCredentialsDoNotMakeRequests() {
        available = Availability.NOT_CONFIGURED;
        session.bind(ONE, QUERY, data("Raw"), null); work.drain(); ui.drain();
        assertEquals(0, searches); assertNull(last());
    }
    @Test public void stoppedSessionRejectsQueuedWork() {
        session.bind(ONE, QUERY, data("Raw"), null); session.invalidate();
        work.drain(); ui.drain(); assertEquals(0, searches); assertTrue(renders.isEmpty());
    }
    @Test public void invalidationCancelsQueuedFutureRatherThanOnlyIgnoringIt() {
        session.bind(ONE, QUERY, data("Raw"), null);
        Runnable queued = work.tasks.get(0);
        session.invalidate();
        assertTrue("Submitted work must be cancellable", queued instanceof java.util.concurrent.Future<?>);
        assertTrue(((java.util.concurrent.Future<?>) queued).isCancelled());
    }
    @Test public void lifecycleCancellationInterruptsProviderAndSkipsFurtherProviders() throws Exception {
        for (boolean blockDetail : List.of(false, true)) {
        for (String operation : List.of("stop", "reset", "close", "bind", "refresh", "tmdb")) {
            BlockingProvider first = new BlockingProvider(Source.DOUBAN);
            first.blockDetail = blockDetail;
            BlockingProvider second = new BlockingProvider(Source.BANGUMI);
            second.release.countDown();
            MetadataRepository repo = new MetadataRepository(List.of(first, second), new MetadataRepository.Bindings() {
                public Identity get(Resource resource) { return null; }
                public void put(Resource resource, Identity identity) { }
                public void clear(Resource resource) { }
            }, source -> true, Clock.systemUTC());
            Queue queued = new Queue();
            java.util.concurrent.ConcurrentLinkedQueue<Runnable> delivery = new java.util.concurrent.ConcurrentLinkedQueue<>();
            DetailMetadataSession.Engine engine = new DetailMetadataSession.Engine(repo, queued, delivery::add,
                    resource -> resource, () -> true, renders::add);
            engine.bind(ONE, QUERY, data("Raw"), null);
            Thread runner = new Thread(queued.tasks.remove(0), "metadata-cancellation-fixture");
            runner.start();
            try {
                assertTrue(first.entered.await(2, java.util.concurrent.TimeUnit.SECONDS));
                switch (operation) {
                    case "stop": engine.invalidate(); break;
                    case "reset": engine.reset(); break;
                    case "close": engine.close(); break;
                    case "bind": engine.bind(TWO, QUERY, data("New"), null); break;
                    case "refresh": engine.refresh(); break;
                    case "tmdb": engine.updateTmdb(data("TMDB")); break;
                }
                assertTrue(operation + " must interrupt the running provider", first.interrupted.await(2, java.util.concurrent.TimeUnit.SECONDS));
            } finally {
                first.release.countDown(); runner.join(2000);
            }
            assertFalse(runner.isAlive());
            assertEquals(operation + " must not dispatch later providers", 0, second.calls);
            assertEquals(blockDetail ? 1 : 0, first.details);
            if (blockDetail) {
                repo.resolve(ONE, QUERY, data("Raw"), null);
                assertEquals(operation + " must not cache interrupted details", 2, first.details);
            } else {
                assertEquals(1, repo.search(ONE, Source.DOUBAN, QUERY).size());
                assertEquals(operation + " must not cache interrupted search results", 2, first.calls);
            }
            while (!delivery.isEmpty()) delivery.remove().run();
            assertTrue(renders.stream().allMatch(java.util.Objects::isNull));
        }
        }
    }
    private static final class BlockingProvider implements MetadataProvider {
        final Source source;
        final java.util.concurrent.CountDownLatch entered = new java.util.concurrent.CountDownLatch(1);
        final java.util.concurrent.CountDownLatch release = new java.util.concurrent.CountDownLatch(1);
        final java.util.concurrent.CountDownLatch interrupted = new java.util.concurrent.CountDownLatch(1);
        int calls, details;
        boolean blockDetail;
        BlockingProvider(Source source) { this.source = source; }
        public Source source() { return source; }
        public List<Candidate> search(Resource resource, Query query) {
            calls++;
            if (!blockDetail) block();
            return List.of(new Candidate(new Identity(source, MediaType.MOVIE, "31"), "Fixture", 2024, ""));
        }
        public DetailMetadata detail(Resource resource, Identity identity, String language) {
            details++;
            if (blockDetail) block();
            return data("Fixture");
        }
        private void block() {
            entered.countDown();
            try { release.await(); }
            catch (InterruptedException e) { interrupted.countDown(); Thread.currentThread().interrupt(); }
        }
    }
    @Test public void offOnPolicyChangeBeforeStartPreventsAnyProviderRequest() {
        java.util.concurrent.atomic.AtomicLong revision = new java.util.concurrent.atomic.AtomicLong();
        DetailMetadataSession.Engine engine = new DetailMetadataSession.Engine(repository, work, ui,
                resource -> resource, () -> true, revision::get, renders::add);
        engine.bind(ONE, QUERY, data("Raw"), null);
        revision.addAndGet(2);
        work.drain(); ui.drain();
        assertEquals(0, searches);
        assertTrue(renders.isEmpty());
    }
    @Test public void offOnPolicyChangeAfterResolveRejectsOldOverlay() {
        java.util.concurrent.atomic.AtomicLong revision = new java.util.concurrent.atomic.AtomicLong();
        DetailMetadataSession.Engine engine = new DetailMetadataSession.Engine(repository, work, ui,
                resource -> resource, () -> true, revision::get, renders::add);
        engine.bind(ONE, QUERY, data("Raw"), null); work.next();
        revision.addAndGet(2); ui.drain();
        assertTrue(renders.isEmpty());
    }
    @Test public void photosResolveAsynchronouslyAfterTextAndCancelOnStopOrPolicyChange() {
        List<List<String>> photoRenders = new ArrayList<>();
        java.util.concurrent.atomic.AtomicLong revision = new java.util.concurrent.atomic.AtomicLong();
        var engine = new DetailMetadataSession.Engine(repository, work, ui, r -> r, () -> enabled, revision::get,
                renders::add, photoRenders::add);
        engine.bind(ONE, QUERY, new DetailMetadata("Raw", "", "", "", 2024, "", "", "", "", null), null);
        work.next();
        ui.drain();
        assertEquals(1, renders.size());
        assertEquals("Only clearing is allowed before photo aggregation runs", List.of(List.of()), photoRenders);
        work.next();
        ui.drain();
        assertEquals(2, photoRenders.size());
        engine.invalidate();
        engine.bind(ONE, QUERY, new DetailMetadata("Raw", "", "", "", 2024, "", "", "", "", null), null);
        work.next();
        ui.drain();
        revision.incrementAndGet();
        work.next();
        ui.drain();
        assertEquals("Stale photo callback after policy change must be dropped", 3, photoRenders.size());
    }

    @Test public void stoppedPhotoRequestIsInterruptedAndNoLaterPhotosAreRenderedOrCached() throws Exception {
        var entered = new java.util.concurrent.CountDownLatch(1);
        var interrupted = new java.util.concurrent.CountDownLatch(1);
        var release = new java.util.concurrent.CountDownLatch(1);
        int[] requests = {0};
        MetadataProvider provider = new MetadataProvider() {
            public Source source() { return Source.DOUBAN; }
            public List<Candidate> search(Resource resource, Query query) {
                return List.of(new Candidate(new Identity(Source.DOUBAN, MediaType.MOVIE, "7"), query.title(), query.year(), ""));
            }
            public DetailMetadata detail(Resource resource, Identity identity, String language) { return data("Text"); }
            public List<String> photos(Resource resource, Identity identity, String language) {
                requests[0]++;
                entered.countDown();
                try { release.await(); } catch (InterruptedException e) {
                    interrupted.countDown(); Thread.currentThread().interrupt();
                }
                return List.of("https://images.example/late.jpg");
            }
        };
        var repo = new MetadataRepository(List.of(provider), new MetadataRepository.Bindings() {
            public Identity get(Resource resource) { return null; }
            public void put(Resource resource, Identity identity) {}
            public void clear(Resource resource) {}
        }, source -> true, Clock.systemUTC());
        Queue jobs = new Queue(), delivery = new Queue();
        List<List<String>> photos = new ArrayList<>();
        var engine = new DetailMetadataSession.Engine(repo, jobs, delivery, resource -> resource,
                () -> true, () -> 0L, renders::add, photos::add);
        engine.bind(ONE, QUERY, data("Raw"), null);
        jobs.next(); delivery.drain();
        assertEquals("Text", last().title());
        Thread worker = new Thread(jobs.tasks.remove(0), "gallery-cancel-fixture");
        worker.start();
        try {
            assertTrue(entered.await(2, java.util.concurrent.TimeUnit.SECONDS));
            engine.invalidate();
            assertTrue(interrupted.await(2, java.util.concurrent.TimeUnit.SECONDS));
        } finally { release.countDown(); worker.join(2000); }
        delivery.drain();
        assertTrue(photos.stream().allMatch(List::isEmpty));
        repo.resolvePhotos(ONE, QUERY, null);
        assertEquals("Interrupted photo response must not be cached", 2, requests[0]);
        engine.reset(); delivery.drain();
        assertTrue(photos.get(photos.size() - 1).isEmpty());
    }

    private void observeContent(DetailMetadataSession.Engine engine, List<com.fongmi.android.tv.metadata.MetadataDetailContent> output) throws Exception {
        var field = DetailMetadataSession.Engine.class.getDeclaredField("renderContent");
        field.setAccessible(true);
        field.set(engine, (java.util.function.Consumer<com.fongmi.android.tv.metadata.MetadataDetailContent>) output::add);
    }

    @Test public void inlineContentUsesSameResourceAndPolicyGuardAndClearsOnReset() throws Exception {
        var content = new ArrayList<com.fongmi.android.tv.metadata.MetadataDetailContent>();
        observeContent(session, content);
        session.bind(ONE, QUERY, data("Raw"), null);
        work.next(); ui.drain();
        assertEquals(List.of(com.fongmi.android.tv.metadata.MetadataDetailContent.EMPTY), content);
        work.next();
        config = "changed";
        ui.drain();
        assertEquals("Wrong resource cannot receive inline content", 1, content.size());
        session.reset(); ui.drain();
        assertEquals(com.fongmi.android.tv.metadata.MetadataDetailContent.EMPTY, content.get(content.size() - 1));
    }

    @Test public void inlineContentRejectsQueuedPinAndRevisionChanges() throws Exception {
        var content = new ArrayList<com.fongmi.android.tv.metadata.MetadataDetailContent>();
        var revision = new java.util.concurrent.atomic.AtomicLong();
        var engine = new DetailMetadataSession.Engine(repository, work, ui, r -> r, () -> enabled, revision::get, renders::add);
        observeContent(engine, content);
        engine.bind(ONE, QUERY, data("Raw"), null); work.next(); ui.drain(); work.next();
        repository.pin(ONE, new Identity(Source.DOUBAN, MediaType.MOVIE, "99")); ui.drain();
        assertEquals(1, content.size());
        engine.refresh(); work.next(); ui.drain(); work.next();
        revision.incrementAndGet(); ui.drain();
        assertEquals("Only clears; stale content stays rejected", 2, content.size());
        enabled = false; engine.refresh(); ui.drain();
        assertTrue(content.stream().allMatch(c -> c.equals(com.fongmi.android.tv.metadata.MetadataDetailContent.EMPTY)));
        assertTrue(work.tasks.isEmpty());
    }

    @Test public void oldTwoCallbackEngineDoesNotScheduleUnobservedGalleryFetches() {
        session.bind(ONE, QUERY, data("Raw"), null);
        work.next(); ui.drain();
        assertTrue("Legacy consumers should not queue hidden photo work", work.tasks.isEmpty());
    }

    @Test public void matchButtonsKeepDpadFocusWithoutConsumingFirstTouch() {
        android.content.Context app = org.robolectric.RuntimeEnvironment.getApplication();
        com.github.catvod.Init.set(app);
        android.content.Context themed = new android.view.ContextThemeWrapper(app, com.fongmi.android.tv.R.style.Theme_WebHTV_Dialog);
        android.view.View root = android.view.LayoutInflater.from(themed)
                .inflate(com.fongmi.android.tv.R.layout.dialog_metadata_match, null);
        for (int id : new int[]{com.fongmi.android.tv.R.id.sourceTmdb, com.fongmi.android.tv.R.id.sourceDouban,
                com.fongmi.android.tv.R.id.sourceBangumi, com.fongmi.android.tv.R.id.querySearch,
                com.fongmi.android.tv.R.id.reset, com.fongmi.android.tv.R.id.cancel}) {
            android.view.View action = root.findViewById(id);
            assertTrue("D-pad navigation must remain available", action.isFocusable());
            assertFalse("First touch must click rather than only acquire focus: " + id, action.isFocusableInTouchMode());
        }
    }

    @Test public void matchActionsRemainFullyWithinPhoneAndTvBounds() {
        android.content.Context app = org.robolectric.RuntimeEnvironment.getApplication();
        com.github.catvod.Init.set(app);
        android.content.Context themed = new android.view.ContextThemeWrapper(app, com.fongmi.android.tv.R.style.Theme_WebHTV_Dialog);
        android.view.ViewGroup root = (android.view.ViewGroup) android.view.LayoutInflater.from(themed)
                .inflate(com.fongmi.android.tv.R.layout.dialog_metadata_match, null);
        for (int[] viewport : new int[][]{{640, 320}, {360, 640}, {960, 500}, {640, 200}, {640, 320}}) {
            for (int id : new int[]{com.fongmi.android.tv.R.id.sourceTmdb, com.fongmi.android.tv.R.id.sourceDouban, com.fongmi.android.tv.R.id.sourceBangumi}) {
                ((android.widget.TextView) root.findViewById(id)).setText("Source · Ready");
            }
            ((android.widget.TextView) root.findViewById(com.fongmi.android.tv.R.id.status)).setText("1 result");
            float density = app.getResources().getDisplayMetrics().density;
            int width = Math.round(viewport[0] * density), height = Math.round(viewport[1] * density);
            root.measure(android.view.View.MeasureSpec.makeMeasureSpec(width, android.view.View.MeasureSpec.EXACTLY),
                    android.view.View.MeasureSpec.makeMeasureSpec(height, android.view.View.MeasureSpec.EXACTLY));
            root.layout(0, 0, width, height);
            for (int id : new int[]{com.fongmi.android.tv.R.id.reset, com.fongmi.android.tv.R.id.cancel}) {
                android.view.View action = root.findViewById(id);
                android.graphics.Rect bounds = new android.graphics.Rect(0, 0, action.getWidth(), action.getHeight());
                root.offsetDescendantRectToMyCoords(action, bounds);
                assertTrue("Action clipped at " + viewport[0] + "x" + viewport[1] + ": " + bounds,
                        bounds.top >= 0 && bounds.bottom <= height && bounds.left >= 0 && bounds.right <= width);
                assertTrue("48dp touch target", action.getHeight() >= Math.round(48 * density));
            }
        }
    }
    @Test public void personScopeSuspendsQueuedInlineLoadAndNativeRebindUntilDismiss() throws Exception {
        var content = new ArrayList<com.fongmi.android.tv.metadata.MetadataDetailContent>();
        observeContent(session, content);
        session.bind(ONE, QUERY, data("Raw"), null);
        work.next(); ui.drain();
        assertFalse(work.tasks.isEmpty());
        session.suspendPeopleContent();
        work.drain(); ui.drain();
        assertEquals(1, content.size());
        session.updateTmdb(data("Native later"));
        work.drain(); ui.drain();
        assertTrue("Native rebind cannot queue people while dialog owns scope", work.tasks.isEmpty());
        assertEquals(2, content.size());
        session.resumePeopleContent();
        work.drain(); ui.drain();
        assertFalse("Dismiss resumes content work", work.tasks.isEmpty());
        work.drain(); ui.drain();
        assertEquals(4, content.size());
    }

    @Test public void cancelledRunningInlineWorkDrainsBeforePersonScopeAcquisition() throws Exception {
        var pool = java.util.concurrent.Executors.newFixedThreadPool(2);
        var started = new java.util.concurrent.CountDownLatch(1);
        var release = new java.util.concurrent.CountDownLatch(1);
        var person = new java.util.concurrent.CountDownLatch(1);
        var order = new java.util.concurrent.CopyOnWriteArrayList<String>();
        try {
            var engine = new DetailMetadataSession.Engine(repository, pool, Runnable::run, requested -> ONE, () -> true, ignored -> {});
            var field = DetailMetadataSession.Engine.class.getDeclaredField("peopleWorker");
            field.setAccessible(true);
            Executor serial = (Executor) field.get(engine);
            var running = new java.util.concurrent.FutureTask<Void>(() -> {
                started.countDown();
                boolean done = false;
                while (!done) try { done = release.await(5, java.util.concurrent.TimeUnit.SECONDS); } catch (InterruptedException ignored) {}
                order.add("inline-cleanup");
                return null;
            });
            serial.execute(running);
            assertTrue(started.await(5, java.util.concurrent.TimeUnit.SECONDS));
            running.cancel(true);
            engine.suspendPeopleContent();
            serial.execute(() -> { order.add("person-scope"); person.countDown(); });
            assertEquals(1, person.getCount());
            release.countDown();
            assertTrue(person.await(5, java.util.concurrent.TimeUnit.SECONDS));
            assertEquals(List.of("inline-cleanup", "person-scope"), order);
        } finally { release.countDown(); pool.shutdownNow(); }
    }

    private DetailMetadata last() { return renders.get(renders.size() - 1); }
    private static DetailMetadata data(String title) { return new DetailMetadata(title, "", "", "", 0, "", "", "", "", null); }
    private static class Queue implements Executor {
        final List<Runnable> tasks = new ArrayList<>();
        public void execute(Runnable task) { tasks.add(task); }
        void next() { tasks.remove(0).run(); }
        void drain() { while (!tasks.isEmpty()) next(); }
    }
}
