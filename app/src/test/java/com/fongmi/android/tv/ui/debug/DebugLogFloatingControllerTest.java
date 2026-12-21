package com.fongmi.android.tv.ui.debug;

import org.junit.After;
import org.junit.Test;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

public class DebugLogFloatingControllerTest {

    @After
    public void tearDown() {
        DebugLogFloatingController.get().disable();
    }

    @Test
    public void snapEdgeAndRatioClampingStayWithinBounds() {
        assertFalse(DebugLogFloatingView.shouldSnapRight(100f, 1080));
        assertTrue(DebugLogFloatingView.shouldSnapRight(540f, 1080));
        assertTrue(DebugLogFloatingView.shouldSnapRight(900f, 1080));
        assertEquals(0f, DebugLogFloatingView.clampRatio(-0.5f), 0.0001f);
        assertEquals(1f, DebugLogFloatingView.clampRatio(1.8f), 0.0001f);
        assertEquals(0.72f, DebugLogFloatingView.clampRatio(Float.NaN), 0.0001f);
    }

    @Test
    public void controllerStateTracksMinimizeAndDisable() {
        DebugLogFloatingController controller = DebugLogFloatingController.get();
        assertFalse(controller.isActive());
        controller.minimizeFromDialog(null);
        assertTrue(controller.isActive());
        controller.onDialogShown();
        assertTrue(controller.isActive());
        controller.onDialogDismissed(null);
        assertTrue(controller.isActive());
        controller.disable();
        assertFalse(controller.isActive());
    }
}
