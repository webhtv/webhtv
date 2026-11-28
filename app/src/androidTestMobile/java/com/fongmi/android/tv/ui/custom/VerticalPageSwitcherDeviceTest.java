package com.fongmi.android.tv.ui.custom;

import android.os.SystemClock;
import android.view.MotionEvent;
import android.view.View;
import android.widget.FrameLayout;

import androidx.test.platform.app.InstrumentationRegistry;

import junit.framework.TestCase;

import java.util.concurrent.atomic.AtomicReference;

public class VerticalPageSwitcherDeviceTest extends TestCase {
    public void testDisabledMissingPeerPassesThroughTouchSequence() {
        main(() -> passesThrough(new VerticalPageSwitcher(page(), null, new Listener(false))));
    }

    public void testEnabledMissingPeerPassesThroughTouchSequence() {
        main(() -> passesThrough(new VerticalPageSwitcher(page(), null, new Listener(true))));
    }

    public void testMissingPagePassesThroughTouchSequence() {
        main(() -> passesThrough(new VerticalPageSwitcher(null, page(), new Listener(true))));
    }

    public void testDisabledFeatureDoesNotMutateViews() {
        main(() -> {
            View page = page();
            View peer = page();
            page.setTranslationY(17f);
            page.setAlpha(0.5f);
            peer.setVisibility(View.VISIBLE);
            Listener listener = new Listener(false);
            passesThrough(new VerticalPageSwitcher(page, peer, listener));
            assertEquals(17f, page.getTranslationY(), 0f);
            assertEquals(0.5f, page.getAlpha(), 0f);
            assertEquals(View.VISIBLE, peer.getVisibility());
            assertEquals(0, listener.prepared);
            assertEquals(0, listener.canceled);
        });
    }

    public void testEnabledFeatureStillStartsAndCancelsPageDrag() {
        main(() -> {
            View page = page();
            View peer = page();
            Listener listener = new Listener(true);
            VerticalPageSwitcher switcher = new VerticalPageSwitcher(page, peer, listener);
            assertFalse(event(switcher, MotionEvent.ACTION_DOWN, 500f, 0));
            assertTrue(event(switcher, MotionEvent.ACTION_MOVE, 300f, 16));
            assertEquals(-200f, page.getTranslationY(), 0f);
            assertEquals(View.VISIBLE, peer.getVisibility());
            assertEquals(1, listener.prepared);
            assertEquals(1, listener.canceled);
            assertTrue(event(switcher, MotionEvent.ACTION_CANCEL, 300f, 32));
            assertEquals(0, listener.switched);
            page.animate().cancel();
            peer.animate().cancel();
        });
    }

    public void testMissingPreviewDoesNotQueryOrTakeOverPlayerGesture() {
        main(() -> {
            VerticalPageSwitcher switcher = new VerticalPageSwitcher(page(), null,
                    new VerticalPageSwitcher.Listener() {
                        @Override public boolean isEnabled() { return true; }
                        @Override public boolean canSwitch(int offset) {
                            throw new AssertionError("No episode query without a preview");
                        }
                        @Override public void onSwitch(int offset) {
                            throw new AssertionError("No episode switch without a preview");
                        }
                        @Override public void onPreparePeer(int offset) {
                            throw new AssertionError("No preparation without a preview");
                        }
                        @Override public void onCancelBaseGesture() {
                            throw new AssertionError("The player must keep the gesture");
                        }
                    });
            passesThrough(switcher);
        });
    }


    private static View page() {
        View view = new FrameLayout(InstrumentationRegistry.getInstrumentation().getTargetContext());
        view.layout(0, 0, 1000, 1000);
        return view;
    }

    private static void passesThrough(VerticalPageSwitcher switcher) {
        assertFalse(event(switcher, MotionEvent.ACTION_DOWN, 500f, 0));
        assertFalse(event(switcher, MotionEvent.ACTION_MOVE, 300f, 16));
        assertFalse(event(switcher, MotionEvent.ACTION_UP, 300f, 32));
        assertFalse(event(switcher, MotionEvent.ACTION_CANCEL, 300f, 48));
    }

    private static boolean event(VerticalPageSwitcher switcher, int action, float y, long offset) {
        long now = SystemClock.uptimeMillis();
        MotionEvent event = MotionEvent.obtain(now, now + offset, action, 500f, y, 0);
        try {
            return switcher.onTouchEvent(event);
        } finally {
            event.recycle();
        }
    }

    private static void main(Runnable action) {
        AtomicReference<Throwable> failure = new AtomicReference<>();
        InstrumentationRegistry.getInstrumentation().runOnMainSync(() -> {
            try {
                action.run();
            } catch (Throwable error) {
                failure.set(error);
            }
        });
        Throwable error = failure.get();
        if (error instanceof Error) throw (Error) error;
        if (error != null) throw new AssertionError("Main-thread regression failure", error);
    }

    private static final class Listener implements VerticalPageSwitcher.Listener {
        private final boolean enabled;
        int prepared;
        int canceled;
        int switched;

        Listener(boolean enabled) { this.enabled = enabled; }
        @Override public boolean isEnabled() { return enabled; }
        @Override public boolean canSwitch(int offset) { return true; }
        @Override public void onSwitch(int offset) { switched++; }
        @Override public void onPreparePeer(int offset) { prepared++; }
        @Override public void onCancelBaseGesture() { canceled++; }
    }
}
