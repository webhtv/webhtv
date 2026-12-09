package com.fongmi.android.tv.ui.dialog;

import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Rect;
import android.view.KeyEvent;
import android.view.View;
import android.view.ViewTreeObserver;
import android.view.ViewGroup;
import android.widget.ScrollView;

import androidx.recyclerview.widget.RecyclerView;
import androidx.test.core.app.ActivityScenario;
import androidx.test.platform.app.InstrumentationRegistry;

import com.fongmi.android.tv.bean.Danmaku;
import com.fongmi.android.tv.ui.activity.AppBrandingActivity;
import com.fongmi.android.tv.utils.Util;

import org.junit.Test;

import java.io.File;
import java.io.FileOutputStream;
import java.lang.reflect.Field;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.Assert.*;

/** Real dialog views, constrained by the same AT_MOST budget as a floating window. */
public class PlaybackMenuLayoutTest {
    @Test public void choiceLandscape() { choice(640, 360, 1f); }
    @Test public void choiceShortViewport() { choice(640, 280, 1f); }
    @Test public void choiceLargeFont() { choice(640, 360, 1.5f); }
    @Test public void choicePortrait() { choice(360, 640, 1f); }
    @Test public void danmakuLandscape() { danmaku(640, 360, 1f); }
    @Test public void danmakuShortViewport() { danmaku(640, 280, 1f); }
    @Test public void danmakuLargeFont() { danmaku(640, 360, 1.5f); }
    @Test public void danmakuPortrait() { danmaku(360, 640, 1f); }

    @Test public void choiceAttachedShortWindowTouchAndFocus() throws Exception {
        try (ActivityScenario<AppBrandingActivity> scenario = ActivityScenario.launch(AppBrandingActivity.class)) {
            AtomicInteger clicked = new AtomicInteger(-1);
            scenario.onActivity(activity -> {
                CharSequence[] items = new CharSequence[20];
                for (int i = 0; i < items.length; i++) items[i] = "Option " + (i + 1);
                ChoiceDialog.showSingle(activity.getSupportFragmentManager(), "Playback options", items, 3, clicked::set);
                activity.getSupportFragmentManager().executePendingTransactions();
            });
            InstrumentationRegistry.getInstrumentation().waitForIdleSync();
            scenario.onActivity(activity -> {
                ChoiceDialog dialog = (ChoiceDialog) activity.getSupportFragmentManager().findFragmentByTag("ChoiceDialog");
                assertEquals(3, field(dialog, "selected"));
                float density = activity.getResources().getDisplayMetrics().density;
                dialog.requireDialog().getWindow().setLayout(Math.round(640 * density), Math.round(280 * density));
            });
            InstrumentationRegistry.getInstrumentation().waitForIdleSync();
            final int[] point = new int[2];
            scenario.onActivity(activity -> {
                ChoiceDialog dialog = (ChoiceDialog) activity.getSupportFragmentManager().findFragmentByTag("ChoiceDialog");
                ViewGroup list = dialog.requireDialog().findViewById(android.R.id.content).findViewWithTag("choice_list");
                ScrollView scroll = (ScrollView) list.getParent();
                View last = list.getChildAt(19);
                last.setFocusableInTouchMode(true);
                assertTrue(last.requestFocus());
                assertTrue(last.isFocused());
                scroll.scrollTo(0, list.getHeight());
                assertVisible((ViewGroup) scroll.getParent(), last);
                last.getLocationOnScreen(point);
                Rect lastBounds = new Rect(point[0], point[1], point[0] + last.getWidth(), point[1] + last.getHeight());
                Rect visible = new Rect();
                Rect decorVisible = new Rect();
                View decor = dialog.requireDialog().getWindow().getDecorView();
                assertTrue("last row globally visible", last.getGlobalVisibleRect(visible));
                assertTrue("decor globally visible", decor.getGlobalVisibleRect(decorVisible));
                int[] rootOnScreen = new int[2];
                decor.getRootView().getLocationOnScreen(rootOnScreen);
                visible.offset(rootOnScreen[0], rootOnScreen[1]);
                decorVisible.offset(rootOnScreen[0], rootOnScreen[1]);
                assertEquals("full final row not clipped", lastBounds, visible);
                assertTrue("last row inside actual decor", decorVisible.contains(lastBounds));
                android.os.Bundle geometry = new android.os.Bundle();
                geometry.putString("stream", "\nAttached geometry: last=" + lastBounds + " visible=" + visible
                        + " decor=" + decorVisible + " decorSize=" + decor.getWidth() + "x" + decor.getHeight()
                        + " root=" + ((View) scroll.getParent()).getWidth() + "x" + ((View) scroll.getParent()).getHeight()
                        + " window=" + dialog.requireDialog().getWindow().getAttributes().width + "x"
                        + dialog.requireDialog().getWindow().getAttributes().height
                        + " scroll=" + scroll.getWidth() + "x" + scroll.getHeight() + " scrollY=" + scroll.getScrollY() + "\n");
                InstrumentationRegistry.getInstrumentation().sendStatus(0, geometry);
                point[0] += last.getWidth() / 2;
                point[1] += last.getHeight() / 2;
            });
            InstrumentationRegistry.getInstrumentation().waitForIdleSync();
            awaitDraw(scenario);
            Bitmap screenshot = InstrumentationRegistry.getInstrumentation().getUiAutomation().takeScreenshot();
            assertNotNull(screenshot);
            save(screenshot, "attached-choice-short");
            screenshot.recycle();
            long now = android.os.SystemClock.uptimeMillis();
            android.view.MotionEvent down = android.view.MotionEvent.obtain(now, now, android.view.MotionEvent.ACTION_DOWN, point[0], point[1], 0);
            android.view.MotionEvent up = android.view.MotionEvent.obtain(now, now + 40, android.view.MotionEvent.ACTION_UP, point[0], point[1], 0);
            down.setSource(android.view.InputDevice.SOURCE_TOUCHSCREEN);
            up.setSource(android.view.InputDevice.SOURCE_TOUCHSCREEN);
            InstrumentationRegistry.getInstrumentation().sendPointerSync(down);
            InstrumentationRegistry.getInstrumentation().sendPointerSync(up);
            down.recycle();
            up.recycle();
            InstrumentationRegistry.getInstrumentation().waitForIdleSync();
            assertEquals("actual window touch selects final option", 19, clicked.get());
        }
    }

    @Test public void choiceAttachedFirstRowAndDpadNavigation() throws Exception {
        try (ActivityScenario<AppBrandingActivity> scenario = ActivityScenario.launch(AppBrandingActivity.class)) {
            AtomicInteger clicked = new AtomicInteger(-1);
            scenario.onActivity(activity -> {
                CharSequence[] items = new CharSequence[20];
                for (int i = 0; i < items.length; i++) items[i] = "Option " + (i + 1);
                ChoiceDialog.showSingle(activity.getSupportFragmentManager(), "Playback options", items, 3, clicked::set);
                activity.getSupportFragmentManager().executePendingTransactions();
            });
            InstrumentationRegistry.getInstrumentation().waitForIdleSync();
            scenario.onActivity(activity -> {
                ChoiceDialog dialog = (ChoiceDialog) activity.getSupportFragmentManager().findFragmentByTag("ChoiceDialog");
                float density = activity.getResources().getDisplayMetrics().density;
                dialog.requireDialog().getWindow().setLayout(Math.round(640 * density), Math.round(280 * density));
            });
            awaitDraw(scenario);
            if (Util.isLeanback()) {
                InstrumentationRegistry.getInstrumentation().sendKeyDownUpSync(KeyEvent.KEYCODE_DPAD_UP);
                scenario.onActivity(activity -> assertTrue(choiceList(activity).getChildAt(0).requestFocus()));
                for (int i = 0; i < 19; i++) InstrumentationRegistry.getInstrumentation().sendKeyDownUpSync(KeyEvent.KEYCODE_DPAD_DOWN);
                awaitDraw(scenario);
                scenario.onActivity(activity -> {
                    ViewGroup list = choiceList(activity);
                    assertTrue("D-pad reaches last row", list.getChildAt(19).isFocused());
                    assertVisible((ViewGroup) list.getParent().getParent(), list.getChildAt(19));
                });
                for (int i = 0; i < 19; i++) InstrumentationRegistry.getInstrumentation().sendKeyDownUpSync(KeyEvent.KEYCODE_DPAD_UP);
                awaitDraw(scenario);
                scenario.onActivity(activity -> assertTrue("D-pad returns to first row", choiceList(activity).getChildAt(0).isFocused()));
            }
            int[] point = new int[2];
            scenario.onActivity(activity -> {
                ViewGroup list = choiceList(activity);
                View first = list.getChildAt(0);
                assertVisible((ViewGroup) list.getParent().getParent(), first);
                Rect visible = new Rect();
                assertTrue("first row globally visible", first.getGlobalVisibleRect(visible));
                assertEquals(first.getHeight(), visible.height());
                assertEquals(first.getWidth(), visible.width());
                first.getLocationOnScreen(point);
                point[0] += first.getWidth() / 2;
                point[1] += first.getHeight() / 2;
            });
            long now = android.os.SystemClock.uptimeMillis();
            android.view.MotionEvent down = android.view.MotionEvent.obtain(now, now, android.view.MotionEvent.ACTION_DOWN, point[0], point[1], 0);
            android.view.MotionEvent up = android.view.MotionEvent.obtain(now, now + 40, android.view.MotionEvent.ACTION_UP, point[0], point[1], 0);
            down.setSource(android.view.InputDevice.SOURCE_TOUCHSCREEN);
            up.setSource(android.view.InputDevice.SOURCE_TOUCHSCREEN);
            InstrumentationRegistry.getInstrumentation().sendPointerSync(down);
            InstrumentationRegistry.getInstrumentation().sendPointerSync(up);
            down.recycle();
            up.recycle();
            InstrumentationRegistry.getInstrumentation().waitForIdleSync();
            assertEquals("actual window touch selects first option", 0, clicked.get());
        }
    }

    private static ViewGroup choiceList(AppBrandingActivity activity) {
        ChoiceDialog dialog = (ChoiceDialog) activity.getSupportFragmentManager().findFragmentByTag("ChoiceDialog");
        return dialog.requireDialog().findViewById(android.R.id.content).findViewWithTag("choice_list");
    }

    private static void awaitDraw(ActivityScenario<AppBrandingActivity> scenario) throws Exception {
        CountDownLatch rendered = new CountDownLatch(1);
        scenario.onActivity(activity -> {
            ChoiceDialog dialog = (ChoiceDialog) activity.getSupportFragmentManager().findFragmentByTag("ChoiceDialog");
            View decor = dialog.requireDialog().getWindow().getDecorView();
            decor.getViewTreeObserver().addOnDrawListener(new ViewTreeObserver.OnDrawListener() {
                @Override public void onDraw() {
                    decor.post(() -> {
                        decor.getViewTreeObserver().removeOnDrawListener(this);
                        decor.postOnAnimation(() -> decor.postOnAnimation(rendered::countDown));
                    });
                }
            });
            decor.postInvalidateOnAnimation();
        });
        assertTrue("dialog frame rendered", rendered.await(5, TimeUnit.SECONDS));
        InstrumentationRegistry.getInstrumentation().waitForIdleSync();
    }

    private void choice(int width, int height, float font) {
        try (ActivityScenario<AppBrandingActivity> scenario = ActivityScenario.launch(AppBrandingActivity.class)) {
            AtomicInteger clicked = new AtomicInteger(-1);
            scenario.onActivity(activity -> {
                CharSequence[] items = new CharSequence[20];
                for (int i = 0; i < items.length; i++) items[i] = "Option " + (i + 1);
                ChoiceDialog.showSingle(activity.getSupportFragmentManager(), "Playback options", items, 3, clicked::set);
                activity.getSupportFragmentManager().executePendingTransactions();
            });
            InstrumentationRegistry.getInstrumentation().waitForIdleSync();
            scenario.onActivity(activity -> {
                ChoiceDialog dialog = (ChoiceDialog) activity.getSupportFragmentManager().findFragmentByTag("ChoiceDialog");
                ViewGroup list = dialog.requireDialog().findViewById(android.R.id.content).findViewWithTag("choice_list");
                ScrollView scroll = (ScrollView) list.getParent();
                ViewGroup root = (ViewGroup) scroll.getParent();
                scaleText(root, font);
                layout(root, width, height);
                scroll.scrollTo(0, list.getHeight());
                View last = list.getChildAt(list.getChildCount() - 1);
                capture(root, "choice-" + width + "x" + height + "-" + font);
                assertEquals(20, list.getChildCount());
                assertEquals(3, field(dialog, "selected"));
                assertTrue(last.isFocusable());
                assertVisible(root, last);
                assertTrue(last.performClick());
                assertEquals(19, clicked.get());
                dialog.dismissNow();
            });
        }
    }

    @SuppressWarnings("unchecked")
    private void danmaku(int width, int height, float font) {
        try (ActivityScenario<AppBrandingActivity> scenario = ActivityScenario.launch(AppBrandingActivity.class)) {
            DanmakuSearchDialog dialog = DanmakuSearchDialog.create().keyword("Example");
            scenario.onActivity(activity -> {
                dialog.showNow(activity.getSupportFragmentManager(), "danmaku-test");
                RecyclerView recycler = (RecyclerView) field(dialog, "recycler");
                Object adapter = recycler.getAdapter();
                List<Object> rows = (List<Object>) field(adapter, "rows");
                for (int i = 0; i < 20; i++) rows.add(Danmaku.from("Episode " + (i + 1)));
                recycler.getAdapter().notifyDataSetChanged();
                recycler.setVisibility(View.VISIBLE);
                dialog.requireDialog().getWindow().setSoftInputMode(android.view.WindowManager.LayoutParams.SOFT_INPUT_STATE_ALWAYS_HIDDEN);
            });
            InstrumentationRegistry.getInstrumentation().waitForIdleSync();
            scenario.onActivity(activity -> {
                RecyclerView recycler = (RecyclerView) field(dialog, "recycler");
                ViewGroup root = (ViewGroup) recycler.getParent().getParent();
                scaleText(root, font);
                layout(root, width, height);
                recycler.scrollBy(0, 100000);
                layout(root, width, height);
                View last = recycler.getLayoutManager().findViewByPosition(19);
                capture(root, "danmaku-" + width + "x" + height + "-" + font);
                assertNotNull("last result attached after scrolling", last);
                assertVisible(root, last);
                assertTrue(last.isFocusable());
                assertTrue(last.performClick());
                activity.getSupportFragmentManager().executePendingTransactions();
                assertFalse("real result click dismisses dialog", dialog.isAdded());
            });
        }
    }

    private static void layout(View root, int width, int height) {
        float density = root.getResources().getDisplayMetrics().density;
        root.measure(View.MeasureSpec.makeMeasureSpec(Math.round(width * density), View.MeasureSpec.EXACTLY),
                View.MeasureSpec.makeMeasureSpec(Math.round(height * density), View.MeasureSpec.AT_MOST));
        root.layout(0, 0, root.getMeasuredWidth(), root.getMeasuredHeight());
    }

    private static void assertVisible(ViewGroup root, View last) {
        Rect bounds = new Rect(0, 0, last.getWidth(), last.getHeight());
        root.offsetDescendantRectToMyCoords(last, bounds);
        assertTrue("last row top " + bounds + " root height=" + root.getHeight(), bounds.top >= 0);
        assertTrue("last row bottom " + bounds + " root height=" + root.getHeight(), bounds.bottom <= root.getHeight() - root.getPaddingBottom());
        View child = last;
        while (child.getParent() instanceof ViewGroup parent && child != root) {
            Rect visible = new Rect(0, 0, last.getWidth(), last.getHeight());
            parent.offsetDescendantRectToMyCoords(last, visible);
            visible.offset(-parent.getScrollX(), -parent.getScrollY());
            assertTrue("row clipped by " + parent.getClass().getSimpleName() + ": " + visible,
                    visible.top >= parent.getPaddingTop() && visible.bottom <= parent.getHeight() - parent.getPaddingBottom());
            child = parent;
        }
    }

    private static void scaleText(View view, float scale) {
        if (view instanceof android.widget.TextView text) text.setTextSize(android.util.TypedValue.COMPLEX_UNIT_PX, text.getTextSize() * scale);
        if (view instanceof ViewGroup group) for (int i = 0; i < group.getChildCount(); i++) scaleText(group.getChildAt(i), scale);
    }

    private static Object field(Object object, String name) {
        try {
            Field field = object.getClass().getDeclaredField(name);
            field.setAccessible(true);
            return field.get(object);
        } catch (Exception error) { throw new AssertionError(error); }
    }

    private static void save(Bitmap bitmap, String name) throws Exception {
        String phase = InstrumentationRegistry.getArguments().getString("phase", "layout");
        File dir = new File(InstrumentationRegistry.getInstrumentation().getTargetContext().getExternalFilesDir(null), "issue-632");
        assertTrue(dir.isDirectory() || dir.mkdirs());
        try (FileOutputStream output = new FileOutputStream(new File(dir, phase + "-" + name + ".png"))) {
            bitmap.compress(Bitmap.CompressFormat.PNG, 100, output);
        }
    }

    private static void capture(View root, String name) {
        try {
            Bitmap bitmap = Bitmap.createBitmap(root.getWidth(), root.getHeight(), Bitmap.Config.ARGB_8888);
            root.draw(new Canvas(bitmap));
            save(bitmap, name);
            bitmap.recycle();
        } catch (Exception error) { throw new AssertionError(error); }
    }
}
