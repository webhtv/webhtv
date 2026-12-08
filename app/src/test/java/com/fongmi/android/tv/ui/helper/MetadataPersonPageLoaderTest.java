package com.fongmi.android.tv.ui.helper;

import com.fongmi.android.tv.metadata.DetailMetadata.*;
import com.fongmi.android.tv.metadata.MetadataPeople.*;
import org.junit.Test;
import java.util.*;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.AtomicReference;
import static org.junit.Assert.*;

public class MetadataPersonPageLoaderTest {
    private final Resource resource = new Resource("cfg", "site", "9");
    private final Query query = new Query("Title", 2023, MediaType.MOVIE, "zh-CN");
    private final Ref ref = new Ref(Source.BANGUMI, "7", EntityKind.COMPANY);
    private final AtomicLong revision = new AtomicLong();
    private final AtomicReference<Resource> current = new AtomicReference<>(resource);
    private final Queue<Runnable> worker = new ArrayDeque<>(), ui = new ArrayDeque<>();
    private final List<MetadataPersonPageLoader.Result> results = new ArrayList<>();
    private final Backend backend = new Backend();
    private final MetadataPersonPageLoader loader = new MetadataPersonPageLoader(backend, resource, query, ref,
            current::get, revision::get, source -> backend.allowed, worker::add, ui::add, results::add);
    private void drain(Queue<Runnable> queue) { while (!queue.isEmpty()) queue.remove().run(); }

    @Test public void nativeWorkIdentityAndPartialPhotosFailureNeedNoTmdbCredentials() {
        backend.failPhotos = true;
        loader.start(); drain(worker); drain(ui);
        assertFalse(results.isEmpty());
        var result = results.get(results.size()-1);
        assertEquals(ref, result.person().ref());
        assertEquals(Source.BANGUMI, result.works().items().get(0).source());
        assertEquals("2", result.works().items().get(0).nativeType());
        assertEquals("82", result.works().items().get(0).id());
        assertFalse(result.works().complete());
        assertNull(result.photos());
        assertTrue(loader.current());
    }

    @Test public void stoppedCallbacksNeverBindAndRestartAcquiresFreshScope() {
        loader.start(); drain(worker); Scope first = backend.scope;
        loader.stop(); drain(ui); assertTrue(results.isEmpty()); assertNull(backend.scope);
        loader.start(); drain(worker); drain(ui);
        assertFalse(results.isEmpty()); assertNotSame(first, backend.scope);
    }

    @Test public void policyAndResourceChangesRejectBindAndNavigation() {
        loader.start(); drain(worker); revision.incrementAndGet(); drain(ui);
        assertTrue(results.isEmpty()); assertFalse(loader.current());
        loader.stop(); loader.start(); drain(worker);
        current.set(new Resource("other-config", "site", "9")); drain(ui);
        assertTrue(results.isEmpty()); assertFalse(loader.current());
    }

    @Test public void sourceRevocationRejectsCallbacksAndUnverifiedPersonIsNotLoaded() {
        loader.start(); drain(worker); backend.allowed = false; drain(ui);
        assertTrue(results.isEmpty()); assertFalse(loader.current());
        loader.stop(); backend.allowed = true; backend.includeRef = false;
        loader.start(); drain(worker); drain(ui);
        assertEquals(1, backend.personCalls);
        assertNull(results.get(results.size()-1).person());
    }

    @Test public void nullResolutionTerminatesWithoutNavigationAuthority() {
        backend.noMatch = true;
        loader.start(); drain(worker); drain(ui);
        assertEquals(1, results.size()); assertNull(results.get(0).person()); assertFalse(loader.current());
    }

    @Test public void failedResolutionTerminatesButStoppedFailureDoesNotBind() {
        backend.failResolve = true;
        loader.start(); drain(worker); drain(ui);
        assertEquals(1, results.size()); assertFalse(loader.current());
        results.clear(); loader.stop(); loader.start(); drain(worker); loader.stop(); drain(ui);
        assertTrue(results.isEmpty());
    }

    @Test public void endpointFailuresAndUnavailableSectionsAreNotConfirmedEmpty() throws Exception {
        backend.failPhotos = true; backend.failWorks = true;
        loader.start(); drain(worker); drain(ui);
        assertEquals("ERROR", sectionState(results.get(0), "photosState"));
        assertEquals("ERROR", sectionState(results.get(0), "worksState"));
        assertNull(results.get(0).photos()); assertNull(results.get(0).works());
        loader.stop(); results.clear(); backend.failPhotos = false; backend.failWorks = false;
        backend.nullPhotos = true; backend.nullWorks = true;
        loader.start(); drain(worker); drain(ui);
        assertEquals("UNAVAILABLE", sectionState(results.get(0), "photosState"));
        assertEquals("UNAVAILABLE", sectionState(results.get(0), "worksState"));
        loader.stop(); results.clear(); backend.nullPhotos = false; backend.nullWorks = false;
        backend.unsupportedPhotos = true;
        loader.start(); drain(worker); drain(ui);
        assertEquals("UNSUPPORTED", sectionState(results.get(0), "photosState"));
        assertEquals("READY", sectionState(results.get(0), "worksState"));
        loader.stop(); results.clear(); backend.unsupportedPhotos = false;
        loader.start(); drain(worker); drain(ui);
        assertEquals("READY", sectionState(results.get(0), "photosState"));
        assertTrue(results.get(0).photos().items().isEmpty());
    }

    @Test public void oldNavigationAuthorityNeverReturnsAfterRestart() throws Exception {
        loader.start(); drain(worker); drain(ui);
        java.util.function.BooleanSupplier old;
        try { old = (java.util.function.BooleanSupplier) loader.getClass().getMethod("navigationGuard").invoke(loader); }
        catch (NoSuchMethodException missing) { throw new AssertionError("Missing immutable navigation authority", missing); }
        assertTrue(old.getAsBoolean());
        loader.stop(); assertFalse(old.getAsBoolean());
        loader.start(); drain(worker); drain(ui);
        assertTrue(loader.current()); assertFalse(old.getAsBoolean());
        var fresh = (java.util.function.BooleanSupplier) loader.getClass().getMethod("navigationGuard").invoke(loader);
        assertTrue(fresh.getAsBoolean());
    }

    private static String sectionState(Object result, String method) throws Exception {
        try { return result.getClass().getMethod(method).invoke(result).toString(); }
        catch (NoSuchMethodException missing) { throw new AssertionError("Missing explicit endpoint state: " + method, missing); }
    }

    private class Backend implements MetadataPersonPageLoader.Backend {
        Scope scope; long token; boolean noMatch, failResolve, failWorks, nullPhotos, nullWorks, unsupportedPhotos, failPhotos, allowed = true, includeRef = true; int personCalls;
        public Scope resolve(Resource r, Source s, Query q) throws Exception {
            if (failResolve) throw new Exception("resolve");
            if (noMatch) return null;
            return scope = new Scope(r, new Identity(s, MediaType.MOVIE, "11"), ++token);
        }
        public List<Credit> people(Scope s, String language) { return includeRef ? List.of(new Credit(ref,"Name","","")) : List.of(); }
        public Person person(Scope s, Ref r, String language) { personCalls++; return new Person(r,"Name","Bio",List.of(),""); }
        public Photos photos(Scope s, Ref r, String language) throws Exception { if (failPhotos) throw new Exception("photos"); if (unsupportedPhotos) throw new UnsupportedOperationException(); if (nullPhotos) return null; return new Photos(List.of(),true); }
        public Works works(Scope s, Ref r, String language) throws Exception { if (failWorks) throw new Exception("works"); if (nullWorks) return null; return new Works(List.of(new Work(r.source(),"82","2","Animation","",2023,"","Studio")),false); }
        public boolean current(Scope s) { return s != null && s == scope && allowed; }
        public void invalidate(Scope s) { if (s == scope) scope = null; }
    }
}
