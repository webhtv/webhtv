package com.fongmi.android.tv.ui.helper;

import com.fongmi.android.tv.metadata.DetailMetadata.Query;
import com.fongmi.android.tv.metadata.DetailMetadata.Resource;
import com.fongmi.android.tv.metadata.DetailMetadata.Source;
import com.fongmi.android.tv.metadata.MetadataPeople.Credit;
import com.fongmi.android.tv.metadata.MetadataPeople.Person;
import com.fongmi.android.tv.metadata.MetadataPeople.Photos;
import com.fongmi.android.tv.metadata.MetadataPeople.Ref;
import com.fongmi.android.tv.metadata.MetadataPeople.Scope;
import com.fongmi.android.tv.metadata.MetadataPeople.Works;
import java.util.List;
import java.util.concurrent.Callable;
import java.util.concurrent.Executor;
import java.util.concurrent.FutureTask;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;
import java.util.function.LongSupplier;
import java.util.function.Predicate;
import java.util.function.Supplier;

/** Owns one source-qualified person scope for the lifetime of the page. */
public final class MetadataPersonPageLoader {
    public interface Backend {
        Scope resolve(Resource resource, Source source, Query query) throws Exception;
        List<Credit> people(Scope scope, String language) throws Exception;
        Person person(Scope scope, Ref ref, String language) throws Exception;
        Photos photos(Scope scope, Ref ref, String language) throws Exception;
        Works works(Scope scope, Ref ref, String language) throws Exception;
        boolean current(Scope scope);
        void invalidate(Scope scope);
    }

    public enum State { READY, UNAVAILABLE, UNSUPPORTED, ERROR, NO_MATCH }
    public record Result(Person person, Photos photos, Works works, State personState, State photosState, State worksState) {}
    private record Endpoint<T>(T value, State state) {}

    private final Backend backend;
    private final Resource resource;
    private final Query query;
    private final Ref ref;
    private final Supplier<Resource> currentResource;
    private final LongSupplier policyRevision;
    private final Predicate<Source> sourceEnabled;
    private final Executor worker;
    private final Executor ui;
    private final Consumer<Result> render;
    private Scope scope;
    private FutureTask<Void> task;
    private long generation;
    private long revision;
    private boolean active;

    public MetadataPersonPageLoader(Backend backend, Resource resource, Query query, Ref ref,
                                    Supplier<Resource> currentResource, LongSupplier policyRevision,
                                    Predicate<Source> sourceEnabled, Executor worker, Executor ui, Consumer<Result> render) {
        this.backend = backend; this.resource = resource; this.query = query; this.ref = ref;
        this.currentResource = currentResource; this.policyRevision = policyRevision;
        this.sourceEnabled = sourceEnabled; this.worker = worker; this.ui = ui; this.render = render;
    }

    public synchronized void start() {
        if (active) return;
        active = true;
        revision = policyRevision.getAsLong();
        long request = ++generation;
        task = new FutureTask<>(() -> { load(request); return null; });
        worker.execute(task);
    }

    public void stop() {
        Scope release;
        synchronized (this) {
            if (!active && scope == null) return;
            active = false;
            ++generation;
            if (task != null) task.cancel(true);
            task = null;
            release = scope;
            scope = null;
        }
        backend.invalidate(release);
    }

    public boolean current() {
        Scope value;
        long expected;
        synchronized (this) { value = scope; expected = revision; }
        return value != null && valid(value, expected);
    }

    public BooleanSupplier navigationGuard() {
        Scope value;
        long expectedGeneration;
        long expectedRevision;
        synchronized (this) { value = scope; expectedGeneration = generation; expectedRevision = revision; }
        return () -> {
            synchronized (this) { if (!active || generation != expectedGeneration || scope != value) return false; }
            return value != null && valid(value, expectedRevision);
        };
    }

    private void load(long request) {
        Scope acquired = null;
        try {
            if (!requested(request)) return;
            acquired = backend.resolve(resource, ref.source(), query);
            if (acquired == null) { post(request, failed(State.NO_MATCH)); return; }
            synchronized (this) {
                if (!requestedLocked(request)) { backend.invalidate(acquired); return; }
                scope = acquired;
            }
            if (!valid(acquired, revision)) { post(request, failed(State.NO_MATCH)); return; }
            List<Credit> credits = backend.people(acquired, query.language());
            if (!valid(acquired, revision) || credits == null || credits.stream().noneMatch(value -> value.ref().equals(ref))) {
                post(request, failed(State.NO_MATCH)); return;
            }
            Scope owned = acquired;
            Endpoint<Person> person = endpoint(() -> backend.person(owned, ref, query.language()));
            Endpoint<Photos> photos = new Endpoint<>(null, State.UNAVAILABLE);
            Endpoint<Works> works = new Endpoint<>(null, State.UNAVAILABLE);
            if (person.value() != null && valid(owned, revision)) {
                photos = endpoint(() -> backend.photos(owned, ref, query.language()));
                if (valid(owned, revision)) works = endpoint(() -> backend.works(owned, ref, query.language()));
            }
            post(request, new Result(person.value(), photos.value(), works.value(), person.state(), photos.state(), works.state()));
        } catch (Exception failure) {
            post(request, failed(State.ERROR));
        }
    }

    private static Result failed(State state) { return new Result(null, null, null, state, State.UNAVAILABLE, State.UNAVAILABLE); }

    private static <T> Endpoint<T> endpoint(Callable<T> call) {
        try {
            T value = call.call();
            return new Endpoint<>(value, value == null ? State.UNAVAILABLE : State.READY);
        } catch (UnsupportedOperationException unsupported) {
            return new Endpoint<>(null, State.UNSUPPORTED);
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            return new Endpoint<>(null, State.UNAVAILABLE);
        } catch (Exception failure) {
            return new Endpoint<>(null, State.ERROR);
        }
    }

    private void post(long request, Result result) {
        ui.execute(() -> {
            Scope value;
            long expected;
            synchronized (this) {
                if (!requestedLocked(request)) return;
                value = scope;
                expected = revision;
            }
            if (value == null || valid(value, expected)) render.accept(result);
        });
    }

    private synchronized boolean requested(long request) { return requestedLocked(request); }
    private boolean requestedLocked(long request) {
        return active && request == generation && !Thread.currentThread().isInterrupted()
                && revision == policyRevision.getAsLong() && resource.equals(currentResource.get())
                && sourceEnabled.test(ref.source());
    }

    private boolean valid(Scope value, long expected) {
        synchronized (this) { if (!active || scope != value) return false; }
        return expected == policyRevision.getAsLong() && resource.equals(currentResource.get())
                && sourceEnabled.test(ref.source()) && backend.current(value);
    }
}
