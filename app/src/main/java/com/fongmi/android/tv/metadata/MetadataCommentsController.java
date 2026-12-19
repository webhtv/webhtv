package com.fongmi.android.tv.metadata;

import com.fongmi.android.tv.metadata.DetailMetadata.Identity;
import com.fongmi.android.tv.metadata.DetailMetadata.Query;
import com.fongmi.android.tv.metadata.DetailMetadata.Resource;
import com.fongmi.android.tv.metadata.MetadataComments.Entry;
import com.fongmi.android.tv.metadata.MetadataComments.Kind;
import com.fongmi.android.tv.metadata.MetadataComments.Page;
import com.fongmi.android.tv.metadata.MetadataCommentsState.Status;
import com.fongmi.android.tv.metadata.MetadataCommentsState.Tab;
import com.fongmi.android.tv.service.PersonalRecommendationService.DoubanRateLimitException;

import java.util.ArrayList;
import java.util.EnumMap;
import java.util.List;
import java.util.Objects;
import java.util.concurrent.Executor;
import java.util.concurrent.FutureTask;
import java.util.concurrent.RejectedExecutionException;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;
import java.util.function.LongSupplier;

/** One bound detail's shared comment pages. State and actions are confined to the UI thread. */
public final class MetadataCommentsController {
    private final MetadataRepository repository;
    private final Resource resource;
    private final Query query;
    private final Executor worker, ui;
    private final BooleanSupplier currentResource;
    private final LongSupplier revision;
    private final long boundRevision;
    private volatile Identity pin;
    private final boolean available;
    private final EnumMap<Kind, Slot> slots = new EnumMap<>(Kind.class);
    private final List<Consumer<MetadataCommentsState>> observers = new ArrayList<>();
    private FutureTask<Void> pending;
    private Kind pendingKind;
    private volatile Identity identity;
    private boolean resolveAgain, reviewProbed, closed;
    private volatile long generation;

    public MetadataCommentsController(MetadataRepository repository, Resource resource, Query query,
                                      Executor worker, Executor ui, BooleanSupplier currentResource, LongSupplier revision) {
        this.repository = repository;
        this.resource = resource;
        this.query = query;
        this.worker = worker;
        this.ui = ui;
        this.currentResource = currentResource;
        this.revision = revision;
        boundRevision = revision.getAsLong();
        pin = repository.pinned(resource);
        available = query != null && repository.commentsAvailable(resource);
        for (Kind kind : Kind.values()) slots.put(kind, new Slot());
    }

    public boolean isCurrent() {
        return !closed && scopeCurrent();
    }

    public boolean hasCurrentIdentity() {
        return identity == null || repository.matchesCommentsIdentity(resource, query, identity);
    }

    public boolean retainAfterMatch() {
        if (closed || !available || !currentResource.getAsBoolean() || revision.getAsLong() != boundRevision) return false;
        Identity selected = repository.pinned(resource);
        if (pending != null) return isCurrent();
        if (identity == null || resolveAgain) return false;
        List<Kind> loaded = new ArrayList<>();
        for (Kind kind : Kind.values()) {
            Status status = slots.get(kind).status;
            if (status == Status.READY) loaded.add(kind);
            else if (status != Status.IDLE) return false;
        }
        if (!repository.reuseComments(resource, query, identity, loaded)) return false;
        pin = selected;
        return isCurrent();
    }

    private boolean scopeCurrent() {
        return currentResource.getAsBoolean() && revision.getAsLong() == boundRevision
                && (Objects.equals(pin, repository.pinned(resource)) || repository.commentsScopeCurrent(resource, query, pin, identity))
                && available == (query != null && repository.commentsAvailable(resource));
    }

    public MetadataCommentsState state() {
        if (closed || !available) return MetadataCommentsState.INACTIVE;
        return new MetadataCommentsState(true, snapshot(Kind.SHORT), snapshot(Kind.REVIEW));
    }

    private Tab snapshot(Kind kind) {
        Slot slot = slots.get(kind);
        return new Tab(slot.entries, pendingKind == kind ? Status.LOADING : slot.status, slot.more);
    }

    public Runnable observe(Consumer<MetadataCommentsState> observer) {
        observers.add(observer);
        observer.accept(state());
        return () -> observers.remove(observer);
    }

    public void select(Kind kind) {
        if (!checkScope() || !available) return;
        if (pendingKind != null && pendingKind != kind) cancelPending();
        if (slots.get(kind).status == Status.IDLE) request(kind);
        else publish();
    }

    public void request(Kind kind) {
        if (!checkScope() || !available || pending != null) return;
        Tab tab = snapshot(kind);
        if (tab.status() != Status.IDLE && !tab.hasMore() && !tab.canRetry()) return;
        int offset = slots.get(kind).offset;
        Identity previous = identity;
        Identity cached = resolveAgain ? null : previous;
        long expected = ++generation;
        pendingKind = kind;
        FutureTask<Void> work = new FutureTask<>(() -> {
            Identity resolved = cached;
            Page page = null;
            Exception failure = null;
            try {
                if (workerCurrent(expected) && resolved == null) {
                    resolved = repository.resolveCommentsIdentity(resource, query);
                }
                if (resolved != null && (previous == null || previous.equals(resolved)) && workerCurrent(expected)) {
                    page = repository.comments(resource, resolved, kind, offset, query.language());
                }
            } catch (Exception e) {
                failure = e;
            }
            Identity answer = resolved;
            Page result = page;
            Exception error = failure;
            ui.execute(() -> complete(expected, kind, offset, answer, result, error));
            return null;
        });
        pending = work;
        publish();
        try {
            worker.execute(work);
        } catch (RejectedExecutionException rejected) {
            complete(expected, kind, offset, cached, null, rejected);
        }
    }

    private boolean workerCurrent(long expected) {
        return expected == generation && !Thread.currentThread().isInterrupted() && scopeCurrent();
    }

    private boolean checkScope() {
        if (isCurrent()) return true;
        close();
        return false;
    }

    private void complete(long expected, Kind kind, int offset, Identity answer, Page page, Exception error) {
        if (expected != generation || !checkScope()) return;
        pending = null;
        pendingKind = null;
        Slot slot = slots.get(kind);
        if (identity != null && answer != null && !identity.equals(answer)) {
            close();
            return;
        }
        if (answer != null) identity = answer;
        if (page != null && !repository.commentsScopeCurrent(resource, query, pin, answer)) page = null;
        if (error != null) {
            slot.status = error instanceof DoubanRateLimitException ? Status.RATE_LIMITED
                    : error instanceof InterruptedException ? Status.UNAVAILABLE : Status.ERROR;
        } else if (identity == null) {
            for (Slot value : slots.values()) value.status = Status.NO_MATCH;
        } else if (page == null) {
            resolveAgain = true;
            slot.status = Status.UNAVAILABLE;
        } else if (page.rawCount() == 0 && page.total() > offset) {
            slot.status = Status.ERROR;
        } else {
            resolveAgain = false;
            List<Entry> rows = new ArrayList<>(slot.entries);
            var ids = new java.util.HashSet<String>();
            for (Entry entry : rows) ids.add(entry.id());
            for (Entry entry : page.entries()) if (ids.add(entry.id())) rows.add(entry);
            slot.more = page.hasMore() && (rows.size() > slot.entries.size() || page.entries().isEmpty());
            slot.entries = List.copyOf(rows);
            slot.offset = page.nextOffset();
            slot.status = !rows.isEmpty() ? Status.READY : page.total() == 0 && page.rawCount() == 0 && offset == 0
                    ? Status.EMPTY : Status.FILTERED;
            if (kind == Kind.SHORT && offset == 0 && rows.isEmpty() && !reviewProbed
                    && slots.get(Kind.REVIEW).status == Status.IDLE) {
                reviewProbed = true;
                request(Kind.REVIEW);
                return;
            }
        }
        publish();
    }

    private void cancelPending() {
        ++generation;
        if (pending != null) pending.cancel(true);
        pending = null;
        pendingKind = null;
    }

    public void close() {
        if (closed) return;
        closed = true;
        cancelPending();
        publish();
        observers.clear();
    }

    private void publish() {
        var snapshot = state();
        for (var observer : List.copyOf(observers)) observer.accept(snapshot);
    }

    private static final class Slot {
        List<Entry> entries = List.of();
        Status status = Status.IDLE;
        int offset;
        boolean more;
    }
}
