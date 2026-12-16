package com.fongmi.android.tv.player.engine;

import org.junit.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.Assert.*;

public class MpvProtectedVodOwnershipTest {
    @Test
    public void pendingLeaseMovesToActiveBeforeCancelAndStartWithoutClosingIt() {
        List<String> events = new ArrayList<>();
        var ownership = new MpvPlayerEngine.VodOwnership(value -> {
            events.add("close:" + value.id());
            try { value.lease().close(); } catch (Exception e) { throw new AssertionError(e); }
        });
        AtomicInteger oldCloses = new AtomicInteger();
        AtomicInteger nextCloses = new AtomicInteger();
        var old = lease("old", oldCloses);
        var next = lease("next", nextCloses);
        ownership.active = old;
        ownership.pending = next;
        ownership.advance(next, () -> {
            assertNull(ownership.pending);
            assertSame(next, ownership.active);
            ownership.cancelPending();
            events.add("cancel");
        }, () -> {
            assertEquals(0, nextCloses.get());
            assertEquals(0, oldCloses.get());
            events.add("start");
        }, (error, release) -> fail("unexpected failure"));
        assertEquals(List.of("cancel", "start", "close:old"), events);
        assertEquals(1, oldCloses.get());
        assertEquals(0, nextCloses.get());
        ownership.clear();
        ownership.clear();
        assertEquals(1, nextCloses.get());
    }

    @Test
    public void freshLeaseDisarmsAndReleasesPreviousPendingOnlyAfterAcceptance() {
        AtomicInteger pendingCloses = new AtomicInteger();
        AtomicInteger nextCloses = new AtomicInteger();
        var ownership = ownership();
        ownership.pending = lease("stale", pendingCloses);
        var next = lease("next", nextCloses);
        ownership.advance(next, () -> assertEquals(0, pendingCloses.get()), () -> {
            assertSame(next, ownership.active);
            assertEquals(0, nextCloses.get());
        }, (error, release) -> fail("unexpected failure"));
        assertEquals(1, pendingCloses.get());
        ownership.clear();
        assertEquals(1, nextCloses.get());
    }

    @Test
    public void acceptedStartFailureDefersReleaseUntilNativeStopAndNeverReturnsUnstarted() {
        AtomicInteger oldCloses = new AtomicInteger();
        AtomicInteger nextCloses = new AtomicInteger();
        var ownership = ownership();
        ownership.active = lease("old", oldCloses);
        var next = lease("next", nextCloses);
        Runnable[] deferredRelease = new Runnable[1];
        RuntimeException failure = new IllegalStateException("start failed");
        ownership.advance(next, () -> {}, () -> { throw failure; }, (error, release) -> {
            assertSame(failure, error);
            assertEquals(0, oldCloses.get());
            assertEquals(0, nextCloses.get());
            deferredRelease[0] = release;
        });
        assertNull(ownership.active);
        ownership.clear();
        assertEquals(0, nextCloses.get());
        deferredRelease[0].run();
        deferredRelease[0].run();
        assertEquals(1, oldCloses.get());
        assertEquals(1, nextCloses.get());
    }

    @Test
    public void reentrantStopDefersReservedLeaseCloseUntilStartExits() {
        AtomicInteger nextCloses = new AtomicInteger();
        var ownership = ownership();
        var next = lease("next", nextCloses);
        Runnable[] release = new Runnable[1];
        ownership.advance(next, () -> {}, () -> {
            ownership.clear();
            assertEquals(0, nextCloses.get());
        }, (error, cleanup) -> release[0] = cleanup);
        assertNull(ownership.active);
        assertNotNull(release[0]);
        release[0].run();
        release[0].run();
        assertEquals(1, nextCloses.get());
    }

    @Test
    public void pendingIdentityRequiresSameSpecIdAndProtectedUri() throws Exception {
        var ownership = ownership();
        var spec = allocate(PlaySpec.class);
        var other = allocate(PlaySpec.class);
        ownership.pending = new MpvPlayerEngine.ProtectedVod(spec, "next", "protected", () -> {});
        assertTrue(ownership.matchesPending(spec, "next", "protected"));
        assertFalse(ownership.matchesPending(other, "next", "protected"));
        assertFalse(ownership.matchesPending(spec, "other", "protected"));
        assertFalse(ownership.matchesPending(spec, "next", "other"));
    }

    private static MpvPlayerEngine.VodOwnership ownership() {
        return new MpvPlayerEngine.VodOwnership(value -> {
            try { value.lease().close(); } catch (Exception e) { throw new AssertionError(e); }
        });
    }

    private static MpvPlayerEngine.ProtectedVod lease(String id, AtomicInteger closes) {
        return new MpvPlayerEngine.ProtectedVod(null, id, "protected:" + id, closes::incrementAndGet);
    }

    private static <T> T allocate(Class<T> type) throws Exception {
        Class<?> unsafe = Class.forName("sun.misc.Unsafe");
        var field = unsafe.getDeclaredField("theUnsafe");
        field.setAccessible(true);
        return type.cast(unsafe.getMethod("allocateInstance", Class.class).invoke(field.get(null), type));
    }
}
