package com.fongmi.android.tv.ui.dialog;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNotSame;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;

import android.app.Dialog;
import android.os.Looper;
import android.os.SystemClock;
import android.view.KeyEvent;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.ViewParent;
import android.widget.TextView;

import androidx.core.widget.NestedScrollView;
import androidx.fragment.app.DialogFragment;
import androidx.fragment.app.FragmentActivity;
import androidx.media3.ui.danmaku.DanmakuConfig;

import com.fongmi.android.tv.R;
import com.fongmi.android.tv.bean.Danmaku;
import com.fongmi.android.tv.databinding.DialogDanmakuBinding;
import com.fongmi.android.tv.databinding.DialogDanmakuSettingBinding;
import com.fongmi.android.tv.setting.DanmakuSetting;
import com.fongmi.android.tv.setting.DanmakuSettingTest;
import com.fongmi.android.tv.ui.adapter.DanmakuAdapter;
import com.google.android.material.button.MaterialButtonToggleGroup;
import com.google.android.material.chip.Chip;
import com.google.android.material.chip.ChipGroup;
import com.google.android.material.slider.Slider;

import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.shadow.api.Shadow;
import org.robolectric.annotation.Config;
import org.robolectric.shadows.ShadowLooper;

import java.time.Duration;
import java.util.List;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = 28, application = DanmakuSettingTest.TestApp.class, qualifiers = "w960dp-h540dp-land")
public class DanmakuDialogFocusTest {
    private FragmentActivity host;
    private DialogDanmakuBinding binding;

    @Before
    public void setUp() {
        DanmakuSetting.resetAppearance();
        DanmakuSetting.resetTiming();
        DanmakuSetting.resetDensity();
        DanmakuSetting.resetDisplay();
        host = Robolectric.buildActivity(FragmentActivity.class).setup().get();
        host.setTheme(R.style.Theme_App);
    }

    private Dialog show(DialogFragment fragment) {
        fragment.showNow(host.getSupportFragmentManager(), null);
        ShadowLooper.idleMainLooper();
        return fragment.requireDialog();
    }

    private Dialog showPicker() {
        DanmakuDialog picker = DanmakuDialog.create();
        Dialog dialog = show(picker);
        binding = DialogDanmakuBinding.bind(picker.requireView());
        binding.search.setVisibility(View.VISIBLE);
        binding.content.setVisibility(View.VISIBLE);
        binding.recycler.setVisibility(View.VISIBLE);
        binding.recycler.setAdapter(new DanmakuAdapter(item -> {}).addAll(List.of(Danmaku.empty())));
        ShadowLooper.idleMainLooper();
        return dialog;
    }

    private DialogDanmakuSettingBinding bindSettings(DanmakuSettingDialog.SideSheet settings) {
        ViewGroup overlay = (ViewGroup) settings.requireView();
        return DialogDanmakuSettingBinding.bind(overlay.getChildAt(0));
    }

    @Test
    public void sourceAndToolbarAreReachableInBothDirections() {
        showPicker();
        View source = binding.recycler.getChildAt(0);
        assertTrue(source.requestFocus());
        move(View.FOCUS_UP, binding.search);
        move(View.FOCUS_RIGHT, binding.content);
        move(View.FOCUS_RIGHT, binding.load);
        move(View.FOCUS_RIGHT, binding.choose);
        move(View.FOCUS_RIGHT, binding.setting);
        move(View.FOCUS_LEFT, binding.choose);
        move(View.FOCUS_DOWN, source);
    }

    @Test
    public void upSkipsHiddenSearchAction() {
        showPicker();
        binding.search.setVisibility(View.GONE);
        ShadowLooper.idleMainLooper();
        assertTrue(binding.recycler.getChildAt(0).requestFocus());
        move(View.FOCUS_UP, binding.content);
    }

    @Test
    public void toolbarActionsCanKeepFocusWhenRemoteEntersTouchMode() {
        showPicker();
        for (View action : new View[]{binding.search, binding.content, binding.load, binding.choose, binding.setting}) {
            assertTrue(host.getResources().getResourceEntryName(action.getId()), action.isFocusableInTouchMode());
        }
    }

    @Test
    public void pickerKeepsSearchFocusAfterOutsideTouchUntilBack() {
        Dialog dialog = showPicker();
        assertTrue(binding.recycler.getChildAt(0).requestFocus());
        move(View.FOCUS_UP, binding.search);
        dialog.findViewById(com.google.android.material.R.id.touch_outside).performClick();
        ShadowLooper.idleMainLooper();
        assertTrue("Outside touch dismissed picker", dialog.isShowing());
        assertSame(binding.search, dialog.getCurrentFocus());
        move(View.FOCUS_RIGHT, binding.content);
        assertBackCloses(dialog);
    }

    @Test
    public void settingsKeepFocusedTabAfterOutsideTouchUntilBack() {
        DanmakuSettingDialog.SideSheet settings = new DanmakuSettingDialog.SideSheet();
        Dialog dialog = show(settings);
        View timing = dialog.findViewById(R.id.tabTiming);
        assertTrue(timing.requestFocus());
        settings.requireView().performClick();
        ShadowLooper.idleMainLooper();
        assertTrue("Outside touch dismissed settings", dialog.isShowing());
        assertSame(timing, dialog.getCurrentFocus());
        assertTrue(timing.isFocusableInTouchMode());
        assertBackCloses(dialog);
    }

    @Test
    public void searchSurvivesOutsideTouchUntilBack() {
        Dialog dialog = show(DanmakuSearchDialog.create());
        MotionEvent outside = MotionEvent.obtain(0, 0, MotionEvent.ACTION_DOWN, -100, -100, 0);
        try {
            dialog.dispatchTouchEvent(outside);
        } finally {
            outside.recycle();
        }
        ShadowLooper.idleMainLooper();
        assertTrue("Outside touch dismissed search", dialog.isShowing());
        assertBackCloses(dialog);
    }

    @Test
    public void settingsContainersNeverStealFocusAndStyleChipsSurviveOutsideTouch() {
        DanmakuSettingDialog.SideSheet settings = new DanmakuSettingDialog.SideSheet();
        Dialog dialog = show(settings);
        DialogDanmakuSettingBinding sb = bindSettings(settings);
        View overlay = settings.requireView();
        View panelRoot = sb.getRoot();
        NestedScrollView scrollView = findScrollView(sb.appearance.getRoot());
        assertNotNull(scrollView);
        assertFalse("overlay must not be focusable", overlay.isFocusable());
        assertFalse("panel root must not be focusable", panelRoot.isFocusable());
        assertFalse("panel root must not be focusable in touch mode", panelRoot.isFocusableInTouchMode());
        assertFalse("scroll view must not steal focus", scrollView.isFocusable());
        assertFalse("scroll view must not be focusable in touch mode", scrollView.isFocusableInTouchMode());

        assertTrue(sb.appearance.styleProjection.requestFocus());
        dispatchOutsideTap(dialog);
        assertTrue(dialog.isShowing());
        assertSame("styleProjection must keep focus after outside touch", sb.appearance.styleProjection, dialog.getCurrentFocus());
        assertTrue(sb.appearance.styleProjection.performClick());
        assertEquals(DanmakuConfig.STYLE_PROJECTION, DanmakuSetting.getStyleMode());
        assertEquals(View.VISIBLE, sb.appearance.projectionOffsetXSlider.getVisibility());
    }

    @Test
    public void settingsEveryEnabledControlAcrossAllTabsIsFocusableInTouchMode() {
        DanmakuSetting.putRichStyleEnabled(true);
        DanmakuSettingDialog.SideSheet settings = new DanmakuSettingDialog.SideSheet();
        show(settings);
        DialogDanmakuSettingBinding sb = bindSettings(settings);
        View[] controls = {
                sb.reset, sb.tabAppearance, sb.tabTiming, sb.tabDensity, sb.tabDisplay,
                sb.appearance.textBoldSwitch, sb.appearance.textSizeSlider, sb.appearance.alphaSlider,
                sb.appearance.styleNone, sb.appearance.styleShadow, sb.appearance.styleStroke, sb.appearance.styleProjection,
                sb.appearance.shadowAlphaSlider, sb.appearance.strokeWidthSlider,
                sb.appearance.projectionOffsetXSlider, sb.appearance.projectionOffsetYSlider, sb.appearance.projectionAlphaSlider,
                sb.appearance.colorDefault, sb.appearance.colorColorful, sb.appearance.colorGradient,
                sb.appearance.richStyleSwitch,
                sb.appearance.richStyleStrengthStatic, sb.appearance.richStyleStrengthLocal, sb.appearance.richStyleStrengthEnhanced,
                sb.appearance.richStyleRatioSlider,
                sb.timing.timeOffsetSlider, sb.timing.durationSlider, sb.timing.fixedDurationSlider,
                sb.density.maxOnScreenSlider, sb.density.scrollAreaSlider, sb.density.scrollGapSlider, sb.density.lineSpacingSlider,
                sb.density.maxScrollLinesSlider, sb.density.maxTopLinesSlider, sb.density.maxBottomLinesSlider,
                sb.display.showScrollSwitch, sb.display.showTopSwitch, sb.display.showBottomSwitch,
                sb.display.showReverseSwitch, sb.display.showPositionedSwitch, sb.display.showSubtitleSwitch, sb.display.showSpecialSwitch
        };
        for (View control : controls) {
            String name = host.getResources().getResourceEntryName(control.getId());
            assertTrue(name + " must be focusable", control.isFocusable());
            assertTrue(name + " must be focusableInTouchMode", control.isFocusableInTouchMode());
        }
        assertTrue("fontGroup must render chips", sb.appearance.fontGroup.getChildCount() >= 2);
        for (int i = 0; i < sb.appearance.fontGroup.getChildCount(); i++) {
            View chip = sb.appearance.fontGroup.getChildAt(i);
            assertTrue("font chip " + i + " must be focusable", chip.isFocusable());
            assertTrue("font chip " + i + " must be focusableInTouchMode", chip.isFocusableInTouchMode());
        }
    }

    @Test
    public void settingsTabFocusSyncsCheckedButtonAndResetNavigation() {
        DanmakuSettingDialog.SideSheet settings = new DanmakuSettingDialog.SideSheet();
        show(settings);
        DialogDanmakuSettingBinding sb = bindSettings(settings);
        MaterialButtonToggleGroup tabGroup = (MaterialButtonToggleGroup) sb.tabGroup;
        View[] tabs = {sb.tabAppearance, sb.tabTiming, sb.tabDensity, sb.tabDisplay};
        View[] firstControls = {
                sb.appearance.textBoldSwitch,
                sb.timing.timeOffsetSlider,
                sb.density.maxOnScreenSlider,
                sb.display.showScrollSwitch
        };
        assertTrue(sb.tabAppearance.requestFocus());
        assertEquals(sb.tabAppearance.getId(), tabGroup.getCheckedButtonId());
        for (int i = 0; i < tabs.length; i++) {
            if (i > 0) moveIn(sb.getRoot(), View.FOCUS_RIGHT, tabs[i]);
            assertEquals("tab " + i + " checked id", tabs[i].getId(), tabGroup.getCheckedButtonId());
            moveIn(sb.getRoot(), View.FOCUS_UP, sb.reset);
            moveIn(sb.getRoot(), View.FOCUS_DOWN, tabs[i]);
            moveIn(sb.getRoot(), View.FOCUS_DOWN, firstControls[i]);
            moveIn(sb.getRoot(), View.FOCUS_UP, tabs[i]);
        }
        assertSame(sb.tabDisplay, sb.tabDisplay.focusSearch(View.FOCUS_RIGHT));
        assertSame(sb.tabAppearance, sb.tabAppearance.focusSearch(View.FOCUS_LEFT));
    }

    @Test
    public void settingsHighlightKeepsRowPaddingAndSliderValueReadable() {
        DanmakuSettingDialog.SideSheet settings = new DanmakuSettingDialog.SideSheet();
        show(settings);
        var ap = bindSettings(settings).appearance;
        View toggleRow = (View) ap.textBoldSwitch.getParent();
        View valueRow = (View) ap.alphaValue.getParent();
        int togglePadding = toggleRow.getPaddingStart();
        int valuePadding = valueRow.getPaddingEnd();
        assertTrue(togglePadding > 0 && valuePadding > 0);
        assertTrue(ap.textBoldSwitch.requestFocus());
        assertEquals(togglePadding, toggleRow.getPaddingStart());
        assertTrue(ap.alphaSlider.requestFocus());
        assertNotNull("focus outline must surround the slider", ap.alphaSlider.getForeground());
        assertNull("the value header is not a control", valueRow.getForeground());
        assertEquals(togglePadding, toggleRow.getPaddingStart());
        assertEquals(valuePadding, valueRow.getPaddingEnd());
        assertEquals(com.google.android.material.slider.LabelFormatter.LABEL_GONE, ap.alphaSlider.getLabelBehavior());
        assertTrue(ap.alphaValue.isShown());
        assertTrue(ap.textSizeSlider.requestFocus());
        assertNull("old slider must lose its outline", ap.alphaSlider.getForeground());
        assertNotNull(ap.textSizeSlider.getForeground());
        assertEquals(valuePadding, valueRow.getPaddingEnd());
    }

    @Test
    public void settingsKeepFocusedSliderAndHeaderInViewWhenReversingDirection() {
        DanmakuSettingDialog.SideSheet settings = new DanmakuSettingDialog.SideSheet();
        show(settings);
        var sb = bindSettings(settings);
        var ap = sb.appearance;
        NestedScrollView scroll = findScrollView(ap.alphaSlider);
        assertNotNull(scroll);
        assertTrue(ap.styleProjection.performClick());
        ShadowLooper.idleMainLooper();
        assertTrue(scroll.getHeight() > 0 && scroll.getChildAt(0).getHeight() > scroll.getHeight());

        assertTrue(ap.styleProjection.requestFocus());
        pressKey(settings, KeyEvent.KEYCODE_DPAD_DOWN, ap.projectionOffsetXSlider);
        pressKey(settings, KeyEvent.KEYCODE_DPAD_DOWN, ap.projectionOffsetYSlider);
        pressKey(settings, KeyEvent.KEYCODE_DPAD_DOWN, ap.projectionAlphaSlider);
        assertRangeInView(scroll, (View) ap.projectionAlphaValue.getParent(), ap.projectionAlphaSlider);

        // Even if the viewport was scrolled back to the top while a lower slider holds focus,
        // pressing Down must still advance focus and bring the next section cleanly into view.
        scroll.scrollTo(0, 0);
        pressKey(settings, KeyEvent.KEYCODE_DPAD_DOWN, ap.colorDefault);
        assertRangeInView(scroll, sectionLabelBefore(ap.colorChipGroup), ap.colorDefault);

        pressKey(settings, KeyEvent.KEYCODE_DPAD_DOWN, ap.richStyleSwitch);
        pressKey(settings, KeyEvent.KEYCODE_DPAD_UP, ap.colorDefault);
        pressKey(settings, KeyEvent.KEYCODE_DPAD_UP, ap.projectionAlphaSlider);
        // Header and focused slider must be inside the viewport immediately, without waiting on a 250ms scroll animation.
        assertRangeInViewImmediate(scroll, (View) ap.projectionAlphaValue.getParent(), ap.projectionAlphaSlider);
        pressKey(settings, KeyEvent.KEYCODE_DPAD_UP, ap.projectionOffsetYSlider);
        assertRangeInViewImmediate(scroll, (View) ap.projectionOffsetYValue.getParent(), ap.projectionOffsetYSlider);
        pressKey(settings, KeyEvent.KEYCODE_DPAD_UP, ap.projectionOffsetXSlider);
        assertRangeInViewImmediate(scroll, (View) ap.projectionOffsetXValue.getParent(), ap.projectionOffsetXSlider);
        pressKey(settings, KeyEvent.KEYCODE_DPAD_UP, ap.styleProjection);
        assertRangeInViewImmediate(scroll, sectionLabelBefore(ap.styleChipGroup), ap.styleProjection);
        pressKey(settings, KeyEvent.KEYCODE_DPAD_UP, ap.alphaSlider);
        assertRangeInViewImmediate(scroll, (View) ap.alphaValue.getParent(), ap.alphaSlider);
        pressKey(settings, KeyEvent.KEYCODE_DPAD_UP, ap.textSizeSlider);
        pressKey(settings, KeyEvent.KEYCODE_DPAD_UP, ap.textBoldSwitch);
        // Pressing Up from the first row must always reach the tab even if the scroll view is slightly scrolled.
        scroll.scrollTo(0, 80);
        pressKey(settings, KeyEvent.KEYCODE_DPAD_UP, sb.tabAppearance);
        assertEquals(0, scroll.getScrollY());

        // Switching tabs after scrolling must reset scroll position to the top.
        scroll.scrollTo(0, 240);
        assertTrue(sb.tabDensity.performClick());
        ShadowLooper.idleMainLooper();
        assertEquals(0, scroll.getScrollY());
    }

    @Test
    public void dpadDownFromShadowKeepsSelectedColorAfterScrollSettles() {
        DanmakuSettingDialog.SideSheet settings = new DanmakuSettingDialog.SideSheet();
        show(settings);
        var ap = bindSettings(settings).appearance;
        NestedScrollView scroll = findScrollView(ap.shadowAlphaSlider);
        assertNotNull(scroll);
        assertTrue(ap.styleShadow.performClick());
        assertTrue(ap.colorGradient.performClick());
        ShadowLooper.idleMainLooper();
        assertTrue(ap.shadowAlphaSlider.requestFocus());
        idleFor(250);

        pressKey(settings, KeyEvent.KEYCODE_DPAD_DOWN, ap.colorGradient);
        idleFor(32);
        // A trailing scroll correction clips the chip touch target, not its visible face.
        int bottom = contentTop(scroll, ap.colorGradient) + ap.colorGradient.getHeight();
        int viewport = scroll.getHeight() - scroll.getPaddingTop() - scroll.getPaddingBottom();
        scroll.scrollTo(0, bottom - viewport - 1);
        assertEquals(bottom - 1, scroll.getScrollY() + viewport);
        assertSame(ap.colorGradient, scroll.findFocus());
        idleFor(250);

        assertRangeInViewImmediate(scroll, sectionLabelBefore(ap.colorChipGroup), ap.colorGradient);
        pressKey(settings, KeyEvent.KEYCODE_DPAD_DOWN, ap.richStyleSwitch);
        pressKey(settings, KeyEvent.KEYCODE_DPAD_UP, ap.colorGradient);
        pressKey(settings, KeyEvent.KEYCODE_DPAD_UP, ap.shadowAlphaSlider);
    }

    @Test
    public void dpadDownAfterDragKeepsColorWhenViewportReturnsToOldOffset() {
        DanmakuSettingDialog.SideSheet settings = new DanmakuSettingDialog.SideSheet();
        show(settings);
        var ap = bindSettings(settings).appearance;
        NestedScrollView scroll = findScrollView(ap.shadowAlphaSlider);
        assertNotNull(scroll);
        assertTrue(ap.styleShadow.performClick());
        assertTrue(ap.colorGradient.performClick());
        ShadowLooper.idleMainLooper();
        assertTrue(ap.styleShadow.requestFocus());
        scroll.scrollTo(0, contentTop(scroll, ap.shadowAlphaRow) / 3);
        dragToTop(scroll);
        pressKey(settings, KeyEvent.KEYCODE_DPAD_DOWN, ap.shadowAlphaSlider);
        idleFor(250);
        assertRangeInViewImmediate(scroll, ap.shadowAlphaRow, ap.shadowAlphaSlider);
        int previousOffset = scroll.getScrollY();

        pressKey(settings, KeyEvent.KEYCODE_DPAD_DOWN, ap.colorGradient);
        idleFor(250);
        assertTrue(scroll.getScrollY() > previousOffset);

        // A late return to the pre-key offset is not another drag. Only the viewport should move.
        scroll.scrollTo(0, previousOffset);
        assertSame(ap.colorGradient, scroll.findFocus());
        idleFor(250);
        assertRangeInViewImmediate(scroll, sectionLabelBefore(ap.colorChipGroup), ap.colorGradient);
    }

    @Test
    public void dpadDownFromShadowCancelsPendingTouchReleaseReconcile() {
        DanmakuSettingDialog.SideSheet settings = new DanmakuSettingDialog.SideSheet();
        show(settings);
        var ap = bindSettings(settings).appearance;
        NestedScrollView scroll = findScrollView(ap.shadowAlphaSlider);
        assertNotNull(scroll);
        assertTrue(ap.styleShadow.performClick());
        assertTrue(ap.colorGradient.performClick());
        ShadowLooper.idleMainLooper();
        assertTrue(ap.shadowAlphaSlider.requestFocus());
        idleFor(250);

        long now = SystemClock.uptimeMillis();
        MotionEvent down = MotionEvent.obtain(now, now, MotionEvent.ACTION_DOWN, 20f, 20f, 0);
        MotionEvent up = MotionEvent.obtain(now, now + 10, MotionEvent.ACTION_UP, 20f, 20f, 0);
        scroll.dispatchTouchEvent(down);
        scroll.dispatchTouchEvent(up);
        down.recycle();
        up.recycle();

        pressKey(settings, KeyEvent.KEYCODE_DPAD_DOWN, ap.colorGradient);
        idleFor(250);
        assertRangeInViewImmediate(scroll, sectionLabelBefore(ap.colorChipGroup), ap.colorGradient);
    }

    @Test
    public void manualScrollAfterDpadDownStillReconcilesFocusWhenScrolledAway() {
        DanmakuSettingDialog.SideSheet settings = new DanmakuSettingDialog.SideSheet();
        show(settings);
        var ap = bindSettings(settings).appearance;
        NestedScrollView scroll = findScrollView(ap.shadowAlphaSlider);
        assertNotNull(scroll);
        assertTrue(ap.styleShadow.performClick());
        assertTrue(ap.colorGradient.performClick());
        ShadowLooper.idleMainLooper();
        assertTrue(ap.shadowAlphaSlider.requestFocus());
        idleFor(250);

        pressKey(settings, KeyEvent.KEYCODE_DPAD_DOWN, ap.colorGradient);
        idleFor(250);
        assertSame(ap.colorGradient, scroll.findFocus());

        dragToTop(scroll);
        idleFor(250);
        View focus = scroll.findFocus();
        assertNotNull(focus);
        assertNotSame(ap.colorGradient, focus);
        assertFocusedRegionInView(scroll);
    }

    private void dragToTop(NestedScrollView scroll) {
        assertTrue(scroll.getScrollY() > 0);
        long start = SystemClock.uptimeMillis();
        int[] actions = {MotionEvent.ACTION_DOWN, MotionEvent.ACTION_MOVE, MotionEvent.ACTION_MOVE, MotionEvent.ACTION_UP};
        for (int i = 0; i < actions.length; i++) {
            float y = scroll.getHeight() * (0.1f + 0.4f * Math.min(i, 2));
            MotionEvent event = MotionEvent.obtain(start, start + i * 100L, actions[i], 1f, y, 0);
            scroll.dispatchTouchEvent(event);
            event.recycle();
        }
        assertEquals(0, scroll.getScrollY());
    }

    @Test
    public void scrollingAwayFromFocusedControlMovesFocusToVisibleControl() {
        DanmakuSettingDialog.SideSheet settings = new DanmakuSettingDialog.SideSheet();
        show(settings);
        var sb = bindSettings(settings);
        var ap = sb.appearance;
        NestedScrollView scroll = findScrollView(ap.alphaSlider);
        assertNotNull(scroll);
        assertTrue(ap.styleProjection.performClick());
        ShadowLooper.idleMainLooper();
        assertTrue(scroll.getChildAt(0).getHeight() > scroll.getHeight());
        assertTrue(ap.textSizeSlider.requestFocus());
        assertRangeInViewImmediate(scroll, (View) ap.textSizeValue.getParent(), ap.textSizeSlider);

        // A touch drag or mouse wheel scroll moves the viewport without moving focus.
        int maxScroll = scroll.getChildAt(0).getHeight() - scroll.getHeight();
        scroll.scrollTo(0, maxScroll);
        assertSame(ap.textSizeSlider, scroll.findFocus());
        idleFor(250);

        View focus = scroll.findFocus();
        assertNotNull("scrolled panel must keep a focused control", focus);
        assertNotSame("focus must leave the offscreen control", ap.textSizeSlider, focus);
        assertFocusedRegionInView(scroll);
        assertTrue("the panel must stay where the user scrolled", scroll.getScrollY() > 0);
    }

    @Test
    public void scrollThatClipsFocusedRowHeaderMovesFocusToVisibleControl() {
        DanmakuSettingDialog.SideSheet settings = new DanmakuSettingDialog.SideSheet();
        show(settings);
        var sb = bindSettings(settings);
        var ap = sb.appearance;
        NestedScrollView scroll = findScrollView(ap.alphaSlider);
        assertNotNull(scroll);
        assertTrue(ap.styleProjection.performClick());
        ShadowLooper.idleMainLooper();
        assertTrue(ap.textSizeSlider.requestFocus());
        View row = (View) ap.textSizeValue.getParent();
        int rowTop = contentTop(scroll, row);

        scroll.scrollTo(0, rowTop + row.getHeight() / 2);
        assertSame(ap.textSizeSlider, scroll.findFocus());
        idleFor(250);

        View focus = scroll.findFocus();
        assertNotNull(focus);
        assertNotSame(ap.textSizeSlider, focus);
        assertFocusedRegionInView(scroll);
        assertTrue(scroll.getScrollY() >= rowTop + row.getHeight() / 2);
    }

    @Test
    public void contentGrowthAboveFocusedControlKeepsItAndHeaderVisible() {
        DanmakuSettingDialog.SideSheet settings = new DanmakuSettingDialog.SideSheet();
        show(settings);
        var sb = bindSettings(settings);
        var ap = sb.appearance;
        NestedScrollView scroll = findScrollView(ap.alphaSlider);
        assertNotNull(scroll);
        assertTrue(ap.styleProjection.performClick());
        ShadowLooper.idleMainLooper();
        assertTrue(ap.projectionAlphaSlider.requestFocus());
        ShadowLooper.idleMainLooper();
        View row = (View) ap.projectionAlphaValue.getParent();
        assertRangeInViewImmediate(scroll, row, ap.projectionAlphaSlider);

        // Dynamic content above the focused row (extra rows, hint, font re-render) must not push it offscreen.
        int[] viewport = new int[2];
        int[] control = new int[2];
        scroll.getLocationInWindow(viewport);
        ap.projectionAlphaSlider.getLocationInWindow(control);
        int viewportBottom = viewport[1] + scroll.getHeight() - scroll.getPaddingBottom();
        int slack = viewportBottom - (control[1] + ap.projectionAlphaSlider.getHeight());
        int growth = Math.max(0, slack) + 40;

        View firstRow = (View) ap.textBoldSwitch.getParent();
        ViewGroup.MarginLayoutParams params = (ViewGroup.MarginLayoutParams) firstRow.getLayoutParams();
        params.topMargin += growth;
        firstRow.setLayoutParams(params);
        idleFor(250);

        assertRangeInViewImmediate(scroll, row, ap.projectionAlphaSlider);
    }

    @Test
    public void scrollingAwayFromChipGroupKeepsFocusOnSelectedChip() {
        DanmakuSettingDialog.SideSheet settings = new DanmakuSettingDialog.SideSheet();
        show(settings);
        var sb = bindSettings(settings);
        var ap = sb.appearance;
        NestedScrollView scroll = findScrollView(ap.textSizeSlider);
        assertNotNull(scroll);
        ShadowLooper.idleMainLooper();
        assertTrue(ap.textSizeSlider.requestFocus());
        ShadowLooper.idleMainLooper();
        ChipGroup colorGroup = (ChipGroup) ap.colorGradient.getParent();
        ViewGroup appearance = (ViewGroup) colorGroup.getParent();
        View colorLabel = appearance.getChildAt(appearance.indexOfChild(colorGroup) - 1);
        Chip checked = null;
        for (int i = 0; i < colorGroup.getChildCount(); i++) {
            if (colorGroup.getChildAt(i) instanceof Chip chip && chip.isChecked()) checked = chip;
        }
        assertNotNull("color group must have a selected chip", checked);
        int maxScroll = scroll.getChildAt(0).getHeight() - scroll.getHeight();
        int target = Math.max(0, Math.min(maxScroll, contentTop(scroll, colorLabel) - 20));
        scroll.scrollTo(0, target);
        assertSame(ap.textSizeSlider, scroll.findFocus());
        idleFor(250);

        View focus = scroll.findFocus();
        assertSame("nearest visible option group should keep focus on its selected chip", checked, focus);
        assertFocusedRegionInView(scroll);
    }

    private void idleFor(long millis) {
        ((ShadowLooper) Shadow.extract(Looper.getMainLooper())).idleFor(Duration.ofMillis(millis));
        ShadowLooper.idleMainLooper();
    }

    private int contentTop(NestedScrollView scroll, View view) {
        int[] viewport = new int[2];
        int[] location = new int[2];
        scroll.getLocationInWindow(viewport);
        view.getLocationInWindow(location);
        return location[1] - viewport[1] - scroll.getPaddingTop() + scroll.getScrollY();
    }

    private void assertFocusedRegionInView(NestedScrollView scroll) {
        View focus = scroll.findFocus();
        assertNotNull("focused control must stay inside the scroll view", focus);
        assertNotNull(scroll.getChildAt(0));
        assertTrue("focused control must belong to scroll content", isDescendant(focus, scroll.getChildAt(0)));
        View[] region = regionOf(focus);
        assertRangeVisibleImmediate(scroll, region[0], region[1]);
        if (focus instanceof Chip chip) assertTrue("replacement focus must stay on a selected option", chip.isChecked());
    }

    private View[] regionOf(View control) {
        if (control instanceof Slider) {
            ViewGroup parent = (ViewGroup) control.getParent();
            int index = parent.indexOfChild(control);
            if (index > 0) {
                View header = parent.getChildAt(index - 1);
                if (header.getVisibility() == View.VISIBLE) return new View[]{header, control};
            }
            return new View[]{control, control};
        }
        if (control.getParent() instanceof ChipGroup group) {
            ViewGroup parent = (ViewGroup) group.getParent();
            int index = parent.indexOfChild(group);
            if (index > 0) {
                View label = parent.getChildAt(index - 1);
                if (label instanceof TextView && label.getVisibility() == View.VISIBLE) return new View[]{label, control};
            }
            return new View[]{group, control};
        }
        View parent = control.getParent() instanceof View view ? view : control;
        return new View[]{parent, parent};
    }

    private void assertRangeVisibleImmediate(NestedScrollView scroll, View topAnchor, View bottomAnchor) {
        int[] viewport = new int[2];
        int[] header = new int[2];
        int[] control = new int[2];
        scroll.getLocationInWindow(viewport);
        topAnchor.getLocationInWindow(header);
        bottomAnchor.getLocationInWindow(control);
        int viewportTop = viewport[1] + scroll.getPaddingTop();
        int viewportBottom = viewport[1] + scroll.getHeight() - scroll.getPaddingBottom();
        assertTrue("top anchor clipped above viewport: " + header[1] + " < " + viewportTop, header[1] >= viewportTop);
        assertTrue("focused control extends below viewport: " + (control[1] + bottomAnchor.getHeight()) + " > " + viewportBottom, control[1] + bottomAnchor.getHeight() <= viewportBottom);
    }

    private boolean isDescendant(View view, View ancestor) {
        for (ViewParent parent = view.getParent(); parent != null; parent = parent.getParent()) {
            if (parent == ancestor) return true;
        }
        return false;
    }

    private void pressKey(DanmakuSettingDialog.SideSheet settings, int keyCode, View expected) {
        assertTrue(settings.requireDialog().dispatchKeyEvent(new KeyEvent(KeyEvent.ACTION_DOWN, keyCode)));
        settings.requireDialog().dispatchKeyEvent(new KeyEvent(KeyEvent.ACTION_UP, keyCode));
        assertSame(expected, settings.requireDialog().getCurrentFocus());
    }

    private View sectionLabelBefore(ViewGroup group) {
        ViewGroup parent = (ViewGroup) group.getParent();
        return parent.getChildAt(parent.indexOfChild(group) - 1);
    }

    private void assertRangeInView(NestedScrollView scroll, View topAnchor, View bottomAnchor) {
        ShadowLooper.idleMainLooper();
        assertRangeInViewImmediate(scroll, topAnchor, bottomAnchor);
    }

    private void assertRangeInViewImmediate(NestedScrollView scroll, View topAnchor, View bottomAnchor) {
        assertSame(bottomAnchor, scroll.findFocus());
        int[] viewport = new int[2];
        int[] header = new int[2];
        int[] control = new int[2];
        scroll.getLocationInWindow(viewport);
        topAnchor.getLocationInWindow(header);
        bottomAnchor.getLocationInWindow(control);
        int viewportTop = viewport[1] + scroll.getPaddingTop();
        int viewportBottom = viewport[1] + scroll.getHeight() - scroll.getPaddingBottom();
        assertTrue("top anchor clipped above viewport: " + header[1] + " < " + viewportTop, header[1] >= viewportTop);
        assertTrue("focused control extends below viewport: " + (control[1] + bottomAnchor.getHeight()) + " > " + viewportBottom, control[1] + bottomAnchor.getHeight() <= viewportBottom);
    }

    @Test
    public void settingsAppearanceDpadTraversalCoversEveryStyleColorRichAndFontOption() {
        DanmakuSettingDialog.SideSheet settings = new DanmakuSettingDialog.SideSheet();
        Dialog dialog = show(settings);
        DialogDanmakuSettingBinding sb = bindSettings(settings);
        var ap = sb.appearance;

        assertTrue(sb.tabAppearance.requestFocus());
        moveIn(sb.getRoot(), View.FOCUS_DOWN, ap.textBoldSwitch);
        assertNotNull("focused switch row should show focus highlight", ((View) ap.textBoldSwitch.getParent()).getForeground());
        assertSame(ap.textBoldSwitch, ap.textBoldSwitch.focusSearch(View.FOCUS_LEFT));
        assertSame(ap.textBoldSwitch, ap.textBoldSwitch.focusSearch(View.FOCUS_RIGHT));
        moveIn(sb.getRoot(), View.FOCUS_DOWN, ap.textSizeSlider);
        assertNull("unfocused switch row should clear focus highlight", ((View) ap.textBoldSwitch.getParent()).getForeground());
        moveIn(sb.getRoot(), View.FOCUS_UP, ap.textBoldSwitch);
        moveIn(sb.getRoot(), View.FOCUS_DOWN, ap.textSizeSlider);
        moveIn(sb.getRoot(), View.FOCUS_DOWN, ap.alphaSlider);
        moveIn(sb.getRoot(), View.FOCUS_DOWN, ap.styleStroke);

        // Horizontal traversal across all 4 style chips with clamped ends
        moveIn(sb.getRoot(), View.FOCUS_LEFT, ap.styleShadow);
        moveIn(sb.getRoot(), View.FOCUS_LEFT, ap.styleNone);
        assertSame(ap.styleNone, ap.styleNone.focusSearch(View.FOCUS_LEFT));
        assertTrue(ap.styleNone.performClick());
        moveIn(sb.getRoot(), View.FOCUS_DOWN, ap.colorDefault);
        moveIn(sb.getRoot(), View.FOCUS_UP, ap.styleNone);

        // Shadow style exposes shadowAlphaSlider in both directions
        moveIn(sb.getRoot(), View.FOCUS_RIGHT, ap.styleShadow);
        assertTrue(ap.styleShadow.performClick());
        moveIn(sb.getRoot(), View.FOCUS_DOWN, ap.shadowAlphaSlider);
        moveIn(sb.getRoot(), View.FOCUS_DOWN, ap.colorDefault);
        moveIn(sb.getRoot(), View.FOCUS_UP, ap.shadowAlphaSlider);
        moveIn(sb.getRoot(), View.FOCUS_UP, ap.styleShadow);

        // Stroke style exposes strokeWidthSlider in both directions
        moveIn(sb.getRoot(), View.FOCUS_RIGHT, ap.styleStroke);
        assertTrue(ap.styleStroke.performClick());
        moveIn(sb.getRoot(), View.FOCUS_DOWN, ap.strokeWidthSlider);
        moveIn(sb.getRoot(), View.FOCUS_DOWN, ap.colorDefault);
        moveIn(sb.getRoot(), View.FOCUS_UP, ap.strokeWidthSlider);
        moveIn(sb.getRoot(), View.FOCUS_UP, ap.styleStroke);

        // Projection style exposes all 3 projection sliders in both directions
        moveIn(sb.getRoot(), View.FOCUS_RIGHT, ap.styleProjection);
        assertSame(ap.styleProjection, ap.styleProjection.focusSearch(View.FOCUS_RIGHT));
        assertTrue(ap.styleProjection.performClick());
        moveIn(sb.getRoot(), View.FOCUS_DOWN, ap.projectionOffsetXSlider);
        moveIn(sb.getRoot(), View.FOCUS_DOWN, ap.projectionOffsetYSlider);
        moveIn(sb.getRoot(), View.FOCUS_DOWN, ap.projectionAlphaSlider);
        moveIn(sb.getRoot(), View.FOCUS_DOWN, ap.colorDefault);
        moveIn(sb.getRoot(), View.FOCUS_UP, ap.projectionAlphaSlider);
        moveIn(sb.getRoot(), View.FOCUS_UP, ap.projectionOffsetYSlider);
        moveIn(sb.getRoot(), View.FOCUS_UP, ap.projectionOffsetXSlider);
        moveIn(sb.getRoot(), View.FOCUS_UP, ap.styleProjection);
        moveIn(sb.getRoot(), View.FOCUS_UP, ap.alphaSlider);
        moveIn(sb.getRoot(), View.FOCUS_DOWN, ap.styleProjection);

        // Color chips + richStyle OFF skips strength & ratio to fontGroup
        moveIn(sb.getRoot(), View.FOCUS_DOWN, ap.projectionOffsetXSlider);
        moveIn(sb.getRoot(), View.FOCUS_DOWN, ap.projectionOffsetYSlider);
        moveIn(sb.getRoot(), View.FOCUS_DOWN, ap.projectionAlphaSlider);
        moveIn(sb.getRoot(), View.FOCUS_DOWN, ap.colorDefault);
        assertSame(ap.colorDefault, ap.colorDefault.focusSearch(View.FOCUS_LEFT));
        moveIn(sb.getRoot(), View.FOCUS_RIGHT, ap.colorColorful);
        moveIn(sb.getRoot(), View.FOCUS_RIGHT, ap.colorGradient);
        assertSame(ap.colorGradient, ap.colorGradient.focusSearch(View.FOCUS_RIGHT));
        moveIn(sb.getRoot(), View.FOCUS_DOWN, ap.richStyleSwitch);
        assertFalse(ap.richStyleStrengthStatic.isFocusable());
        assertFalse(ap.richStyleStrengthStatic.isFocusableInTouchMode());
        assertFalse(ap.richStyleRatioSlider.isFocusable());
        View defaultFontChip = ap.fontGroup.getChildAt(0);
        assertTrue(dialog.dispatchKeyEvent(new KeyEvent(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_DPAD_DOWN)));
        dialog.dispatchKeyEvent(new KeyEvent(KeyEvent.ACTION_UP, KeyEvent.KEYCODE_DPAD_DOWN));
        assertSame(defaultFontChip, dialog.getCurrentFocus());
        moveIn(sb.getRoot(), View.FOCUS_UP, ap.richStyleSwitch);

        // Turn richStyle ON -> strength chips and ratio slider enter the chain
        ap.richStyleSwitch.performClick();
        assertTrue(ap.richStyleSwitch.isChecked());
        assertTrue(ap.richStyleStrengthLocal.isFocusableInTouchMode());
        moveIn(sb.getRoot(), View.FOCUS_DOWN, ap.richStyleStrengthLocal);
        moveIn(sb.getRoot(), View.FOCUS_LEFT, ap.richStyleStrengthStatic);
        assertSame(ap.richStyleStrengthStatic, ap.richStyleStrengthStatic.focusSearch(View.FOCUS_LEFT));
        moveIn(sb.getRoot(), View.FOCUS_RIGHT, ap.richStyleStrengthLocal);
        moveIn(sb.getRoot(), View.FOCUS_RIGHT, ap.richStyleStrengthEnhanced);
        assertSame(ap.richStyleStrengthEnhanced, ap.richStyleStrengthEnhanced.focusSearch(View.FOCUS_RIGHT));
        moveIn(sb.getRoot(), View.FOCUS_DOWN, ap.richStyleRatioSlider);
        moveIn(sb.getRoot(), View.FOCUS_DOWN, defaultFontChip);
        moveIn(sb.getRoot(), View.FOCUS_UP, ap.richStyleRatioSlider);
        moveIn(sb.getRoot(), View.FOCUS_UP, ap.richStyleStrengthLocal);
    }

    @Test
    public void settingsTimingDensityAndDisplayTraversalSkipsDisabledDensitySliders() {
        DanmakuSettingDialog.SideSheet settings = new DanmakuSettingDialog.SideSheet();
        show(settings);
        DialogDanmakuSettingBinding sb = bindSettings(settings);

        // Timing tab
        assertTrue(sb.tabTiming.requestFocus());
        moveIn(sb.getRoot(), View.FOCUS_DOWN, sb.timing.timeOffsetSlider);
        moveIn(sb.getRoot(), View.FOCUS_DOWN, sb.timing.durationSlider);
        moveIn(sb.getRoot(), View.FOCUS_DOWN, sb.timing.fixedDurationSlider);
        assertSame(sb.timing.fixedDurationSlider, sb.timing.fixedDurationSlider.focusSearch(View.FOCUS_DOWN));
        moveIn(sb.getRoot(), View.FOCUS_UP, sb.timing.durationSlider);
        moveIn(sb.getRoot(), View.FOCUS_UP, sb.timing.timeOffsetSlider);
        moveIn(sb.getRoot(), View.FOCUS_UP, sb.tabTiming);

        // Display tab: traverse all 7 switches and disable scroll, reverse, top
        assertTrue(sb.tabDisplay.requestFocus());
        View[] displaySwitches = {
                sb.display.showScrollSwitch, sb.display.showTopSwitch, sb.display.showBottomSwitch,
                sb.display.showReverseSwitch, sb.display.showPositionedSwitch, sb.display.showSubtitleSwitch,
                sb.display.showSpecialSwitch
        };
        for (View sw : displaySwitches) {
            moveIn(sb.getRoot(), View.FOCUS_DOWN, sw);
            assertSame(sw, sw.focusSearch(View.FOCUS_LEFT));
            assertSame(sw, sw.focusSearch(View.FOCUS_RIGHT));
        }
        assertSame(sb.display.showSpecialSwitch, sb.display.showSpecialSwitch.focusSearch(View.FOCUS_DOWN));
        sb.display.showScrollSwitch.performClick();
        sb.display.showReverseSwitch.performClick();
        sb.display.showTopSwitch.performClick();
        assertFalse(sb.display.showScrollSwitch.isChecked());
        assertFalse(sb.display.showReverseSwitch.isChecked());
        assertFalse(sb.display.showTopSwitch.isChecked());

        // Density tab: disabled maxScrollLinesSlider and maxTopLinesSlider are non-focusable and skipped
        assertTrue(sb.tabDensity.requestFocus());
        assertFalse(sb.density.maxScrollLinesSlider.isFocusable());
        assertFalse(sb.density.maxScrollLinesSlider.isFocusableInTouchMode());
        assertFalse(sb.density.maxTopLinesSlider.isFocusable());
        assertFalse(sb.density.maxTopLinesSlider.isFocusableInTouchMode());
        assertTrue(sb.density.maxBottomLinesSlider.isFocusable());
        assertTrue(sb.density.maxBottomLinesSlider.isFocusableInTouchMode());
        moveIn(sb.getRoot(), View.FOCUS_DOWN, sb.density.maxOnScreenSlider);
        moveIn(sb.getRoot(), View.FOCUS_DOWN, sb.density.scrollAreaSlider);
        moveIn(sb.getRoot(), View.FOCUS_DOWN, sb.density.scrollGapSlider);
        moveIn(sb.getRoot(), View.FOCUS_DOWN, sb.density.lineSpacingSlider);
        moveIn(sb.getRoot(), View.FOCUS_DOWN, sb.density.maxBottomLinesSlider);
        assertSame(sb.density.maxBottomLinesSlider, sb.density.maxBottomLinesSlider.focusSearch(View.FOCUS_DOWN));
        moveIn(sb.getRoot(), View.FOCUS_UP, sb.density.lineSpacingSlider);
    }

    private void dispatchOutsideTap(Dialog dialog) {
        MotionEvent down = MotionEvent.obtain(0, 0, MotionEvent.ACTION_DOWN, 10, 10, 0);
        MotionEvent up = MotionEvent.obtain(0, 10, MotionEvent.ACTION_UP, 10, 10, 0);
        try {
            dialog.dispatchTouchEvent(down);
            dialog.dispatchTouchEvent(up);
        } finally {
            down.recycle();
            up.recycle();
        }
        ShadowLooper.idleMainLooper();
    }

    private NestedScrollView findScrollView(View view) {
        for (android.view.ViewParent p = view.getParent(); p != null; p = p.getParent()) {
            if (p instanceof NestedScrollView) return (NestedScrollView) p;
        }
        return null;
    }

    private void assertBackCloses(Dialog dialog) {
        dialog.dispatchKeyEvent(new KeyEvent(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_BACK));
        dialog.dispatchKeyEvent(new KeyEvent(KeyEvent.ACTION_UP, KeyEvent.KEYCODE_BACK));
        ShadowLooper.idleMainLooper();
        assertFalse(dialog.isShowing());
    }

    private void move(int direction, View expected) {
        moveIn(binding.getRoot(), direction, expected);
    }

    private void moveIn(View root, int direction, View expected) {
        View focus = root.findFocus();
        assertNotNull("No focused view before moving " + direction, focus);
        assertSame(expected, focus.focusSearch(direction));
        assertTrue(expected.requestFocus());
    }
}
