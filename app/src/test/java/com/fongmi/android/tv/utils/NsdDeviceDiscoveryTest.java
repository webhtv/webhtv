package com.fongmi.android.tv.utils;

import org.junit.Test;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.Executor;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Supplier;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertSame;

public class NsdDeviceDiscoveryTest {

    @Test
    public void capturesLocalNetworkSecurityExceptionWithoutThrowing() {
        SecurityException error = new SecurityException("Missing local network permission");

        RuntimeException captured = NsdDeviceDiscovery.captureFailure(() -> {
            throw error;
        });

        assertSame(error, captured);
    }

    @Test
    public void successfulOperationHasNoFailure() {
        assertNull(NsdDeviceDiscovery.captureFailure(() -> {
        }));
    }

    @Test
    public void defersLookupAndCoalescesUntilMainReceivesTheResult() {
        var f = new Fixture();
        f.request();
        f.request();
        assertEquals(0, f.lookups.get());
        assertEquals(1, f.worker.size());
        f.worker.remove().run();
        f.request();
        assertEquals(1, f.lookups.get());
        assertEquals(0, f.worker.size());
        assertEquals(List.of(), f.ready);
        f.main.remove().run();
        assertEquals(List.of("manager-1"), f.ready);
    }

    @Test
    public void cancellingBeforeWorkerStartsAvoidsLookupAndLetsNextAttemptProceed() {
        var f = new Fixture();
        f.request();
        f.cancel();
        f.request();
        f.worker.remove().run();
        assertEquals(0, f.lookups.get());
        assertEquals(0, f.main.size());
        f.worker.remove().run();
        f.main.remove().run();
        assertEquals(List.of("manager-1"), f.ready);
    }

    @Test
    public void cancellingBeforeDeliveryDoesNotRegisterOrClearTheNewAttempt() {
        var f = new Fixture();
        f.request();
        f.worker.remove().run();
        f.cancel();
        f.request();
        f.main.remove().run();
        f.request();
        assertEquals(List.of(), f.ready);
        assertEquals(1, f.worker.size());
        f.worker.remove().run();
        f.main.remove().run();
        assertEquals(List.of("manager-2"), f.ready);
    }

    @Test
    public void lookupFailureDoesNotRegisterAndAllowsRetry() {
        var f = new Fixture();
        var error = new SecurityException("NSD not available");
        f.lookupFailure = error;
        f.request();
        f.worker.remove().run();
        assertEquals(List.of(), f.failures);
        f.main.remove().run();
        assertEquals(List.of(error), f.failures);
        assertEquals(List.of(), f.ready);
        f.lookupFailure = null;
        f.request();
        f.worker.remove().run();
        f.main.remove().run();
        assertEquals(List.of("manager-2"), f.ready);
    }

    @Test
    public void executorRejectionDoesNotLeaveAnUnfulfillablePendingRequest() {
        var f = new Fixture();
        var error = new RejectedExecutionException("executor unavailable");
        f.scheduleFailure = error;
        f.request();
        assertEquals(List.of(error), f.failures);
        assertEquals(0, f.lookups.get());
        f.scheduleFailure = null;
        f.request();
        f.worker.remove().run();
        f.main.remove().run();
        assertEquals(List.of("manager-1"), f.ready);
    }

    private static final class Fixture {
        final ArrayDeque<Runnable> worker = new ArrayDeque<>();
        final ArrayDeque<Runnable> main = new ArrayDeque<>();
        final List<String> ready = new ArrayList<>();
        final List<RuntimeException> failures = new ArrayList<>();
        final AtomicInteger lookups = new AtomicInteger();
        RuntimeException lookupFailure;
        RuntimeException scheduleFailure;
        final NsdDeviceDiscovery.RegistrationPreparation<String> preparation;

        Fixture() {
            Executor dispatch = operation -> {
                if (scheduleFailure != null) throw scheduleFailure;
                worker.add(operation);
            };
            Executor deliver = main::add;
            Supplier<String> lookup = () -> {
                int attempt = lookups.incrementAndGet();
                if (lookupFailure != null) throw lookupFailure;
                return "manager-" + attempt;
            };
            preparation = new NsdDeviceDiscovery.RegistrationPreparation<>(dispatch, deliver, lookup, failures::add);
        }

        void request() {
            preparation.request(ready::add);
        }

        void cancel() {
            preparation.cancel();
        }
    }
}
