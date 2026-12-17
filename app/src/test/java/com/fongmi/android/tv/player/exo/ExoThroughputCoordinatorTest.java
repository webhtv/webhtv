package com.fongmi.android.tv.player.exo;

import com.fongmi.android.tv.player.PlaybackAutoContext;
import com.fongmi.android.tv.player.PlaybackAutoContextStore;
import com.fongmi.android.tv.player.PlaybackRoute;
import com.fongmi.android.tv.player.PlaybackRouteCapabilities;
import com.fongmi.android.tv.player.PlaybackNetworkIdentityPolicy;
import com.fongmi.android.tv.player.PlaybackSystemConditionCoordinator;
import com.fongmi.android.tv.player.PlaybackThroughputHistory;

import org.junit.Test;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

public class ExoThroughputCoordinatorTest {

    @Test
    public void sessionReplacementRejectsLateSamplesAndRestoresMedia3Prior() {
        PlaybackAutoContextStore store = new PlaybackAutoContextStore();
        ExoThroughputCoordinator coordinator = new ExoThroughputCoordinator(store);
        PlaybackAutoContext.SessionToken first = beginExoSession(store, "p-coord-1", 0);
        coordinator.synchronize(4_000_000L, 0);
        ExoThroughputEstimator.Update accepted = coordinator.observe(
                first, 1_000, 1_000_000, 1_000, 8_000_000L, false, true);

        PlaybackAutoContext.SessionToken second = beginExoSession(store, "p-coord-2", 2_000);
        ExoThroughputEstimator.Snapshot reset = coordinator.synchronize(2_000_000L, 2_000);
        ExoThroughputEstimator.Update late = coordinator.observe(
                first, 3_000, 1_000_000, 1_000, 8_000_000L, false, true);

        assertTrue(accepted.accepted());
        assertEquals(second, reset.session());
        assertEquals(2_000_000L, reset.effectiveEstimateBitsPerSecond());
        assertEquals(0, reset.sampleCount());
        assertFalse(late.accepted());
        assertEquals(ExoThroughputEstimator.Reason.STALE_SESSION, late.reason());
    }

    @Test
    public void networkResetClearsWindowsWithoutInventingZeroEstimate() {
        PlaybackAutoContextStore store = new PlaybackAutoContextStore();
        ExoThroughputCoordinator coordinator = new ExoThroughputCoordinator(store);
        PlaybackAutoContext.SessionToken session = beginExoSession(store, "p-coord-3", 0);
        coordinator.synchronize(4_000_000L, 0);
        coordinator.observe(session, 1_000, 1_000_000, 1_000,
                8_000_000L, false, true);

        ExoThroughputEstimator.Snapshot reset =
                coordinator.resetForNetworkChange(1_000_000L, 2_000);

        assertEquals(1_000_000L, reset.effectiveEstimateBitsPerSecond());
        assertEquals(0, reset.sampleCount());
        assertEquals(ExoThroughputEstimator.Reason.NETWORK_RESET, reset.reason());
    }

    @Test
    public void higherNetworkPriorCannotBypassPostResetUpgradeEvidence() {
        PlaybackAutoContextStore store = new PlaybackAutoContextStore();
        ExoThroughputCoordinator coordinator = new ExoThroughputCoordinator(store);
        beginExoSession(store, "p-coord3b-1", 0);
        coordinator.synchronize(2_000_000L, 0);

        ExoThroughputEstimator.Snapshot reset =
                coordinator.resetForNetworkChange(8_000_000L, 1_000);

        assertEquals(8_000_000L, reset.rawEstimateBitsPerSecond());
        assertEquals(2_000_000L, reset.effectiveEstimateBitsPerSecond());
        assertEquals(0, reset.sampleCount());
        assertEquals(ExoThroughputEstimator.Reason.NETWORK_RESET, reset.reason());
    }

    @Test
    public void networkCallbackClearsWindowsEvenWhenMedia3PriorIsUnchanged() {
        PlaybackAutoContextStore store = new PlaybackAutoContextStore();
        PlaybackSystemConditionCoordinator conditions =
                new PlaybackSystemConditionCoordinator(store);
        ExoThroughputCoordinator coordinator = new ExoThroughputCoordinator(
                store, new ExoThroughputEstimator(), conditions);
        PlaybackAutoContext.SessionToken session = beginExoSession(
                store, "p-coord4-1", 0);
        conditions.beginSession(session);
        coordinator.synchronize(4_000_000L, 0);
        coordinator.observe(session, 1_000, 1_000_000, 1_000,
                8_000_000L, false, true);

        conditions.publish(
                session,
                PlaybackAutoContext.SystemConditionTrigger.NETWORK_CALLBACK,
                new PlaybackAutoContext.NetworkSnapshot(
                        true, true, false, false,
                        PlaybackAutoContext.NetworkTransport.WIFI,
                        PlaybackAutoContext.DataSaverState.DISABLED),
                false,
                null,
                28,
                2_000);

        ExoThroughputEstimator.Snapshot reset = coordinator.snapshot();
        assertEquals(0, reset.sampleCount());
        assertEquals(4_000_000L, reset.effectiveEstimateBitsPerSecond());
        assertEquals(ExoThroughputEstimator.Reason.NETWORK_RESET, reset.reason());
        coordinator.close();
    }

    @Test
    public void sampleCrossingNetworkGenerationIsRejectedBeforeItCanPolluteWindow() {
        PlaybackAutoContextStore store = new PlaybackAutoContextStore();
        PlaybackSystemConditionCoordinator conditions =
                new PlaybackSystemConditionCoordinator(store);
        ExoThroughputCoordinator coordinator = new ExoThroughputCoordinator(
                store, new ExoThroughputEstimator(), conditions);
        PlaybackAutoContext.SessionToken session = beginExoSession(
                store, "p-coord5-1", 0);
        conditions.beginSession(session);
        coordinator.synchronize(4_000_000L, 0);
        long sampleGeneration = coordinator.networkGeneration();

        conditions.publish(
                session,
                PlaybackAutoContext.SystemConditionTrigger.NETWORK_CALLBACK,
                new PlaybackAutoContext.NetworkSnapshot(
                        true, true, false, false,
                        PlaybackAutoContext.NetworkTransport.CELLULAR,
                        PlaybackAutoContext.DataSaverState.DISABLED),
                false,
                null,
                28,
                500);
        ExoThroughputEstimator.Update crossed = coordinator.observe(
                session,
                1_000,
                1_000_000,
                1_000,
                8_000_000L,
                false,
                true,
                sampleGeneration);
        ExoThroughputEstimator.Update fresh = coordinator.observe(
                session,
                2_000,
                1_000_000,
                1_000,
                8_000_000L,
                false,
                true,
                coordinator.networkGeneration());

        assertFalse(crossed.accepted());
        assertEquals(
                ExoThroughputEstimator.Reason.NETWORK_CHANGED_DURING_SAMPLE,
                crossed.reason());
        assertEquals(0, crossed.snapshot().sampleCount());
        assertTrue(fresh.accepted());
        assertEquals(1, fresh.snapshot().sampleCount());
        coordinator.close();
    }

    @Test
    public void networkCallbackInvalidatesInFlightSampleBeforeEstimatorInitialization() {
        PlaybackAutoContextStore store = new PlaybackAutoContextStore();
        PlaybackSystemConditionCoordinator conditions =
                new PlaybackSystemConditionCoordinator(store);
        ExoThroughputCoordinator coordinator = new ExoThroughputCoordinator(
                store, new ExoThroughputEstimator(), conditions);
        PlaybackAutoContext.SessionToken session = beginExoSession(
                store, "p-coord6-1", 0);
        conditions.beginSession(session);
        long sampleGeneration = coordinator.networkGeneration();

        conditions.publish(
                session,
                PlaybackAutoContext.SystemConditionTrigger.NETWORK_CALLBACK,
                new PlaybackAutoContext.NetworkSnapshot(
                        true, true, false, false,
                        PlaybackAutoContext.NetworkTransport.WIFI,
                        PlaybackAutoContext.DataSaverState.DISABLED),
                false,
                null,
                28,
                500);
        coordinator.synchronize(4_000_000L, 1_000);
        ExoThroughputEstimator.Update crossed = coordinator.observe(
                session,
                1_500,
                1_000_000,
                1_000,
                8_000_000L,
                false,
                true,
                sampleGeneration);

        assertFalse(crossed.accepted());
        assertEquals(
                ExoThroughputEstimator.Reason.NETWORK_CHANGED_DURING_SAMPLE,
                crossed.reason());
        assertEquals(0, coordinator.snapshot().sampleCount());
        coordinator.close();
    }

    @Test
    public void networkCallbackClearsReusableStartupThroughputHistory() {
        PlaybackAutoContextStore store = new PlaybackAutoContextStore();
        PlaybackSystemConditionCoordinator conditions =
                new PlaybackSystemConditionCoordinator(store);
        PlaybackThroughputHistory history = new PlaybackThroughputHistory();
        ExoThroughputCoordinator coordinator = new ExoThroughputCoordinator(
                store, new ExoThroughputEstimator(), conditions, history);
        PlaybackAutoContext.SessionToken session = beginExoSession(
                store, "p-history-1", 0);
        assertTrue(conditions.beginSession(session));
        String digest = PlaybackNetworkIdentityPolicy.digest(1001);
        PlaybackAutoContext.NetworkSnapshot network =
                new PlaybackAutoContext.NetworkSnapshot(
                        true, true, false, false,
                        PlaybackAutoContext.NetworkTransport.WIFI,
                        PlaybackAutoContext.DataSaverState.DISABLED,
                        digest);
        assertTrue(conditions.publish(
                session,
                PlaybackAutoContext.SystemConditionTrigger.SESSION_START,
                network,
                false,
                null,
                28,
                1));
        assertTrue(history.record(
                store.snapshot(),
                new PlaybackThroughputHistory.Evidence(
                        20_000_000L,
                        18_000_000L,
                        16_000_000L,
                        4,
                        15_000,
                        200,
                        PlaybackAutoContext.Confidence.HIGH,
                        true,
                        false),
                1).recorded());
        assertTrue(history.lookup(
                store.snapshot(), digest, 50).usable());

        conditions.publish(
                session,
                PlaybackAutoContext.SystemConditionTrigger.NETWORK_CALLBACK,
                network,
                false,
                null,
                28,
                100);

        assertFalse(history.lookup(
                store.snapshot(), digest, 100).usable());
        coordinator.close();
    }

    @Test
    public void externalLoopbackBlockedTrustSurvivesNetworkCallbackAndPreventsFakeThroughputDeficit() {
        PlaybackAutoContextStore store = new PlaybackAutoContextStore();
        PlaybackSystemConditionCoordinator conditions =
                new PlaybackSystemConditionCoordinator(store);
        ExoThroughputCoordinator coordinator = new ExoThroughputCoordinator(
                store, new ExoThroughputEstimator(), conditions);
        PlaybackAutoContext.SessionToken session = store.beginSession("p-loopback-1", 0);
        store.publishPlaybackFacts(
                session,
                PlaybackAutoContext.Fact.forSession(
                        PlaybackAutoContext.Kernel.EXO,
                        PlaybackAutoContext.ValueSource.PLAYER_MANAGER,
                        PlaybackAutoContext.Confidence.HIGH,
                        0),
                PlaybackAutoContext.Fact.forSession(
                        PlaybackAutoContext.DecodeMode.HARDWARE,
                        PlaybackAutoContext.ValueSource.PLAYBACK_REQUEST,
                        PlaybackAutoContext.Confidence.HIGH,
                        0),
                PlaybackAutoContext.PathFacts.fromResolution(
                        new PlaybackRoute.Resolution(
                                PlaybackRoute.EXTERNAL_LOOPBACK_PROXY,
                                PlaybackRoute.Owner.EXTERNAL_OR_UNKNOWN_LOOPBACK,
                                PlaybackRoute.Evidence.UNREGISTERED_LOOPBACK_PORT,
                                PlaybackRoute.Confidence.INFERRED,
                                "http",
                                true,
                                PlaybackRoute.Location.EXTERNAL_LOOPBACK),
                        0),
                0);
        assertTrue(conditions.beginSession(session));
        ExoThroughputEstimator.Snapshot init = coordinator.synchronize(274_472L, 1_000);
        assertEquals(ExoThroughputPathPolicy.Trust.BLOCKED, init.pathTrust());

        ExoThroughputEstimator.Update observed = coordinator.observe(
                session, 2_000, 71_603, 2_087, 274_472L, false, true);
        assertEquals(ExoThroughputPathPolicy.Trust.BLOCKED, observed.snapshot().pathTrust());

        assertTrue(conditions.publish(
                session,
                PlaybackAutoContext.SystemConditionTrigger.NETWORK_CALLBACK,
                new PlaybackAutoContext.NetworkSnapshot(
                        true, true, false, false,
                        PlaybackAutoContext.NetworkTransport.WIFI,
                        PlaybackAutoContext.DataSaverState.DISABLED,
                        PlaybackNetworkIdentityPolicy.digest(99)),
                false,
                null,
                34,
                3_000));
        ExoThroughputEstimator.Snapshot afterCallback = coordinator.snapshot();
        assertEquals(ExoThroughputPathPolicy.Trust.BLOCKED, afterCallback.pathTrust());

        ExoThroughputEstimator.Snapshot afterReset =
                coordinator.resetForNetworkChange(274_472L, 4_000);
        assertEquals(ExoThroughputPathPolicy.Trust.BLOCKED, afterReset.pathTrust());

        AutoPreloadPolicy policy = new AutoPreloadPolicy();
        AutoPreloadPolicy.Inputs inputs = AutoPreloadPolicy.Inputs.capture(
                4_500, session, PlaybackRoute.EXTERNAL_LOOPBACK_PROXY,
                25_000L, 15_510_265L, 0, true, ForwardBufferTrend.Snapshot.unknown(),
                afterReset, store.snapshot(), false, false);
        AutoPreloadPolicy.Decision preloadDecision = policy.evaluate(inputs);
        assertTrue("BLOCKED loopback path must never trigger fake throughput-deficit", preloadDecision.enabled());
        coordinator.close();
    }

    @Test
    public void unchangedNetworkCallbackKeepsSamplesAndRefreshesExpiredFacts() {
        PlaybackAutoContextStore store = new PlaybackAutoContextStore();
        PlaybackSystemConditionCoordinator conditions =
                new PlaybackSystemConditionCoordinator(store);
        ExoThroughputCoordinator coordinator = new ExoThroughputCoordinator(
                store, new ExoThroughputEstimator(), conditions);
        PlaybackAutoContext.SessionToken session = beginExoSession(store, "p-dedupe-1", 0);
        assertTrue(conditions.beginSession(session));
        PlaybackAutoContext.NetworkSnapshot network = identifiedWifi(1001L);
        assertTrue(conditions.publish(
                session, PlaybackAutoContext.SystemConditionTrigger.SESSION_START,
                network, false, 2, 34, 1_000));
        coordinator.synchronize(4_000_000L, 1_000);
        ExoThroughputEstimator.Update accepted = coordinator.observe(
                session, 2_000, 1_000_000, 1_000, 8_000_000L, false, true);
        assertTrue(accepted.accepted());
        assertEquals(0L, coordinator.networkGeneration());

        assertTrue(conditions.publish(
                session, PlaybackAutoContext.SystemConditionTrigger.NETWORK_CALLBACK,
                network, true, 3, 34, 100_000));
        assertEquals("same network must not reset the estimator generation",
                0L, coordinator.networkGeneration());
        assertEquals("same network must not drop accepted samples",
                1, coordinator.snapshot().sampleCount());
        PlaybackAutoContext.DeviceFacts refreshed = store.snapshot().device();
        assertEquals(PlaybackAutoContext.PowerState.POWER_SAVE, refreshed.powerState().value());
        assertEquals(PlaybackAutoContext.ThermalState.SEVERE, refreshed.thermalState().value());
        assertTrue(refreshed.networkSnapshot().isUsable(219_999));
        assertFalse(refreshed.networkSnapshot().isUsable(220_000));

        assertTrue(conditions.publish(
                session, PlaybackAutoContext.SystemConditionTrigger.NETWORK_CALLBACK,
                network, false, 2, 34, 220_000));
        assertEquals(0L, coordinator.networkGeneration());
        assertEquals(1, coordinator.snapshot().sampleCount());
        refreshed = store.snapshot().device();
        assertEquals(PlaybackAutoContext.PowerState.NORMAL, refreshed.powerState().value());
        assertEquals(PlaybackAutoContext.ThermalState.MODERATE, refreshed.thermalState().value());
        assertTrue(refreshed.networkSnapshot().isUsable(339_999));
        assertFalse(refreshed.networkSnapshot().isUsable(340_000));
        assertTrue(refreshed.powerState().isUsable(339_999));
        assertTrue(refreshed.thermalState().isUsable(339_999));
        coordinator.close();
    }

    @Test
    public void changedNetworkIdentityStillResetsAndRejectsCrossGenerationSample() {
        PlaybackAutoContextStore store = new PlaybackAutoContextStore();
        PlaybackSystemConditionCoordinator conditions =
                new PlaybackSystemConditionCoordinator(store);
        ExoThroughputCoordinator coordinator = new ExoThroughputCoordinator(
                store, new ExoThroughputEstimator(), conditions);
        PlaybackAutoContext.SessionToken session = beginExoSession(store, "p-switch-1", 0);
        assertTrue(conditions.beginSession(session));
        assertTrue(conditions.publish(
                session, PlaybackAutoContext.SystemConditionTrigger.SESSION_START,
                identifiedWifi(1001L), false, null, 34, 1_000));
        coordinator.synchronize(4_000_000L, 1_000);
        assertTrue(coordinator.observe(
                session, 2_000, 1_000_000, 1_000, 8_000_000L, false, true).accepted());
        long sampleGeneration = coordinator.networkGeneration();

        assertTrue(conditions.publish(
                session, PlaybackAutoContext.SystemConditionTrigger.NETWORK_CALLBACK,
                identifiedWifi(1002L), false, null, 34, 3_000));
        assertEquals(1L, coordinator.networkGeneration());
        assertEquals(0, coordinator.snapshot().sampleCount());
        ExoThroughputEstimator.Update crossed = coordinator.observe(
                session, 4_000, 1_000_000, 1_000, 8_000_000L,
                false, true, sampleGeneration);
        assertFalse(crossed.accepted());
        assertEquals(ExoThroughputEstimator.Reason.NETWORK_CHANGED_DURING_SAMPLE, crossed.reason());
        assertEquals(0, coordinator.snapshot().sampleCount());
        coordinator.close();
    }

    @Test
    public void networkLossAndMissingIdentityNeverDedupeAndInvalidateSamples() {
        PlaybackAutoContextStore store = new PlaybackAutoContextStore();
        PlaybackSystemConditionCoordinator conditions =
                new PlaybackSystemConditionCoordinator(store);
        ExoThroughputCoordinator coordinator = new ExoThroughputCoordinator(
                store, new ExoThroughputEstimator(), conditions);
        PlaybackAutoContext.SessionToken session = beginExoSession(store, "p-loss-1", 0);
        assertTrue(conditions.beginSession(session));
        assertTrue(conditions.publish(
                session, PlaybackAutoContext.SystemConditionTrigger.SESSION_START,
                identifiedWifi(1001L), false, null, 34, 1_000));
        coordinator.synchronize(4_000_000L, 1_000);
        assertTrue(coordinator.observe(
                session, 2_000, 1_000_000, 1_000, 8_000_000L, false, true).accepted());
        long sampleGeneration = coordinator.networkGeneration();
        PlaybackAutoContext.NetworkSnapshot lost = new PlaybackAutoContext.NetworkSnapshot(
                false, false, null, null,
                PlaybackAutoContext.NetworkTransport.UNKNOWN,
                PlaybackAutoContext.DataSaverState.UNKNOWN);

        assertTrue(conditions.publish(
                session, PlaybackAutoContext.SystemConditionTrigger.NETWORK_CALLBACK,
                lost, false, null, 34, 3_000));
        assertEquals(1L, coordinator.networkGeneration());
        assertEquals(0, coordinator.snapshot().sampleCount());
        assertFalse(coordinator.observe(
                session, 4_000, 1_000_000, 1_000, 8_000_000L,
                false, true, sampleGeneration).accepted());

        PlaybackAutoContext.NetworkSnapshot unidentified = new PlaybackAutoContext.NetworkSnapshot(
                true, true, false, false,
                PlaybackAutoContext.NetworkTransport.WIFI,
                PlaybackAutoContext.DataSaverState.DISABLED);
        assertTrue(conditions.publish(
                session, PlaybackAutoContext.SystemConditionTrigger.NETWORK_CALLBACK,
                unidentified, false, null, 34, 5_000));
        assertEquals(2L, coordinator.networkGeneration());
        assertTrue(conditions.publish(
                session, PlaybackAutoContext.SystemConditionTrigger.NETWORK_CALLBACK,
                unidentified, false, null, 34, 6_000));
        assertEquals("missing identity cannot prove the network is unchanged",
                3L, coordinator.networkGeneration());
        assertEquals(0, coordinator.snapshot().sampleCount());
        coordinator.close();
    }

    @Test
    public void opaqueBlockedTrustSurvivesInitializationAndBothResetEntries() {
        PlaybackAutoContextStore store = new PlaybackAutoContextStore();
        PlaybackSystemConditionCoordinator conditions =
                new PlaybackSystemConditionCoordinator(store);
        ExoThroughputCoordinator coordinator = new ExoThroughputCoordinator(
                store, new ExoThroughputEstimator(), conditions);
        PlaybackAutoContext.SessionToken session = store.beginSession("p-opaque-1", 0);
        store.publishPlaybackFacts(
                session,
                PlaybackAutoContext.Fact.forSession(
                        PlaybackAutoContext.Kernel.EXO,
                        PlaybackAutoContext.ValueSource.PLAYER_MANAGER,
                        PlaybackAutoContext.Confidence.HIGH, 0),
                PlaybackAutoContext.Fact.forSession(
                        PlaybackAutoContext.DecodeMode.HARDWARE,
                        PlaybackAutoContext.ValueSource.PLAYBACK_REQUEST,
                        PlaybackAutoContext.Confidence.HIGH, 0),
                opaquePath(0),
                0);
        assertTrue(conditions.beginSession(session));
        ExoThroughputEstimator.Snapshot init = coordinator.synchronize(274_472L, 1_000);
        assertEquals(ExoThroughputPathPolicy.Trust.BLOCKED, init.pathTrust());
        ExoThroughputEstimator.Update observed = coordinator.observe(
                session, 2_000, 1_000_000, 1_000, 8_000_000L, false, true);
        assertFalse(observed.accepted());
        assertEquals(ExoThroughputEstimator.Reason.PATH_BLOCKED, observed.reason());
        assertEquals(ExoThroughputPathPolicy.Trust.BLOCKED, observed.snapshot().pathTrust());

        ExoThroughputEstimator.Snapshot directReset =
                coordinator.resetForNetworkChange(274_472L, 3_000);
        assertEquals(ExoThroughputPathPolicy.Trust.BLOCKED, directReset.pathTrust());
        assertEquals(0, directReset.sampleCount());
        assertTrue(conditions.publish(
                session, PlaybackAutoContext.SystemConditionTrigger.NETWORK_CALLBACK,
                identifiedWifi(99L), false, null, 34, 4_000));
        ExoThroughputEstimator.Snapshot callbackReset = coordinator.snapshot();
        assertEquals(ExoThroughputPathPolicy.Trust.BLOCKED, callbackReset.pathTrust());
        assertEquals(PlaybackAutoContext.Confidence.LOW, callbackReset.pathConfidence());
        assertEquals(0, callbackReset.sampleCount());
        coordinator.close();
    }

    private static PlaybackAutoContext.NetworkSnapshot identifiedWifi(long handle) {
        return new PlaybackAutoContext.NetworkSnapshot(
                true, true, false, false,
                PlaybackAutoContext.NetworkTransport.WIFI,
                PlaybackAutoContext.DataSaverState.DISABLED,
                PlaybackNetworkIdentityPolicy.digest(handle));
    }

    private static PlaybackAutoContext.PathFacts opaquePath(long sampledAt) {
        return new PlaybackAutoContext.PathFacts(
                PlaybackAutoContext.Fact.unknown(PlaybackRoute.OTHER),
                PlaybackAutoContext.Fact.unknown(PlaybackRoute.Owner.UNKNOWN),
                PlaybackAutoContext.Fact.unknown(false),
                PlaybackAutoContext.Fact.unknown(
                        PlaybackRouteCapabilities.ObservedLeg.SOURCE_SPECIFIC),
                PlaybackAutoContext.Fact.forSession(
                        PlaybackRouteCapabilities.UpstreamVisibility.OPAQUE_EXTERNAL_PROCESS,
                        PlaybackAutoContext.ValueSource.ROUTE_CLASSIFIER,
                        PlaybackAutoContext.Confidence.LOW, sampledAt),
                PlaybackAutoContext.Fact.unknown(
                        PlaybackRouteCapabilities.ControlScope.NONE),
                PlaybackAutoContext.Fact.unknown(PlaybackAutoContext.PathKind.UNKNOWN),
                PlaybackAutoContext.Fact.unknown(PlaybackAutoContext.PathKind.UNKNOWN),
                PlaybackAutoContext.Fact.forSession(
                        PlaybackAutoContext.UpstreamState.OPAQUE,
                        PlaybackAutoContext.ValueSource.ROUTE_CLASSIFIER,
                        PlaybackAutoContext.Confidence.LOW, sampledAt));
    }

    static PlaybackAutoContext.SessionToken beginExoSession(
            PlaybackAutoContextStore store,
            String traceId,
            long now) {
        PlaybackAutoContext.SessionToken session = store.beginSession(traceId, now);
        store.publishPlaybackFacts(
                session,
                PlaybackAutoContext.Fact.forSession(
                        PlaybackAutoContext.Kernel.EXO,
                        PlaybackAutoContext.ValueSource.PLAYER_MANAGER,
                        PlaybackAutoContext.Confidence.HIGH,
                        now),
                PlaybackAutoContext.Fact.forSession(
                        PlaybackAutoContext.DecodeMode.HARDWARE,
                        PlaybackAutoContext.ValueSource.PLAYBACK_REQUEST,
                        PlaybackAutoContext.Confidence.HIGH,
                        now),
                PlaybackAutoContext.PathFacts.fromResolution(
                        new PlaybackRoute.Resolution(
                                PlaybackRoute.DIRECT_REMOTE_HTTP,
                                PlaybackRoute.Owner.REMOTE_ORIGIN,
                                PlaybackRoute.Evidence.REMOTE_HOST,
                                PlaybackRoute.Confidence.CONFIRMED,
                                "https",
                                false,
                                PlaybackRoute.Location.REMOTE),
                        now),
                now);
        return session;
    }
}
