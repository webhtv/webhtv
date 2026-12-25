package com.fongmi.android.tv.ui.dialog;

import android.content.res.ColorStateList;
import android.graphics.Rect;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.InsetDrawable;
import android.os.SystemClock;
import android.view.KeyEvent;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.ViewParent;
import android.widget.CompoundButton;
import android.widget.TextView;

import androidx.annotation.Nullable;
import androidx.core.widget.NestedScrollView;
import androidx.media3.ui.danmaku.DanmakuConfig;

import com.fongmi.android.tv.R;
import com.fongmi.android.tv.databinding.DialogDanmakuSettingBinding;
import com.fongmi.android.tv.player.PlayerManager;
import com.fongmi.android.tv.setting.DanmakuSetting;
import com.fongmi.android.tv.utils.ResUtil;
import com.fongmi.android.tv.utils.SliderUtil;
import com.fongmi.android.tv.utils.Util;
import com.google.android.material.button.MaterialButton;
import com.google.android.material.button.MaterialButtonToggleGroup;
import com.google.android.material.chip.Chip;
import com.google.android.material.chip.ChipGroup;
import com.google.android.material.slider.Slider;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.function.Consumer;
import java.util.function.Function;
import java.util.function.IntConsumer;
import java.util.function.IntFunction;
import java.util.function.IntUnaryOperator;
import java.util.function.LongConsumer;

final class DanmakuSettingPanel {

    private static final ColorStateList TAB_ACTIVE = ColorStateList.valueOf(0xFFB9C6FF);
    private static final ColorStateList TAB_INACTIVE = ColorStateList.valueOf(0x99FFFFFF);
    private static final ColorStateList SLIDER_ACTIVE = ColorStateList.valueOf(0xCC6F86E8);
    private static final ColorStateList SLIDER_ACTIVE_FOCUSED = ColorStateList.valueOf(0xFF9FB2FF);
    private static final ColorStateList SLIDER_INACTIVE = ColorStateList.valueOf(0x24FFFFFF);
    private static final ColorStateList SLIDER_THUMB_FOCUSED = ColorStateList.valueOf(0xFFFFFFFF);
    private static final ColorStateList SLIDER_HALO = ColorStateList.valueOf(0x226F86E8);
    private static final ColorStateList SLIDER_HALO_FOCUSED = ColorStateList.valueOf(0x55FFFFFF);
    private static final ColorStateList FOCUS_FILL = focusColors(0xCC5955A5, 0xA83A7088, 0x2EFFFFFF);
    private static final ColorStateList FOCUS_STROKE = focusColors(0xFFFFFFFF, 0xCC73DDF7, 0x2EFFFFFF);

    private static ColorStateList focusColors(int focused, int selected, int normal) {
        return new ColorStateList(new int[][]{{android.R.attr.state_focused}, {android.R.attr.state_selected}, {}},
                new int[]{focused, selected, normal});
    }

    private final DialogDanmakuSettingBinding binding;
    @Nullable private final PlayerManager player;
    private final DanmakuFontSelector fontSelector;
    private final LongConsumer timeOffsetListener = this::onTimeOffsetChanged;
    private final View.OnLayoutChangeListener fontGroupLayoutListener = (v, l, t, r, b, ol, ot, or, ob) -> updateFontGroupFocusNavigation();
    private int currentTab;
    private boolean released;
    private final Runnable applyRichRatio = this::applyConfig;
    private boolean listenerRegistered;
    private boolean fontLayoutListenerRegistered;
    private boolean richRatioPending;
    private Runnable pendingEnsureVisible;
    private static final int SCROLL_SETTLE_DELAY_MS = 100;
    private static final int DPAD_SCROLL_SETTLE_MS = 200;

    private final Map<View, View[]> focusRegions = new LinkedHashMap<>();
    @Nullable private NestedScrollView scrollContainer;
    @Nullable private View scrollContent;
    private boolean scrollTouchActive;
    private boolean scrollTouchMoved;
    private int scrollAdjustmentDepth;
    @Nullable private View dpadFocusedControl;
    private long dpadNavigateUptimeMs;
    private final Runnable reconcileScrollFocus = this::reconcileScrollFocus;
    private final Runnable reconcileLayoutFocus = this::reconcileLayoutFocus;
    private final View.OnTouchListener scrollTouchListener = (view, event) -> {
        switch (event.getActionMasked()) {
            case MotionEvent.ACTION_DOWN:
                scrollTouchActive = true;
                scrollTouchMoved = false;
                break;
            case MotionEvent.ACTION_MOVE:
                scrollTouchActive = true;
                break;
            case MotionEvent.ACTION_UP:
            case MotionEvent.ACTION_CANCEL:
                scrollTouchActive = false;
                if (scrollTouchMoved) {
                    scrollTouchMoved = false;
                    scheduleScrollReconcile();
                }
                break;
            default:
                break;
        }
        return false;
    };
    private final View.OnLayoutChangeListener scrollLayoutListener = (view, left, top, right, bottom, oldLeft, oldTop, oldRight, oldBottom) -> {
        if (released || (left == oldLeft && top == oldTop && right == oldRight && bottom == oldBottom)) return;
        cancelScrollReconcile();
        scheduleLayoutReconcile();
    };

    DanmakuSettingPanel(DialogDanmakuSettingBinding binding, @Nullable PlayerManager player) {
        this(binding, player, null);
    }

    DanmakuSettingPanel(DialogDanmakuSettingBinding binding, @Nullable PlayerManager player, @Nullable DanmakuFontSelector fontSelector) {
        this.binding = binding;
        this.player = player;
        this.fontSelector = fontSelector != null ? fontSelector : new DanmakuFontSelector(null, this::onFontSelected);
    }

    void bind() {
        released = false;
        if (Util.isLeanback()) {
            configureScrollContainer();
            fontSelector.setOnRenderedListener(this::onFontsRendered);
        }
        bindAppearance();
        bindTiming();
        bindDensity();
        bindDisplay();
        bindTabs();
        applySheetColors();
        if (Util.isLeanback()) {
            bindTvFocusEnhancements();
            if (!fontLayoutListenerRegistered) {
                fontLayoutListenerRegistered = true;
                binding.appearance.fontGroup.addOnLayoutChangeListener(fontGroupLayoutListener);
            }
        }
        showTab(0);
        binding.tabAppearance.requestFocus();
        binding.reset.setOnClickListener(this::onReset);
        binding.reset.setOnLongClickListener(this::onResetLong);
        if (isPlayerAvailable() && !listenerRegistered) {
            listenerRegistered = true;
            player.addDanmakuTimeOffsetListener(timeOffsetListener);
        }
    }

    void release() {
        if (released) return;
        if (richRatioPending) applyConfig();
        released = true;
        if (fontLayoutListenerRegistered) {
            fontLayoutListenerRegistered = false;
            binding.appearance.fontGroup.removeOnLayoutChangeListener(fontGroupLayoutListener);
        }
        NestedScrollView scrollView = findScrollView();
        if (scrollView != null) clearPendingScroll(scrollView);
        clearScrollTracking();
        if (listenerRegistered && player != null) {
            listenerRegistered = false;
            player.removeDanmakuTimeOffsetListener(timeOffsetListener);
        }
        fontSelector.release();
    }

    void onFontSelected(String fontKey) {
        if (released) return;
        DanmakuSetting.putFontKey(fontKey);
        applyConfig();
    }

    private void bindAppearance() {
        var appearance = binding.appearance;
        setupSwitch(appearance.textBoldSwitch, DanmakuSetting.isTextBold(), DanmakuSetting::putTextBold);
        setupFloat(appearance.textSizeSlider, appearance.textSizeValue, DanmakuSetting.getTextScale(), "%.1f", DanmakuSetting::putTextScale);
        setupFloat(appearance.alphaSlider, appearance.alphaValue, DanmakuSetting.getTransparency(), "%.2f", DanmakuSetting::putTransparency);
        setupFloat(appearance.shadowAlphaSlider, appearance.shadowAlphaValue, DanmakuSetting.getShadowTransparency(), "%.2f", DanmakuSetting::putShadowTransparency);
        setupFloat(appearance.strokeWidthSlider, appearance.strokeWidthValue, DanmakuSetting.getStrokeWidthMultiplier(), "%.2f", DanmakuSetting::putStrokeWidthMultiplier);
        setupFloat(appearance.projectionOffsetXSlider, appearance.projectionOffsetXValue, DanmakuSetting.getProjectionOffsetX(), "%.2f", DanmakuSetting::putProjectionOffsetX);
        setupFloat(appearance.projectionOffsetYSlider, appearance.projectionOffsetYValue, DanmakuSetting.getProjectionOffsetY(), "%.2f", DanmakuSetting::putProjectionOffsetY);
        setupFloat(appearance.projectionAlphaSlider, appearance.projectionAlphaValue, DanmakuSetting.getProjectionTransparency(), "%.2f", DanmakuSetting::putProjectionTransparency);
        setupChoice(DanmakuSetting.getStyleMode(), this::styleChipForMode, this::styleModeForChip, this::onStyleModeChanged, appearance.styleNone, appearance.styleShadow, appearance.styleStroke, appearance.styleProjection);
        setupChoice(DanmakuSetting.getColorMode(), this::colorChipForMode, this::colorModeForChip, this::onColorModeChanged, appearance.colorDefault, appearance.colorColorful, appearance.colorGradient);
        setupSwitch(appearance.richStyleSwitch, DanmakuSetting.isRichStyleEnabled(), DanmakuSetting::putRichStyleEnabled, this::updateRichStyleControls);
        setupChoice(DanmakuSetting.getRichStyleStrength(), this::richStyleStrengthChipForMode, this::richStyleStrengthModeForChip, this::onRichStyleStrengthChanged, appearance.richStyleStrengthStatic, appearance.richStyleStrengthLocal, appearance.richStyleStrengthEnhanced);
        setupInt(appearance.richStyleRatioSlider, appearance.richStyleRatioValue, DanmakuSetting.getRichStyleRatio(), this::percentText, DanmakuSetting::putRichStyleRatio);
        updateStyleSubSettings(DanmakuSetting.getStyleMode());
        updateColorOverrideHint(DanmakuSetting.getColorMode());
        updateRichStyleControls();
        fontSelector.bind(appearance.fontGroup, DanmakuSetting.getFontKey());
    }

    private void bindTiming() {
        var timing = binding.timing;
        setupTimeOffset(timing.timeOffsetSlider, timing.timeOffsetValue, getPlayerTimeOffsetMs());
        setupMs(timing.durationSlider, timing.durationValue, DanmakuSetting.getDurationMs(), DanmakuSetting::putDurationMs);
        setupMs(timing.fixedDurationSlider, timing.fixedDurationValue, DanmakuSetting.getFixedDurationMs(), DanmakuSetting::putFixedDurationMs);
    }

    private void setupTimeOffset(Slider slider, TextView label, long initialMs) {
        bindRowHighlight(slider, (View) label.getParent());
        Function<Float, String> formatter = value -> String.format(Locale.getDefault(), "%.1fs", value / 1000f);
        float clamped = SliderUtil.snap(slider, initialMs);
        slider.clearOnChangeListeners();
        slider.setLabelFormatter(formatter::apply);
        SliderUtil.setValue(slider, clamped);
        label.setText(formatter.apply(clamped));
        slider.addOnChangeListener((source, value, fromUser) -> {
            if (!fromUser || released) return;
            label.setText(formatter.apply(value));
            if (isPlayerAvailable()) player.setDanmakuTimeOffsetMs((long) value);
        });
    }

    private void onTimeOffsetChanged(long offsetMs) {
        if (released) return;
        Slider slider = binding.timing.timeOffsetSlider;
        float clamped = SliderUtil.snap(slider, offsetMs);
        SliderUtil.setValue(slider, clamped);
        binding.timing.timeOffsetValue.setText(String.format(Locale.getDefault(), "%.1fs", clamped / 1000f));
    }

    private long getPlayerTimeOffsetMs() {
        return isPlayerAvailable() ? player.getDanmakuTimeOffsetMs() : 0L;
    }

    private boolean isPlayerAvailable() {
        return player != null && !player.isReleased();
    }

    private void bindDensity() {
        var density = binding.density;
        setupInt(density.maxOnScreenSlider, density.maxOnScreenValue, DanmakuSetting.getMaxOnScreen(), String::valueOf, DanmakuSetting::putMaxOnScreen);
        setupFloat(density.scrollAreaSlider, density.scrollAreaValue, DanmakuSetting.getScrollAreaRatio(), "%.2f", DanmakuSetting::putScrollAreaRatio);
        setupFloat(density.scrollGapSlider, density.scrollGapValue, DanmakuSetting.getScrollGapRatio(), "%.1f", DanmakuSetting::putScrollGapRatio);
        setupFloat(density.lineSpacingSlider, density.lineSpacingValue, DanmakuSetting.getLineSpacing(), "%.1f", DanmakuSetting::putLineSpacing);
        setupInt(density.maxScrollLinesSlider, density.maxScrollLinesValue, DanmakuSetting.getMaxScrollLines(), this::linesText, DanmakuSetting::putMaxScrollLines);
        setupInt(density.maxTopLinesSlider, density.maxTopLinesValue, DanmakuSetting.getMaxTopLines(), this::linesText, DanmakuSetting::putMaxTopLines);
        setupInt(density.maxBottomLinesSlider, density.maxBottomLinesValue, DanmakuSetting.getMaxBottomLines(), this::linesText, DanmakuSetting::putMaxBottomLines);
        updateDependentControls();
    }

    private void bindDisplay() {
        var display = binding.display;
        setupSwitch(display.showScrollSwitch, DanmakuSetting.isShowScroll(), DanmakuSetting::putShowScroll, this::updateDependentControls);
        setupSwitch(display.showTopSwitch, DanmakuSetting.isShowTop(), DanmakuSetting::putShowTop, this::updateDependentControls);
        setupSwitch(display.showBottomSwitch, DanmakuSetting.isShowBottom(), DanmakuSetting::putShowBottom, this::updateDependentControls);
        setupSwitch(display.showReverseSwitch, DanmakuSetting.isShowReverse(), DanmakuSetting::putShowReverse, this::updateDependentControls);
        setupSwitch(display.showPositionedSwitch, DanmakuSetting.isShowPositioned(), DanmakuSetting::putShowPositioned, null);
        setupSwitch(display.showSubtitleSwitch, DanmakuSetting.isShowSubtitle(), DanmakuSetting::putShowSubtitle, null);
        setupSwitch(display.showSpecialSwitch, DanmakuSetting.isShowSpecial(), DanmakuSetting::putShowSpecial, null);
    }

    private void bindTabs() {
        TextView[] tabs = {binding.tabAppearance, binding.tabTiming, binding.tabDensity, binding.tabDisplay};
        for (int i = 0; i < tabs.length; i++) {
            int index = i;
            tabs[i].setOnClickListener(view -> showTab(index));
            tabs[i].setOnFocusChangeListener((view, focused) -> {
                if (focused) showTab(index);
            });
        }
    }

    private void applySheetColors() {
        tintText(binding.getRoot());
        if (!Util.isLeanback()) return;
        styleButtons(binding.reset, binding.tabAppearance, binding.tabTiming, binding.tabDensity, binding.tabDisplay);
        styleChoiceChips(binding.appearance.styleChipGroup);
        styleChoiceChips(binding.appearance.colorChipGroup);
        styleChoiceChips(binding.appearance.richStyleStrengthGroup);
    }

    private void tintText(View view) {
        if (view == binding.reset || view == binding.tabAppearance || view == binding.tabTiming || view == binding.tabDensity || view == binding.tabDisplay || view == binding.appearance.fontGroup) return;
        if (view instanceof MaterialButton || view instanceof Chip) return;
        if (view instanceof Slider slider) tintSliderFocused(slider, Util.isLeanback() && slider.isFocused());
        if (view instanceof TextView) ((TextView) view).setTextColor(ResUtil.getColor(R.color.white_90));
        if (view instanceof ViewGroup) {
            ViewGroup group = (ViewGroup) view;
            for (int i = 0; i < group.getChildCount(); i++) tintText(group.getChildAt(i));
        }
    }

    private void tintSliderFocused(Slider slider, boolean focused) {
        slider.setTrackActiveTintList(focused ? SLIDER_ACTIVE_FOCUSED : SLIDER_ACTIVE);
        slider.setTrackInactiveTintList(SLIDER_INACTIVE);
        slider.setThumbTintList(focused ? SLIDER_THUMB_FOCUSED : SLIDER_ACTIVE);
        slider.setHaloTintList(focused ? SLIDER_HALO_FOCUSED : SLIDER_HALO);
    }


    private boolean onResetLong(View view) {
        resetAll();
        return true;
    }

    private void onReset(View view) {
        switch (currentTab) {
            case 0 -> resetAppearance();
            case 1 -> resetTiming();
            case 2 -> resetDensity();
            case 3 -> resetDisplay();
        }
    }

    private void resetAppearance() {
        DanmakuSetting.resetAppearance();
        bindAppearance();
        applyConfig();
    }

    private void resetTiming() {
        DanmakuSetting.resetTiming();
        if (isPlayerAvailable()) player.setDanmakuTimeOffsetMs(0L);
        bindTiming();
        applyConfig();
    }

    private void resetDensity() {
        DanmakuSetting.resetDensity();
        bindDensity();
        applyConfig();
    }

    private void resetDisplay() {
        DanmakuSetting.resetDisplay();
        bindDisplay();
        updateDependentControls();
        applyConfig();
    }

    private void resetAll() {
        DanmakuSetting.resetAppearance();
        DanmakuSetting.resetTiming();
        if (isPlayerAvailable()) player.setDanmakuTimeOffsetMs(0L);
        DanmakuSetting.resetDensity();
        DanmakuSetting.resetDisplay();
        bindAppearance();
        bindTiming();
        bindDensity();
        bindDisplay();
        updateDependentControls();
        applyConfig();
    }

    private void showTab(int index) {
        View[] roots = {binding.appearance.getRoot(), binding.timing.getRoot(), binding.density.getRoot(), binding.display.getRoot()};
        TextView[] tabs = {binding.tabAppearance, binding.tabTiming, binding.tabDensity, binding.tabDisplay};
        for (int i = 0; i < roots.length; i++) roots[i].setVisibility(visibleIf(index == i));
        for (int i = 0; i < tabs.length; i++) tabs[i].setSelected(index == i);
        View tabGroup = binding.tabGroup;
        if (tabGroup instanceof MaterialButtonToggleGroup toggleGroup) {
            int tabId = tabs[index].getId();
            if (toggleGroup.getCheckedButtonId() != tabId) toggleGroup.check(tabId);
        }
        currentTab = index;
        if (Util.isLeanback()) for (int i = 0; i < tabs.length; i++) tabs[i].setTextColor(index == i ? TAB_ACTIVE : TAB_INACTIVE);
        binding.reset.setNextFocusDownId(tabs[index].getId());
        NestedScrollView scrollView = findScrollView();
        if (scrollView != null && !scrollView.hasFocus()) {
            clearDpadNavigation();
            cancelScrollReconcile();
            clearPendingScroll(scrollView);
            snapScrollTo(scrollView, 0);
        }
    }

    private void updateStyleSubSettings(int mode) {
        var appearance = binding.appearance;
        applyVisible(mode == DanmakuConfig.STYLE_SHADOW, appearance.shadowAlphaRow, appearance.shadowAlphaSlider);
        applyVisible(mode == DanmakuConfig.STYLE_STROKE, appearance.strokeWidthRow, appearance.strokeWidthSlider);
        applyVisible(mode == DanmakuConfig.STYLE_PROJECTION, appearance.projectionOffsetXRow, appearance.projectionOffsetXSlider, appearance.projectionOffsetYRow, appearance.projectionOffsetYSlider, appearance.projectionAlphaRow, appearance.projectionAlphaSlider);
    }

    private void applyVisible(boolean visible, View... views) {
        int visibility = visibleIf(visible);
        for (View view : views) view.setVisibility(visibility);
    }

    private void updateColorOverrideHint(int mode) {
        binding.appearance.colorOverrideHint.setVisibility(visibleIf(mode != DanmakuConfig.COLOR_MODE_DEFAULT));
    }

    private void onStyleModeChanged(int mode) {
        DanmakuSetting.putStyleMode(mode);
        updateStyleSubSettings(mode);
        updateAppearanceFocusNavigation();
    }

    private void onColorModeChanged(int mode) {
        DanmakuSetting.putColorMode(mode);
        updateColorOverrideHint(mode);
        updateAppearanceFocusNavigation();
    }

    private void updateRichStyleControls() {
        var appearance = binding.appearance;
        boolean enabled = DanmakuSetting.isRichStyleEnabled();
        float alpha = enabled ? 1f : 0.38f;
        if (!enabled && (appearance.richStyleStrengthGroup.hasFocus() || appearance.richStyleRatioSlider.hasFocus())) {
            appearance.richStyleSwitch.requestFocus();
        }
        appearance.richStyleStrengthLabel.setAlpha(alpha);
        appearance.richStyleStrengthGroup.setAlpha(alpha);
        appearance.richStyleStrengthGroup.setEnabled(enabled);
        appearance.richStyleStrengthGroup.setDescendantFocusability(enabled ? ViewGroup.FOCUS_AFTER_DESCENDANTS : ViewGroup.FOCUS_BLOCK_DESCENDANTS);
        applyChoiceEnabled(enabled, appearance.richStyleStrengthStatic, appearance.richStyleStrengthLocal, appearance.richStyleStrengthEnhanced);
        appearance.richStyleRatioRow.setAlpha(alpha);
        appearance.richStyleRatioSlider.setAlpha(alpha);
        appearance.richStyleRatioSlider.setEnabled(enabled);
        appearance.richStyleRatioSlider.setFocusable(enabled);
        appearance.richStyleRatioSlider.setFocusableInTouchMode(enabled && Util.isLeanback());
        updateAppearanceFocusNavigation();
    }

    private void onRichStyleStrengthChanged(int strength) {
        DanmakuSetting.putRichStyleStrength(strength);
        updateAppearanceFocusNavigation();
    }

    private void applyChoiceEnabled(boolean enabled, TextView... choices) {
        for (TextView choice : choices) {
            choice.setEnabled(enabled);
            choice.setClickable(enabled);
            choice.setFocusable(enabled);
            choice.setFocusableInTouchMode(enabled && Util.isLeanback());
        }
    }

    private void updateDependentControls() {
        var density = binding.density;
        applyEnabled(density.maxScrollLinesRow, density.maxScrollLinesSlider, DanmakuSetting.isShowScroll() || DanmakuSetting.isShowReverse());
        applyEnabled(density.maxTopLinesRow, density.maxTopLinesSlider, DanmakuSetting.isShowTop());
        applyEnabled(density.maxBottomLinesRow, density.maxBottomLinesSlider, DanmakuSetting.isShowBottom());
        updateDensityFocusNavigation();
    }

    private void applyEnabled(View row, Slider slider, boolean enabled) {
        row.setAlpha(enabled ? 1f : 0.38f);
        slider.setEnabled(enabled);
        if (!Util.isLeanback()) return;
        if (!enabled && slider.hasFocus()) binding.density.lineSpacingSlider.requestFocus();
        slider.setAlpha(enabled ? 1f : 0.38f);
        slider.setFocusable(enabled);
        slider.setFocusableInTouchMode(enabled);
    }

    private void configureScrollContainer() {
        NestedScrollView scrollView = findScrollView();
        if (scrollView == null) return;
        scrollView.setFocusable(false);
        scrollView.setFocusableInTouchMode(false);
        scrollView.setDescendantFocusability(ViewGroup.FOCUS_AFTER_DESCENDANTS);
        scrollView.setSmoothScrollingEnabled(false);
        scrollTouchActive = false;
        scrollTouchMoved = false;
        if (scrollContainer != scrollView) {
            if (scrollContainer != null) {
                scrollContainer.setOnScrollChangeListener((NestedScrollView.OnScrollChangeListener) null);
                scrollContainer.setOnTouchListener(null);
                scrollContainer.removeOnLayoutChangeListener(scrollLayoutListener);
            }
            if (scrollContent != null) scrollContent.removeOnLayoutChangeListener(scrollLayoutListener);
        }
        scrollContainer = scrollView;
        scrollContent = scrollView.getChildCount() > 0 ? scrollView.getChildAt(0) : null;
        scrollView.setOnScrollChangeListener((NestedScrollView.OnScrollChangeListener) (v, scrollX, scrollY, oldScrollX, oldScrollY) -> {
            if (scrollY == oldScrollY || scrollAdjustmentDepth > 0) return;
            if (scrollTouchActive) {
                scrollTouchMoved = true;
                clearDpadNavigation();
                clearPendingScroll(scrollView);
                scheduleScrollReconcile();
                return;
            }
            if (shouldKeepDpadFocusAfterScroll(scrollView)) {
                cancelScrollReconcile();
                scheduleLayoutReconcile();
                return;
            }
            clearDpadNavigation();
            clearPendingScroll(scrollView);
            scheduleScrollReconcile();
        });
        scrollView.setOnTouchListener(scrollTouchListener);
        scrollView.removeOnLayoutChangeListener(scrollLayoutListener);
        scrollView.addOnLayoutChangeListener(scrollLayoutListener);
        if (scrollContent != null) {
            scrollContent.removeOnLayoutChangeListener(scrollLayoutListener);
            scrollContent.addOnLayoutChangeListener(scrollLayoutListener);
        }
    }

    private void clearScrollTracking() {
        if (scrollContainer != null) {
            scrollContainer.setOnScrollChangeListener((NestedScrollView.OnScrollChangeListener) null);
            scrollContainer.setOnTouchListener(null);
            scrollContainer.removeCallbacks(reconcileScrollFocus);
            scrollContainer.removeCallbacks(reconcileLayoutFocus);
            scrollContainer.removeOnLayoutChangeListener(scrollLayoutListener);
        }
        if (scrollContent != null) scrollContent.removeOnLayoutChangeListener(scrollLayoutListener);
        scrollContainer = null;
        scrollContent = null;
        scrollTouchActive = false;
        scrollTouchMoved = false;
        scrollAdjustmentDepth = 0;
        clearDpadNavigation();
        focusRegions.clear();
    }

    @Nullable
    private NestedScrollView findScrollView() {
        for (ViewParent parent = binding.appearance.getRoot().getParent(); parent != null; parent = parent.getParent()) {
            if (parent instanceof NestedScrollView scrollView) return scrollView;
        }
        return null;
    }

    private void styleButtons(TextView... buttons) {
        for (TextView view : buttons) {
            if (!(view instanceof MaterialButton button)) continue;
            button.setBackgroundTintList(focusColors(0xCC5955A5, 0x595B7FFF, view == binding.reset ? 0x33FFFFFF : 0x1AFFFFFF));
            button.setStrokeColor(FOCUS_STROKE);
            button.setStrokeWidth(ResUtil.dp2px(2));
        }
    }

    private void styleChoiceChips(ViewGroup group) {
        View topAnchor = topAnchorForGroup(group);
        focusRegions.entrySet().removeIf(entry -> entry.getKey().getParent() == null);
        for (int i = 0; i < group.getChildCount(); i++) {
            if (!(group.getChildAt(i) instanceof Chip chip)) continue;
            chip.setChipBackgroundColor(FOCUS_FILL);
            chip.setChipStrokeColor(FOCUS_STROKE);
            chip.setTextColor(0xFFF5F8FF);
            chip.setCheckedIconTint(ColorStateList.valueOf(0xFFFFFFFF));
            chip.setChipStrokeWidth(ResUtil.dp2px(chip.isFocused() ? 2 : 1));
            focusRegions.put(chip, new View[]{topAnchor, chip});
            chip.setOnFocusChangeListener((v, focused) -> {
                chip.setChipStrokeWidth(ResUtil.dp2px(focused ? 2 : 1));
                if (focused) ensureVisible(topAnchor, chip);
            });
            bindScrollAwareDpad(chip, topAnchor, chip);
        }
    }

    private View topAnchorForGroup(ViewGroup group) {
        if (!(group.getParent() instanceof ViewGroup parent)) return group;
        int index = parent.indexOfChild(group);
        if (index > 0) {
            View previous = parent.getChildAt(index - 1);
            if (previous instanceof TextView && previous.getVisibility() == View.VISIBLE) return previous;
        }
        return group;
    }

    private void bindTvFocusEnhancements() {
        var timing = binding.timing;
        bindRows(binding.tabTiming, timing.timeOffsetSlider, timing.durationSlider, timing.fixedDurationSlider);
        var display = binding.display;
        bindRows(binding.tabDisplay, display.showScrollSwitch, display.showTopSwitch, display.showBottomSwitch,
                display.showReverseSwitch, display.showPositionedSwitch, display.showSubtitleSwitch, display.showSpecialSwitch);
    }

    private void bindRowHighlight(View control, View row) {
        if (!Util.isLeanback()) return;
        if (control instanceof Slider slider) {
            // The header already contains the value. A floating label obscures the title at the minimum.
            slider.setLabelBehavior(com.google.android.material.slider.LabelFormatter.LABEL_GONE);
        }
        View target = control instanceof Slider ? control : row;
        focusRegions.put(control, new View[]{row, target});
        control.setOnFocusChangeListener((view, focused) -> {
            if (view instanceof Slider slider) tintSliderFocused(slider, focused);
            // A slider's row is its header. Keep it visible, but outline the slider itself.
            target.setForeground(focused ? createRowFocusDrawable(target) : null);
            if (focused) ensureVisible(row, target);
        });
        bindScrollAwareDpad(control, row, control instanceof Slider ? control : row);
    }

    private void bindScrollAwareDpad(View control, View topAnchor, View bottomAnchor) {
        if (!Util.isLeanback()) return;
        control.setOnKeyListener((view, keyCode, event) -> {
            if (event.getAction() != KeyEvent.ACTION_DOWN) return false;
            if (keyCode == KeyEvent.KEYCODE_DPAD_UP || keyCode == KeyEvent.KEYCODE_DPAD_DOWN) {
                int direction = keyCode == KeyEvent.KEYCODE_DPAD_UP ? View.FOCUS_UP : View.FOCUS_DOWN;
                View next = resolveVerticalFocusTarget(control, direction);
                if (next == null || next == control) {
                    markDpadNavigation(control);
                    ensureVisible(topAnchor, bottomAnchor);
                    return true;
                }
                markDpadNavigation(next);
                if (requestFocusAdjustingScroll(next, direction)) {
                    NestedScrollView scrollView = findScrollView();
                    if (scrollView != null && !isDescendantOf(next, scrollView)) {
                        clearDpadNavigation();
                        cancelScrollReconcile();
                        clearPendingScroll(scrollView);
                        snapScrollTo(scrollView, 0);
                    }
                    return true;
                }
                markDpadNavigation(control);
                ensureVisible(topAnchor, bottomAnchor);
                return true;
            }
            if (keyCode == KeyEvent.KEYCODE_DPAD_LEFT || keyCode == KeyEvent.KEYCODE_DPAD_RIGHT
                    || keyCode == KeyEvent.KEYCODE_DPAD_CENTER || keyCode == KeyEvent.KEYCODE_ENTER) {
                markDpadNavigation(control);
                ensureVisible(topAnchor, bottomAnchor);
            }
            return false;
        });
    }

    @Nullable
    private View resolveVerticalFocusTarget(View control, int direction) {
        var ap = binding.appearance;
        // With effects off there is no static Down target. Font chips get new IDs on every render.
        if (control == ap.richStyleSwitch && direction == View.FOCUS_DOWN && !ap.richStyleSwitch.isChecked()) {
            return selectedChild(ap.fontGroup);
        }
        return control.focusSearch(direction);
    }

    private Drawable createRowFocusDrawable(View target) {
        GradientDrawable shape = new GradientDrawable();
        shape.setShape(GradientDrawable.RECTANGLE);
        shape.setCornerRadius(ResUtil.dp2px(8));
        shape.setStroke(ResUtil.dp2px(2), 0xE6FFFFFF);
        // Slider margins and focus tints already provide spacing and fill.
        if (target instanceof Slider) return shape;
        shape.setColor(0x3B5955A5);
        return new InsetDrawable(shape, ResUtil.dp2px(12), ResUtil.dp2px(1), ResUtil.dp2px(12), ResUtil.dp2px(1));
    }

    private void ensureVisible(View topAnchor, View bottomAnchor) {
        NestedScrollView scrollView = findScrollView();
        if (scrollView == null || scrollView.getChildCount() == 0) return;
        cancelScrollReconcile();
        if (dpadNavigateUptimeMs > 0L && SystemClock.uptimeMillis() - dpadNavigateUptimeMs <= DPAD_SCROLL_SETTLE_MS && bottomAnchor.hasFocus()) {
            dpadFocusedControl = bottomAnchor;
        }
        scrollIntoView(scrollView, topAnchor, bottomAnchor);
        clearPendingScroll(scrollView);
        pendingEnsureVisible = () -> {
            pendingEnsureVisible = null;
            scrollIntoView(scrollView, topAnchor, bottomAnchor);
        };
        scrollView.post(pendingEnsureVisible);
    }

    private void clearPendingScroll(NestedScrollView scrollView) {
        if (pendingEnsureVisible == null) return;
        scrollView.removeCallbacks(pendingEnsureVisible);
        pendingEnsureVisible = null;
    }

    private void scrollIntoView(NestedScrollView scrollView, View topAnchor, View bottomAnchor) {
        if (released || (!bottomAnchor.hasFocus() && !topAnchor.hasFocus()) || scrollView.getHeight() <= 0 || scrollView.getChildCount() == 0) return;
        if (!(scrollView.getChildAt(0) instanceof ViewGroup content)) return;
        if (!isDescendantOf(topAnchor, content) || !isDescendantOf(bottomAnchor, content)) return;
        if (topAnchor.getHeight() <= 0 || bottomAnchor.getHeight() <= 0) return;
        Rect topRect = new Rect(0, 0, topAnchor.getWidth(), topAnchor.getHeight());
        Rect bottomRect = new Rect(0, 0, bottomAnchor.getWidth(), bottomAnchor.getHeight());
        content.offsetDescendantRectToMyCoords(topAnchor, topRect);
        content.offsetDescendantRectToMyCoords(bottomAnchor, bottomRect);
        int viewport = scrollView.getHeight() - scrollView.getPaddingTop() - scrollView.getPaddingBottom();
        if (viewport <= 0) return;
        int padding = ResUtil.dp2px(8);
        int scrollY = scrollView.getScrollY();
        int targetY = scrollY;
        int minTop = Math.max(0, topRect.top - padding);
        int maxBottom = Math.max(0, bottomRect.bottom + padding - viewport);
        if (bottomRect.bottom - topRect.top + padding * 2 > viewport) {
            int focusTop = Math.max(0, bottomRect.top - padding);
            if (scrollY > focusTop) targetY = focusTop;
            else if (scrollY < maxBottom) targetY = maxBottom;
        } else if (scrollY > minTop) {
            targetY = minTop;
        } else if (scrollY < maxBottom) {
            targetY = maxBottom;
        }
        if (targetY != scrollY || dpadFocusedControl != null) snapScrollTo(scrollView, targetY);
    }

    private void snapScrollTo(NestedScrollView scrollView, int targetY) {
        int y = Math.max(0, targetY);
        scrollAdjustmentDepth++;
        try {
            // Two immediate 0ms calls force NestedScrollView's <=250ms path to abort any active fling/animation.
            scrollView.smoothScrollTo(0, y, 0);
            scrollView.smoothScrollTo(0, y, 0);
            if (scrollView.getScrollY() != y) scrollView.scrollTo(0, y);
        } finally {
            scrollAdjustmentDepth = Math.max(0, scrollAdjustmentDepth - 1);
        }
    }

    private boolean requestFocusAdjustingScroll(View target, int direction) {
        scrollAdjustmentDepth++;
        try {
            return direction == 0 ? target.requestFocus() : target.requestFocus(direction);
        } finally {
            scrollAdjustmentDepth = Math.max(0, scrollAdjustmentDepth - 1);
        }
    }

    private void markDpadNavigation(View target) {
        scrollTouchActive = false;
        scrollTouchMoved = false;
        dpadFocusedControl = target;
        dpadNavigateUptimeMs = SystemClock.uptimeMillis();
        cancelScrollReconcile();
    }

    private void clearDpadNavigation() {
        dpadFocusedControl = null;
        dpadNavigateUptimeMs = 0L;
    }

    private boolean shouldKeepDpadFocusAfterScroll(NestedScrollView scrollView) {
        if (dpadFocusedControl == null || dpadNavigateUptimeMs <= 0L) return false;
        if (SystemClock.uptimeMillis() - dpadNavigateUptimeMs > DPAD_SCROLL_SETTLE_MS) return false;
        View focused = scrollView.findFocus();
        if (focused == null || focused != dpadFocusedControl) return false;
        if (!(scrollView.getChildAt(0) instanceof ViewGroup content) || !isDescendantOf(focused, content)) return false;
        View[] region = regionOf(focused);
        if (region == null) return false;
        Rect bounds = regionBounds(content, region);
        if (bounds == null) return false;
        int viewport = scrollView.getHeight() - scrollView.getPaddingTop() - scrollView.getPaddingBottom();
        if (viewport <= 0) return false;
        int scrollY = scrollView.getScrollY();
        int maxSettleClip = Math.max(focused.getHeight(), ResUtil.dp2px(48));
        int topClip = Math.max(0, scrollY - bounds.top);
        int bottomClip = Math.max(0, bounds.bottom - (scrollY + viewport));
        return topClip <= maxSettleClip && bottomClip <= maxSettleClip;
    }

    private boolean isDescendantOf(View view, ViewGroup ancestor) {
        for (ViewParent parent = view.getParent(); parent != null; parent = parent.getParent()) {
            if (parent == ancestor) return true;
        }
        return false;
    }

    private void scheduleScrollReconcile() {
        NestedScrollView scroll = scrollContainer;
        if (scroll == null) return;
        scroll.removeCallbacks(reconcileScrollFocus);
        scroll.postDelayed(reconcileScrollFocus, SCROLL_SETTLE_DELAY_MS);
    }

    private void cancelScrollReconcile() {
        NestedScrollView scroll = scrollContainer;
        if (scroll == null) return;
        scroll.removeCallbacks(reconcileScrollFocus);
    }

    private void scheduleLayoutReconcile() {
        NestedScrollView scroll = scrollContainer;
        if (scroll == null) return;
        scroll.removeCallbacks(reconcileLayoutFocus);
        scroll.post(reconcileLayoutFocus);
    }

    private void reconcileScrollFocus() {
        if (released || scrollTouchActive) return;
        NestedScrollView scroll = scrollContainer;
        if (scroll == null || scroll.getHeight() <= 0 || !(scroll.getChildAt(0) instanceof ViewGroup content)) return;
        View focused = scroll.findFocus();
        if (focused == null || focused == scroll || !isDescendantOf(focused, content)) return;
        View[] region = regionOf(focused);
        if (region == null || regionInView(content, scroll, region)) return;
        Rect oldBounds = regionBounds(content, region);
        if (oldBounds == null) return;
        int oldCenter = oldBounds.top + oldBounds.height() / 2;
        List<View> tried = new ArrayList<>();
        tried.add(focused);
        while (true) {
            View best = null;
            int bestDistance = Integer.MAX_VALUE;
            boolean touchMode = content.isInTouchMode();
            for (Map.Entry<View, View[]> entry : focusRegions.entrySet()) {
                View candidate = entry.getKey();
                if (tried.contains(candidate) || !canTakeFocus(candidate, touchMode)) continue;
                View[] candidateRegion = regionOf(candidate);
                if (candidateRegion == null || !regionInView(content, scroll, candidateRegion)) continue;
                Rect bounds = regionBounds(content, candidateRegion);
                if (bounds == null) continue;
                int center = bounds.top + bounds.height() / 2;
                int distance = Math.abs(center - oldCenter);
                if (distance < bestDistance || (distance == bestDistance && best != null && isCheckedChip(candidate) && !isCheckedChip(best))) {
                    bestDistance = distance;
                    best = candidate;
                }
            }
            if (best == null) return;
            if (requestFocusAdjustingScroll(best, 0)) return;
            tried.add(best);
        }
    }

    private void reconcileLayoutFocus() {
        if (released) return;
        NestedScrollView scroll = scrollContainer;
        if (scroll == null || scroll.getHeight() <= 0 || !(scroll.getChildAt(0) instanceof ViewGroup content)) return;
        View focused = scroll.findFocus();
        if (focused == null || focused == scroll || !isDescendantOf(focused, content)) return;
        View[] region = regionOf(focused);
        if (region == null || regionInView(content, scroll, region)) return;
        ensureVisible(region[0], region[1]);
    }

    private boolean isCheckedChip(View view) {
        return view instanceof Chip chip && chip.isChecked();
    }

    private boolean canTakeFocus(View view, boolean touchMode) {
        if (!view.isEnabled() || !view.isShown() || !view.isFocusable()) return false;
        if (touchMode && !view.isFocusableInTouchMode()) return false;
        for (ViewParent parent = view.getParent(); parent instanceof ViewGroup group; parent = parent.getParent()) {
            if (group.getDescendantFocusability() == ViewGroup.FOCUS_BLOCK_DESCENDANTS) return false;
        }
        return true;
    }

    @Nullable
    private View[] regionOf(View control) {
        View[] region = focusRegions.get(control);
        if (region != null && region.length >= 2) return region;
        if (!(control.getParent() instanceof ViewGroup parent)) return null;
        if (control instanceof Slider) {
            int index = parent.indexOfChild(control);
            if (index > 0) {
                View header = parent.getChildAt(index - 1);
                if (header.getVisibility() == View.VISIBLE) return new View[]{header, control};
            }
            return new View[]{control, control};
        }
        if (parent instanceof ChipGroup) return new View[]{topAnchorForGroup(parent), control};
        return new View[]{parent, parent};
    }

    @Nullable
    private Rect regionBounds(ViewGroup content, View[] region) {
        if (region == null || region.length < 2) return null;
        View topAnchor = region[0];
        View bottomAnchor = region[1];
        if (topAnchor == null || bottomAnchor == null) return null;
        if (!isDescendantOf(topAnchor, content) || !isDescendantOf(bottomAnchor, content)) return null;
        if (topAnchor.getHeight() <= 0 || bottomAnchor.getHeight() <= 0) return null;
        Rect topRect = new Rect(0, 0, topAnchor.getWidth(), topAnchor.getHeight());
        Rect bottomRect = new Rect(0, 0, bottomAnchor.getWidth(), bottomAnchor.getHeight());
        content.offsetDescendantRectToMyCoords(topAnchor, topRect);
        content.offsetDescendantRectToMyCoords(bottomAnchor, bottomRect);
        Rect bounds = new Rect(topRect);
        bounds.union(bottomRect);
        return bounds;
    }

    private boolean regionInView(ViewGroup content, NestedScrollView scroll, View[] region) {
        if (region == null || region.length < 2) return false;
        if (!region[0].isShown() || !region[1].isShown()) return false;
        Rect bounds = regionBounds(content, region);
        if (bounds == null) return false;
        int viewport = scroll.getHeight() - scroll.getPaddingTop() - scroll.getPaddingBottom();
        if (viewport <= 0) return false;
        int scrollY = scroll.getScrollY();
        return bounds.top >= scrollY && bounds.bottom <= scrollY + viewport;
    }

    private void updateAppearanceFocusNavigation() {
        if (!Util.isLeanback()) return;
        var ap = binding.appearance;
        bindRows(binding.tabAppearance, ap.textBoldSwitch, ap.textSizeSlider, ap.alphaSlider, ap.styleChipGroup,
                ap.shadowAlphaSlider, ap.strokeWidthSlider, ap.projectionOffsetXSlider, ap.projectionOffsetYSlider,
                ap.projectionAlphaSlider, ap.colorChipGroup, ap.richStyleSwitch, ap.richStyleStrengthGroup, ap.richStyleRatioSlider);
        if (!ap.richStyleSwitch.isChecked()) ap.richStyleSwitch.setNextFocusDownId(View.NO_ID);
        updateFontGroupFocusNavigation();
    }

    private void onFontsRendered() {
        styleChoiceChips(binding.appearance.fontGroup);
        updateFontGroupFocusNavigation();
    }

    @Nullable
    private View selectedChild(ViewGroup group) {
        View first = null;
        for (int i = 0; i < group.getChildCount(); i++) {
            View item = group.getChildAt(i);
            if (!item.isEnabled() || !item.isFocusable() || item.getVisibility() != View.VISIBLE) continue;
            if (item.isSelected()) return item;
            if (first == null) first = item;
        }
        return first;
    }

    private void updateFontGroupFocusNavigation() {
        var ap = binding.appearance;
        View above = ap.richStyleSwitch.isChecked() ? ap.richStyleRatioSlider : ap.richStyleSwitch;
        View target = selectedChild(ap.fontGroup);
        if (above == ap.richStyleRatioSlider) above.setNextFocusDownId(target == null ? above.getId() : target.getId());
        if (target == null) return;
        List<View> chips = new ArrayList<>();
        for (int i = 0; i < ap.fontGroup.getChildCount(); i++) {
            View chip = ap.fontGroup.getChildAt(i);
            if (chip.getVisibility() == View.VISIBLE && chip.isEnabled() && chip.isFocusable()) chips.add(chip);
        }
        // Left/right visits every font; up/down follows the actual wrapped lines.
        for (int i = 0; i < chips.size(); i++) {
            chips.get(i).setNextFocusLeftId(chips.get(Math.max(0, i - 1)).getId());
            chips.get(i).setNextFocusRightId(chips.get(Math.min(chips.size() - 1, i + 1)).getId());
        }
        List<List<View>> rows = groupChipsIntoRows(chips);
        for (int i = 0; i < rows.size(); i++) {
            for (View chip : rows.get(i)) {
                chip.setNextFocusUpId(i == 0 ? above.getId() : nearestByCenterX(rows.get(i - 1), chip).getId());
                chip.setNextFocusDownId(i + 1 == rows.size() ? chip.getId() : nearestByCenterX(rows.get(i + 1), chip).getId());
            }
        }
    }

    private List<List<View>> groupChipsIntoRows(List<View> chips) {
        List<List<View>> rows = new ArrayList<>();
        List<View> row = null;
        for (View chip : chips) {
            if (row == null || chip.getTop() != row.get(0).getTop()) {
                row = new ArrayList<>();
                rows.add(row);
            }
            row.add(chip);
        }
        return rows;
    }

    private View nearestByCenterX(List<View> candidates, View anchor) {
        int anchorX = (anchor.getLeft() + anchor.getRight()) / 2;
        View best = candidates.get(0);
        int bestDistance = Integer.MAX_VALUE;
        for (View candidate : candidates) {
            int centerX = (candidate.getLeft() + candidate.getRight()) / 2;
            int distance = Math.abs(centerX - anchorX);
            if (distance < bestDistance) {
                bestDistance = distance;
                best = candidate;
            }
        }
        return best;
    }

    private void updateDensityFocusNavigation() {
        if (!Util.isLeanback()) return;
        var d = binding.density;
        bindRows(binding.tabDensity, d.maxOnScreenSlider, d.scrollAreaSlider, d.scrollGapSlider, d.lineSpacingSlider,
                d.maxScrollLinesSlider, d.maxTopLinesSlider, d.maxBottomLinesSlider);
    }

    // Each row has one vertical entry point, even when it contains several horizontal choices.
    private void bindRows(View tab, View... controls) {
        List<View> rows = new ArrayList<>();
        List<View> entries = new ArrayList<>();
        entries.add(tab);
        for (View control : controls) {
            if (control.getVisibility() != View.VISIBLE || !control.isEnabled()) continue;
            View entry = control instanceof ChipGroup group ? selectedChild(group) : control;
            if (entry == null) continue;
            rows.add(control);
            entries.add(entry);
        }
        for (int i = 0; i < rows.size(); i++) {
            View row = rows.get(i);
            int up = entries.get(i).getId();
            int down = i + 1 < rows.size() ? entries.get(i + 2).getId() : row.getId();
            if (row instanceof ChipGroup group) {
                for (int j = 0; j < group.getChildCount(); j++) {
                    View chip = group.getChildAt(j);
                    chip.setNextFocusLeftId(group.getChildAt(Math.max(0, j - 1)).getId());
                    chip.setNextFocusRightId(group.getChildAt(Math.min(group.getChildCount() - 1, j + 1)).getId());
                    chip.setNextFocusUpId(up);
                    chip.setNextFocusDownId(down);
                }
            } else {
                row.setNextFocusLeftId(row.getId());
                row.setNextFocusRightId(row.getId());
                row.setNextFocusUpId(up);
                row.setNextFocusDownId(down);
            }
        }
    }

    private void applyConfig() {
        if (richRatioPending) {
            binding.appearance.richStyleRatioSlider.removeCallbacks(applyRichRatio);
            richRatioPending = false;
        }
        if (isPlayerAvailable()) player.setDanmakuConfig(DanmakuSetting.getConfig());
    }

    private int styleChipForMode(int mode) {
        var appearance = binding.appearance;
        if (mode == DanmakuConfig.STYLE_NONE) return appearance.styleNone.getId();
        if (mode == DanmakuConfig.STYLE_SHADOW) return appearance.styleShadow.getId();
        if (mode == DanmakuConfig.STYLE_PROJECTION) return appearance.styleProjection.getId();
        return appearance.styleStroke.getId();
    }

    private int styleModeForChip(int chipId) {
        var appearance = binding.appearance;
        if (chipId == appearance.styleNone.getId()) return DanmakuConfig.STYLE_NONE;
        if (chipId == appearance.styleShadow.getId()) return DanmakuConfig.STYLE_SHADOW;
        if (chipId == appearance.styleProjection.getId()) return DanmakuConfig.STYLE_PROJECTION;
        return DanmakuConfig.STYLE_STROKE;
    }

    private int colorChipForMode(int mode) {
        var appearance = binding.appearance;
        if (mode == DanmakuConfig.COLOR_MODE_COLORFUL) return appearance.colorColorful.getId();
        if (mode == DanmakuConfig.COLOR_MODE_GRADIENT) return appearance.colorGradient.getId();
        return appearance.colorDefault.getId();
    }

    private int colorModeForChip(int chipId) {
        var appearance = binding.appearance;
        if (chipId == appearance.colorColorful.getId()) return DanmakuConfig.COLOR_MODE_COLORFUL;
        if (chipId == appearance.colorGradient.getId()) return DanmakuConfig.COLOR_MODE_GRADIENT;
        return DanmakuConfig.COLOR_MODE_DEFAULT;
    }

    private int richStyleStrengthChipForMode(int strength) {
        var appearance = binding.appearance;
        if (strength == DanmakuConfig.RICH_STRENGTH_STATIC) return appearance.richStyleStrengthStatic.getId();
        if (strength == DanmakuConfig.RICH_STRENGTH_ENHANCED) return appearance.richStyleStrengthEnhanced.getId();
        return appearance.richStyleStrengthLocal.getId();
    }

    private int richStyleStrengthModeForChip(int chipId) {
        var appearance = binding.appearance;
        if (chipId == appearance.richStyleStrengthStatic.getId()) return DanmakuConfig.RICH_STRENGTH_STATIC;
        if (chipId == appearance.richStyleStrengthEnhanced.getId()) return DanmakuConfig.RICH_STRENGTH_ENHANCED;
        return DanmakuConfig.RICH_STRENGTH_LOCAL_MOTION;
    }

    private void setupFloat(Slider slider, TextView label, float value, String format, FloatSetter setter) {
        setupSlider(slider, label, value, sliderValue -> String.format(Locale.getDefault(), format, sliderValue), setter::set);
    }

    private void setupInt(Slider slider, TextView label, int value, IntFunction<String> formatter, IntConsumer setter) {
        setupSlider(slider, label, value, sliderValue -> formatter.apply(sliderValue.intValue()), sliderValue -> setter.accept(sliderValue.intValue()));
    }

    private void setupMs(Slider slider, TextView label, long valueMs, LongConsumer setter) {
        setupSlider(slider, label, valueMs, sliderValue -> String.format(Locale.getDefault(), "%.1fs", sliderValue / 1000f), sliderValue -> setter.accept(sliderValue.longValue()));
    }

    private void setupSlider(Slider slider, TextView label, float initial, Function<Float, String> formatter, Consumer<Float> setter) {
        bindRowHighlight(slider, (View) label.getParent());
        float clamped = SliderUtil.snap(slider, initial);
        slider.clearOnChangeListeners();
        slider.setLabelFormatter(formatter::apply);
        SliderUtil.setValue(slider, clamped);
        label.setText(formatter.apply(clamped));
        slider.addOnChangeListener((source, value, fromUser) -> {
            if (!fromUser || released || !source.isEnabled()) return;
            setter.accept(value);
            label.setText(formatter.apply(value));
            // Persist every step, but coalesce continuous scrubbing to one reflow per frame.
            if (source == binding.appearance.richStyleRatioSlider && source.isAttachedToWindow()) {
                if (!richRatioPending) source.postOnAnimation(applyRichRatio);
                richRatioPending = true;
            } else {
                applyConfig();
            }
        });
    }

    private void setupSwitch(CompoundButton button, boolean value, Consumer<Boolean> setter, Runnable after) {
        bindRowHighlight(button, (View) button.getParent());
        button.setOnCheckedChangeListener(null);
        button.setChecked(value);
        button.setOnCheckedChangeListener((source, checked) -> {
            if (released) return;
            setter.accept(checked);
            if (after != null) after.run();
            applyConfig();
        });
    }

    private void setupSwitch(CompoundButton button, boolean value, Consumer<Boolean> setter) {
        setupSwitch(button, value, setter, null);
    }

    private void setupChoice(int initialMode, IntUnaryOperator viewForMode, IntUnaryOperator modeForView, IntConsumer onChange, TextView... choices) {
        int selectedId = viewForMode.applyAsInt(initialMode);
        for (TextView choice : choices) {
            setChoiceSelected(choice, choice.getId() == selectedId);
            choice.setOnClickListener(view -> {
                if (released || !view.isEnabled()) return;
                for (TextView item : choices) setChoiceSelected(item, item == view);
                onChange.accept(modeForView.applyAsInt(view.getId()));
                applyConfig();
            });
        }
    }

    private void setChoiceSelected(TextView choice, boolean selected) {
        choice.setSelected(selected);
        if (choice instanceof CompoundButton button) button.setChecked(selected);
    }

    private String linesText(int value) {
        return value == 0 ? binding.getRoot().getContext().getString(R.string.danmaku_auto) : String.valueOf(value);
    }

    private String percentText(int value) {
        return String.format(Locale.getDefault(), "%d%%", value);
    }

    private int visibleIf(boolean condition) {
        return condition ? View.VISIBLE : View.GONE;
    }

    @FunctionalInterface
    private interface FloatSetter {
        void set(float value);
    }
}
