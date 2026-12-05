package com.fongmi.android.tv.player;

import org.junit.Test;

import static org.junit.Assert.assertEquals;

public class KernelFallbackStateTest {
    @Test
    public void ijkRuntimeThenGenericFallbackRestoresOriginalIjk() {
        KernelFallbackState state = new KernelFallbackState();
        state.recordAutomaticTransition(0, 1);
        state.recordAutomaticTransition(1, 2);
        assertEquals(0, state.consumeOr(2));
        assertEquals(2, state.consumeOr(2));
    }

    @Test
    public void sameCurrentExplicitChoiceKeepsCurrentKernel() {
        KernelFallbackState state = new KernelFallbackState();
        state.recordAutomaticTransition(0, 1);
        state.clear();
        assertEquals(1, state.consumeOr(1));
    }

    @Test
    public void remembersFirstOriginAcrossFallbackChainAndConsumesOnce() {
        KernelFallbackState state = new KernelFallbackState();
        state.recordAutomaticTransition(1, 2);
        state.recordAutomaticTransition(2, 3);
        assertEquals(1, state.consumeOr(3));
        assertEquals(4, state.consumeOr(4));
    }

    @Test
    public void sameKernelDoesNotCreateOrReplaceOverride() {
        KernelFallbackState state = new KernelFallbackState();
        state.recordAutomaticTransition(1, 1);
        assertEquals(4, state.consumeOr(4));
        state.recordAutomaticTransition(1, 2);
        state.recordAutomaticTransition(2, 2);
        assertEquals(1, state.consumeOr(3));
    }

    @Test
    public void explicitSelectionClearsEvenWhenSameKernel() {
        KernelFallbackState state = new KernelFallbackState();
        state.recordAutomaticTransition(1, 2);
        state.clear();
        state.recordAutomaticTransition(2, 3);
        state.clear();
        assertEquals(4, state.consumeOr(4));
    }
}
