package com.fongmi.android.tv.ui.dialog;

import android.content.res.ColorStateList;
import android.view.View;
import android.view.ViewGroup;
import android.widget.CompoundButton;
import android.widget.TextView;

import androidx.annotation.Nullable;
import androidx.media3.ui.danmaku.DanmakuConfig;

import com.fongmi.android.tv.R;
import com.fongmi.android.tv.databinding.DialogDanmakuSettingBinding;
import com.fongmi.android.tv.player.PlayerManager;
import com.fongmi.android.tv.setting.DanmakuSetting;
import com.fongmi.android.tv.utils.ResUtil;
import com.fongmi.android.tv.utils.SliderUtil;
import com.fongmi.android.tv.utils.Util;
import com.google.android.material.button.MaterialButton;
import com.google.android.material.slider.Slider;

import java.util.Locale;
import java.util.function.Consumer;
import java.util.function.Function;
import java.util.function.IntConsumer;
import java.util.function.IntFunction;
import java.util.function.IntUnaryOperator;
import java.util.function.LongConsumer;

final class DanmakuSettingPanel {

    private static final ColorStateList TAB_ACTIVE = ColorStateList.valueOf(0xFFB9C6FF);
    private static final ColorStateList TAB_INACTIVE = ColorStateList.valueOf(0x99FFFFFF);

    private final DialogDanmakuSettingBinding binding;
    @Nullable private final PlayerManager player;
    private final DanmakuFontSelector fontSelector;
    private final LongConsumer timeOffsetListener = this::onTimeOffsetChanged;
    private int currentTab;
    private boolean released;
    private final Runnable applyRichRatio = this::applyConfig;
    private boolean listenerRegistered;
    private boolean richRatioPending;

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
        bindAppearance();
        bindTiming();
        bindDensity();
        bindDisplay();
        bindTabs();
        applySheetColors();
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
        for (TextView tab : tabs) {
            checkOnFocus(tab);
        }
        for (int i = 0; i < tabs.length; i++) {
            int index = i;
            tabs[i].setOnClickListener(view -> showTab(index));
        }
    }

    private void applySheetColors() {
        tintText(binding.getRoot());
        tintSlider(binding.appearance.textSizeSlider);
        tintSlider(binding.appearance.alphaSlider);
        tintSlider(binding.appearance.shadowAlphaSlider);
        tintSlider(binding.appearance.strokeWidthSlider);
        tintSlider(binding.appearance.projectionOffsetXSlider);
        tintSlider(binding.appearance.projectionOffsetYSlider);
        tintSlider(binding.appearance.projectionAlphaSlider);
        tintSlider(binding.appearance.richStyleRatioSlider);
        tintSlider(binding.timing.timeOffsetSlider);
        tintSlider(binding.timing.durationSlider);
        tintSlider(binding.timing.fixedDurationSlider);
        tintSlider(binding.density.maxOnScreenSlider);
        tintSlider(binding.density.scrollAreaSlider);
        tintSlider(binding.density.scrollGapSlider);
        tintSlider(binding.density.lineSpacingSlider);
        tintSlider(binding.density.maxScrollLinesSlider);
        tintSlider(binding.density.maxTopLinesSlider);
        tintSlider(binding.density.maxBottomLinesSlider);
    }

    private void tintText(View view) {
        if (view == binding.reset || view == binding.tabAppearance || view == binding.tabTiming || view == binding.tabDensity || view == binding.tabDisplay || view == binding.appearance.fontGroup) return;
        if (view instanceof MaterialButton) return;
        if (view instanceof TextView) ((TextView) view).setTextColor(ResUtil.getColor(R.color.white_90));
        if (view instanceof ViewGroup) {
            ViewGroup group = (ViewGroup) view;
            for (int i = 0; i < group.getChildCount(); i++) tintText(group.getChildAt(i));
        }
    }

    private void tintSlider(Slider slider) {
        ColorStateList active = ColorStateList.valueOf(0xCC6F86E8);
        slider.setTrackActiveTintList(active);
        slider.setTrackInactiveTintList(ColorStateList.valueOf(0x24FFFFFF));
        slider.setThumbTintList(active);
        slider.setHaloTintList(ColorStateList.valueOf(0x226F86E8));
    }

    private void checkOnFocus(TextView button) {
        button.setOnFocusChangeListener((v, focused) -> {
            if (!focused) return;
            if (button == binding.tabAppearance) showTab(0);
            else if (button == binding.tabTiming) showTab(1);
            else if (button == binding.tabDensity) showTab(2);
            else if (button == binding.tabDisplay) showTab(3);
        });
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
        if (Util.isLeanback()) for (int i = 0; i < tabs.length; i++) tabs[i].setTextColor(index == i ? TAB_ACTIVE : TAB_INACTIVE);
        binding.reset.setNextFocusDownId(tabs[currentTab = index].getId());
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
    }

    private void onColorModeChanged(int mode) {
        DanmakuSetting.putColorMode(mode);
        updateColorOverrideHint(mode);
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
        updateRichStyleFocusNavigation();
    }

    private void updateRichStyleFocusNavigation() {
        if (!Util.isLeanback()) return;
        var appearance = binding.appearance;
        int switchId = appearance.richStyleSwitch.getId();
        appearance.colorDefault.setNextFocusDownId(switchId);
        appearance.colorColorful.setNextFocusDownId(switchId);
        appearance.colorGradient.setNextFocusDownId(switchId);
        appearance.richStyleSwitch.setNextFocusUpId(appearance.colorDefault.getId());
        appearance.richStyleStrengthStatic.setNextFocusUpId(switchId);
        appearance.richStyleStrengthLocal.setNextFocusUpId(switchId);
        appearance.richStyleStrengthEnhanced.setNextFocusUpId(switchId);
        int nextFocusDownId = DanmakuSetting.isRichStyleEnabled()
                ? richStyleStrengthChipForMode(DanmakuSetting.getRichStyleStrength()) : View.NO_ID;
        appearance.richStyleSwitch.setNextFocusDownId(nextFocusDownId);
    }

    private void onRichStyleStrengthChanged(int strength) {
        DanmakuSetting.putRichStyleStrength(strength);
        updateRichStyleFocusNavigation();
    }

    private void applyChoiceEnabled(boolean enabled, TextView... choices) {
        for (TextView choice : choices) {
            choice.setEnabled(enabled);
            choice.setClickable(enabled);
            choice.setFocusable(enabled);
            choice.setFocusableInTouchMode(false);
        }
    }

    private void updateDependentControls() {
        var density = binding.density;
        applyEnabled(density.maxScrollLinesRow, density.maxScrollLinesSlider, DanmakuSetting.isShowScroll() || DanmakuSetting.isShowReverse());
        applyEnabled(density.maxTopLinesRow, density.maxTopLinesSlider, DanmakuSetting.isShowTop());
        applyEnabled(density.maxBottomLinesRow, density.maxBottomLinesSlider, DanmakuSetting.isShowBottom());
    }

    private void applyEnabled(View row, Slider slider, boolean enabled) {
        row.setAlpha(enabled ? 1f : 0.38f);
        slider.setEnabled(enabled);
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
