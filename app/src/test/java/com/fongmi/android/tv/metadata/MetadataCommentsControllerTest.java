package com.fongmi.android.tv.metadata;

import android.app.Application;

import com.fongmi.android.tv.metadata.DetailMetadata.*;
import com.fongmi.android.tv.metadata.MetadataComments.Entry;
import com.fongmi.android.tv.metadata.MetadataComments.Kind;
import com.fongmi.android.tv.metadata.MetadataComments.Page;
import com.fongmi.android.tv.metadata.MetadataCommentsState.Status;

import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;
import org.robolectric.annotation.ConscryptMode;

import java.time.Clock;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.Executor;

import static org.junit.Assert.*;

@RunWith(RobolectricTestRunner.class)
@ConscryptMode(ConscryptMode.Mode.OFF)
@Config(sdk = 28, application = Application.class)
public class MetadataCommentsControllerTest {
    private static final Resource ONE = new Resource("config", "site", "one");
    private static final Resource TWO = new Resource("config", "site", "two");
    private static final Query QUERY = new Query("Fixture", 2024, MediaType.MOVIE, "zh-CN");
    private static final Identity PIN = new Identity(Source.DOUBAN, MediaType.MOVIE, "301");

    @Test public void tabsAdvanceIndependentRawOffsetsAndDeduplicateRequestsAndEntries() {
        Fixture f = new Fixture();
        f.pages = (resource, kind, offset) -> {
            String first = kind == Kind.SHORT ? "short-one" : "review-one";
            String second = kind == Kind.SHORT ? "short-two" : "review-two";
            if (kind == Kind.REVIEW) return page(kind, 3, offset, 1, entry(kind, offset == 0 ? first : second));
            return page(kind, 5, offset, 2, entry(kind, first), entry(kind, offset == 0 ? first : second));
        };
        f.bind(ONE);
        f.controller.request(Kind.SHORT);
        f.controller.request(Kind.SHORT);
        f.drain();
        assertEquals(List.of(new Request(ONE, Kind.SHORT, 0)), f.requests);
        assertEquals(Status.IDLE, f.controller.state().reviews().status());
        assertEquals(1, f.controller.state().shortComments().entries().size());

        f.controller.select(Kind.REVIEW);
        f.controller.request(Kind.REVIEW);
        f.drain();
        f.controller.request(Kind.SHORT);
        f.controller.request(Kind.SHORT);
        f.drain();
        f.controller.request(Kind.REVIEW);
        f.controller.request(Kind.REVIEW);
        f.drain();

        assertEquals(List.of(new Request(ONE, Kind.SHORT, 0), new Request(ONE, Kind.REVIEW, 0),
                new Request(ONE, Kind.SHORT, 2), new Request(ONE, Kind.REVIEW, 1)), f.requests);
        for (Kind kind : Kind.values()) {
            assertEquals(2, f.controller.state().tab(kind).entries().size());
            assertEquals(Status.READY, f.controller.state().tab(kind).status());
            assertTrue(f.controller.state().tab(kind).hasMore());
        }
    }

    @Test public void failedPagePreservesEntriesAndRetriesTheOriginalOffset() {
        Fixture f = new Fixture();
        f.pages = (resource, kind, offset) -> {
            if (offset == 2 && f.requests.size() == 2) throw new IllegalStateException("offline fixture failure");
            return page(kind, 4, offset, 2, entry(kind, offset == 0 ? "first" : "second"));
        };
        f.bind(ONE);
        f.drain();
        f.controller.request(Kind.SHORT);
        f.drain();
        assertEquals(Status.ERROR, f.controller.state().shortComments().status());
        assertTrue(f.controller.state().shortComments().canRetry());
        assertEquals(List.of(entry(Kind.SHORT, "first")), f.controller.state().shortComments().entries());
        assertTrue(f.controller.state().shortComments().hasMore());

        f.controller.request(Kind.SHORT);
        f.drain();
        assertEquals(List.of(new Request(ONE, Kind.SHORT, 0), new Request(ONE, Kind.SHORT, 2),
                new Request(ONE, Kind.SHORT, 2)), f.requests);
        assertEquals(Status.READY, f.controller.state().shortComments().status());
        assertEquals(List.of(entry(Kind.SHORT, "first"), entry(Kind.SHORT, "second")),
                f.controller.state().shortComments().entries());
        assertFalse(f.controller.state().shortComments().hasMore());
        f.controller.request(Kind.SHORT);
        f.drain();
        assertEquals("exhausted page is not requested twice", 3, f.requests.size());
    }

    @Test public void initialNetworkFailuresDoNotProbeReviews() {
        Fixture f = new Fixture();
        f.pages = (resource, kind, offset) -> {
            if (resource.equals(ONE)) throw new java.io.IOException("offline");
            throw new com.fongmi.android.tv.service.PersonalRecommendationService.DoubanRateLimitException();
        };
        f.bind(ONE);
        f.drain();
        assertEquals(Status.ERROR, f.controller.state().shortComments().status());
        assertEquals(Status.IDLE, f.controller.state().reviews().status());
        f.bind(TWO);
        f.drain();
        assertEquals(Status.RATE_LIMITED, f.controller.state().shortComments().status());
        assertEquals(Status.IDLE, f.controller.state().reviews().status());
        assertEquals(List.of(new Request(ONE, Kind.SHORT, 0), new Request(TWO, Kind.SHORT, 0)), f.requests);
    }

    @Test public void unmatchedIdentityDoesNotProbeReviews() {
        Fixture f = new Fixture();
        f.start(ONE);
        f.drain();
        assertEquals(Status.NO_MATCH, f.controller.state().shortComments().status());
        assertEquals(Status.NO_MATCH, f.controller.state().reviews().status());
        assertTrue(f.requests.isEmpty());
        assertEquals(1, f.renders.stream().filter(state -> state.reviews().status() == Status.NO_MATCH).count());
    }

    @Test public void positiveTotalWithoutRawRowsIsRetryableNotEmpty() {
        Fixture f = new Fixture();
        f.pages = (resource, kind, offset) -> f.requests.size() == 1
                ? page(kind, 2, offset, 0) : page(kind, 2, offset, 2, entry(kind, "recovered"));
        f.bind(ONE);
        f.drain();
        assertEquals(Status.ERROR, f.controller.state().shortComments().status());
        assertTrue(f.controller.state().shortComments().canRetry());
        assertEquals(Status.IDLE, f.controller.state().reviews().status());
        f.controller.request(Kind.SHORT);
        f.drain();
        assertEquals(List.of(new Request(ONE, Kind.SHORT, 0), new Request(ONE, Kind.SHORT, 0)), f.requests);
        assertEquals(Status.READY, f.controller.state().shortComments().status());
    }

    @Test public void emptyShortCommentsProbeTheFirstReviewPageAutomatically() {
        Fixture f = new Fixture();
        f.pages = (resource, kind, offset) -> kind == Kind.SHORT ? page(kind, 0, offset, 0)
                : page(kind, 3, offset, 1, entry(kind, "review-only"));
        f.bind(ONE);
        assertEquals(Status.IDLE, f.controller.state().reviews().status());
        assertEquals(1, f.work.size());
        f.work.runAll();
        f.ui.runAll();
        assertEquals(Status.LOADING, f.controller.state().reviews().status());
        f.drain();
        assertEquals(List.of(new Request(ONE, Kind.SHORT, 0), new Request(ONE, Kind.REVIEW, 0)), f.requests);
        assertEquals(Status.EMPTY, f.controller.state().shortComments().status());
        assertEquals(Status.READY, f.controller.state().reviews().status());
        assertEquals("review-only", f.controller.state().reviews().entries().get(0).text());
    }

    @Test public void filteredShortPageIsNotEmptyAndAdvancesByRawCount() {
        Fixture f = new Fixture();
        f.pages = (resource, kind, offset) -> kind == Kind.REVIEW ? page(kind, 0, offset, 0)
                : offset == 0 ? page(kind, 4, offset, 2) : page(kind, 4, offset, 2, entry(kind, "safe"));
        f.bind(ONE);
        f.drain();
        assertEquals(List.of(new Request(ONE, Kind.SHORT, 0), new Request(ONE, Kind.REVIEW, 0)), f.requests);
        assertEquals(Status.FILTERED, f.controller.state().shortComments().status());
        assertTrue(f.controller.state().shortComments().hasMore());
        f.controller.request(Kind.SHORT);
        f.drain();
        assertEquals(new Request(ONE, Kind.SHORT, 2), f.requests.get(f.requests.size() - 1));
        assertEquals(Status.READY, f.controller.state().shortComments().status());
    }

    @Test public void rebindDropsAnAlreadyQueuedPreviousResourcePage() {
        Fixture f = new Fixture();
        f.pages = (resource, kind, offset) -> page(kind, 1, offset, 1, entry(kind, resource.vodId()));
        f.bind(ONE);
        f.work.runAll();
        assertFalse(f.ui.isEmpty());
        f.bind(TWO);
        f.drain();
        assertEquals(List.of(entry(Kind.SHORT, "two")), f.controller.state().shortComments().entries());
        assertTrue(f.renders.stream().flatMap(state -> state.shortComments().entries().stream())
                .noneMatch(entry -> entry.text().equals("one")));
    }

    @Test public void policyChangeDropsAnAlreadyQueuedPageAndRebindCanRecover() {
        Fixture f = new Fixture();
        f.pages = (resource, kind, offset) -> page(kind, 1, offset, 1, entry(kind, "policy-" + f.revision));
        f.bind(ONE);
        f.work.runAll();
        int rendered = f.renders.size();
        f.revision++;
        f.ui.runAll();
        assertFalse(f.controller.isCurrent());
        assertEquals(rendered + 1, f.renders.size());
        assertFalse(f.controller.state().available());
        assertTrue(f.controller.state().shortComments().entries().isEmpty());
        f.bind(ONE);
        f.drain();
        assertEquals(List.of(entry(Kind.SHORT, "policy-1")), f.controller.state().shortComments().entries());
    }

    @Test public void closeDropsQueuedPagesAndDetachesRenderer() {
        Fixture f = new Fixture();
        f.bind(ONE);
        f.work.runAll();
        f.controller.close();
        int rendered = f.renders.size();
        f.drain();
        assertEquals(rendered, f.renders.size());
        assertFalse(f.controller.state().available());
    }

    private static Entry entry(Kind kind, String text) {
        return new Entry(Source.DOUBAN, kind, text, text, text, "Fixture author", 4, 5,
                "2026-08-20", 0, 0, "https://movie.douban.com/subject/301/");
    }

    private static Page page(Kind kind, int total, int offset, int rawCount, Entry... entries) {
        return new Page(kind, List.of(entries), total, offset, rawCount);
    }

    private record Request(Resource resource, Kind kind, int offset) {}
    private interface Pages { Page get(Resource resource, Kind kind, int offset) throws Exception; }

    private static final class Fixture {
        final Queue work = new Queue(), ui = new Queue();
        final List<Request> requests = new ArrayList<>();
        final List<MetadataCommentsState> renders = new ArrayList<>();
        final Map<Resource, Identity> pins = new HashMap<>();
        Pages pages = (resource, kind, offset) -> page(kind, 1, offset, 1, entry(kind, "fixture"));
        long revision;
        final MetadataRepository repository = new MetadataRepository(List.of(new MetadataProvider() {
            @Override public Source source() { return Source.DOUBAN; }
            @Override public Availability availability(Resource resource) { return Availability.AVAILABLE; }
            @Override public List<Candidate> search(Resource resource, Query query) { return List.of(); }
            @Override public DetailMetadata detail(Resource resource, Identity identity, String language) { return DetailMetadata.EMPTY; }
            @Override public Page comments(Resource resource, Identity identity, Kind kind, int offset, String language) throws Exception {
                assertEquals(PIN, identity);
                requests.add(new Request(resource, kind, offset));
                return pages.get(resource, kind, offset);
            }
        }), new MetadataRepository.Bindings() {
            @Override public Identity get(Resource resource) { return pins.get(resource); }
            @Override public void put(Resource resource, Identity identity) { pins.put(resource, identity); }
            @Override public void clear(Resource resource) { pins.remove(resource); }
        }, source -> true, Clock.systemUTC(), MetadataFieldRules::defaults, () -> revision);
        MetadataCommentsController controller;
        Resource active;

        void bind(Resource resource) {
            assertTrue(repository.pin(resource, PIN));
            start(resource);
        }

        void start(Resource resource) {
            active = resource;
            if (controller != null) controller.close();
            controller = new MetadataCommentsController(repository, resource, QUERY, work, ui,
                    () -> resource.equals(active), () -> revision);
            controller.observe(renders::add);
            controller.select(Kind.SHORT);
        }

        void drain() {
            while (!work.isEmpty() || !ui.isEmpty()) {
                work.runAll();
                ui.runAll();
            }
        }
    }

    private static final class Queue extends ArrayDeque<Runnable> implements Executor {
        @Override public void execute(Runnable task) { add(task); }
        void runAll() { while (!isEmpty()) removeFirst().run(); }
    }
}
