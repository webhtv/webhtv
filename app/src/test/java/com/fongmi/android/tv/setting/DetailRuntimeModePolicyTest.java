package com.fongmi.android.tv.setting;

import org.junit.Test;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

public class DetailRuntimeModePolicyTest {

    @Test
    public void directModeNeverUsesSourceOrNetwork() {
        DetailRuntimeModePolicy.Decision decision = resolve(Setting.DETAIL_OPEN_DIRECT, true, true, TmdbSourceState.RENDERABLE);
        assertEquals(Setting.DETAIL_OPEN_DIRECT, decision.runtimeMode());
        assertFalse(decision.sourceOnly());
        assertFalse(decision.networkAllowed());
    }

    @Test
    public void everySkinSurvivesMissingCredentialsAndAnySourceState() {
        for (int mode : new int[]{5, 0, 1, 4}) {
            for (TmdbSourceState state : TmdbSourceState.values()) {
                DetailRuntimeModePolicy.Decision decision = resolve(mode, false, true, state);
                assertEquals(mode, decision.runtimeMode());
                assertTrue(decision.sourceOnly());
                assertFalse(decision.networkAllowed());
            }
        }
    }

    @Test
    public void sitePolicyDisablesNetworkWithoutChangingTheSkin() {
        for (int mode : new int[]{5, 0, 1, 4}) {
            for (TmdbSourceState state : TmdbSourceState.values()) {
                DetailRuntimeModePolicy.Decision decision = resolve(mode, true, false, state);
                assertEquals(mode, decision.runtimeMode());
                assertTrue(decision.sourceOnly());
                assertFalse(decision.networkAllowed());
            }
        }
    }

    @Test
    public void networkCapabilityIsIndependentFromSourceAvailability() {
        for (int mode : new int[]{5, 0, 1, 4}) {
            for (TmdbSourceState state : TmdbSourceState.values()) {
                DetailRuntimeModePolicy.Decision decision = resolve(mode, true, true, state);
                assertEquals(mode, decision.runtimeMode());
                assertTrue(decision.networkAllowed());
                assertFalse(decision.sourceOnly());
            }
        }
    }

    private static DetailRuntimeModePolicy.Decision resolve(int mode, boolean ready, boolean allowed, TmdbSourceState state) {
        return DetailRuntimeModePolicy.resolve(new DetailRuntimeModePolicy.Input(mode, ready, allowed, state));
    }
}
