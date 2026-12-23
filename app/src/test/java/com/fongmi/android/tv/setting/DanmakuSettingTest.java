package com.fongmi.android.tv.setting;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNotSame;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;

import android.content.res.Configuration;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Typeface;
import android.text.Layout;
import android.view.LayoutInflater;
import android.view.View;
import android.widget.TextView;

import androidx.appcompat.view.ContextThemeWrapper;
import androidx.media3.ui.danmaku.DanmakuConfig;

import com.fongmi.android.tv.App;
import com.fongmi.android.tv.R;
import com.fongmi.android.tv.databinding.DialogDanmakuSettingBinding;
import com.fongmi.android.tv.player.PlayerManager;
import com.fongmi.android.tv.utils.SliderUtil;
import com.fongmi.android.tv.utils.Util;
import com.github.catvod.Init;
import com.github.catvod.utils.Path;
import com.github.catvod.utils.Prefers;
import com.google.android.material.slider.Slider;

import org.junit.After;
import org.junit.Assume;
import org.junit.Before;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.annotation.Config;
import org.robolectric.annotation.GraphicsMode;
import org.robolectric.annotation.LooperMode;

import java.io.File;
import java.io.FileOutputStream;
import java.lang.reflect.Constructor;
import java.lang.reflect.Method;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.function.LongConsumer;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = 28, application = DanmakuSettingTest.TestApp.class)
@LooperMode(LooperMode.Mode.PAUSED)
public class DanmakuSettingTest {

    private static final long MAX_TIME_OFFSET_MS = 300000L;
    private static final String PANEL_CLASS = "com.fongmi.android.tv.ui.dialog.DanmakuSettingPanel";
    private static final String[] PAGE_NAMES = {"appearance", "timing", "density", "display"};

    @Rule public TemporaryFolder temporary = new TemporaryFolder();

    public static class TestApp extends App {
        @Override
        public void onCreate() {
            Init.set(this);
        }
    }

    private DialogDanmakuSettingBinding binding;
    private Object panel;
    private Method showTab;
    private OffsetPlayer player;

    @Before
    public void setUp() throws Exception {
        Prefers.getPrefers().edit().clear().commit();
        Path.setRootOverride(temporary.newFolder("tv-root"));
        player = null;
    }

    @After
    public void tearDown() {
        Path.setRootOverride(null);
    }

    private File fontFixture() throws Exception {
        File file = temporary.newFile("fixture-" + System.nanoTime() + ".ttf");
        try (java.io.InputStream input = getClass().getResourceAsStream("/fonts/Arvo-Regular.ttf")) {
            assertNotNull("Robolectric bundled font fixture missing", input);
            Files.copy(input, file.toPath(), java.nio.file.StandardCopyOption.REPLACE_EXISTING);
        }
        return file;
    }

    @Test
    public void showDefaultsToTrueAndPutLoadEnablesShow() {
        assertTrue(DanmakuSetting.isShow());
        DanmakuSetting.putShow(false);
        assertFalse(DanmakuSetting.isShow());
        DanmakuSetting.putLoad(false);
        assertFalse(DanmakuSetting.isShow());
        DanmakuSetting.putLoad(true);
        assertTrue(DanmakuSetting.isLoad());
        assertTrue(DanmakuSetting.isShow());
    }

    @Test
    public void densityAndDisplaySettingsFlowIntoDanmakuConfig() {
        DanmakuSetting.putMaxOnScreen(320);
        DanmakuSetting.putScrollAreaRatio(0.75f);
        DanmakuSetting.putScrollGapRatio(1.5f);
        DanmakuSetting.putLineSpacing(1.6f);
        DanmakuSetting.putMaxScrollLines(12);
        DanmakuSetting.putMaxTopLines(8);
        DanmakuSetting.putMaxBottomLines(7);
        DanmakuSetting.putShowScroll(false);
        DanmakuSetting.putShowTop(true);
        DanmakuSetting.putShowBottom(true);
        DanmakuSetting.putShowReverse(false);
        DanmakuSetting.putShowPositioned(false);
        DanmakuSetting.putShowSubtitle(false);
        DanmakuSetting.putShowSpecial(false);
        Prefers.put("danmaku_time_offset", 1500L);

        DanmakuConfig config = DanmakuSetting.getConfig();
        assertEquals(320, config.maxOnScreen);
        assertEquals(0.75f, config.scrollAreaRatio, 1e-4f);
        assertEquals(1.5f, config.scrollGapRatio, 1e-4f);
        assertEquals(1.6f, config.lineSpacing, 1e-4f);
        assertEquals(12, config.maxScrollLines);
        assertEquals(8, config.maxTopLines);
        assertEquals(7, config.maxBottomLines);
        assertFalse(config.showScroll);
        assertTrue(config.showTop);
        assertTrue(config.showBottom);
        assertFalse(config.showReverse);
        assertFalse(config.showPositioned);
        assertFalse(config.showSubtitle);
        assertFalse(config.showSpecial);
        assertEquals(0L, config.timeOffsetMs);
    }

    @Test
    public void boundsClampOutOfRangeValuesToFilterRanges() {
        DanmakuSetting.putTextScale(9.0f);
        DanmakuSetting.putTransparency(-1.0f);
        DanmakuSetting.putDurationMs(99999L);
        DanmakuSetting.putFixedDurationMs(100L);
        DanmakuSetting.putMaxOnScreen(9999);
        DanmakuSetting.putScrollAreaRatio(0.01f);
        DanmakuSetting.putMaxScrollLines(99);
        DanmakuSetting.putMaxTopLines(99);
        DanmakuSetting.putMaxBottomLines(-5);

        assertEquals(3.0f, DanmakuSetting.getTextScale(), 1e-4f);
        assertEquals(0.0f, DanmakuSetting.getTransparency(), 1e-4f);
        assertEquals(15000L, DanmakuSetting.getDurationMs());
        assertEquals(2000L, DanmakuSetting.getFixedDurationMs());
        assertEquals(500, DanmakuSetting.getMaxOnScreen());
        assertEquals(0.1f, DanmakuSetting.getScrollAreaRatio(), 1e-4f);
        assertEquals(20, DanmakuSetting.getMaxScrollLines());
        assertEquals(10, DanmakuSetting.getMaxTopLines());
        assertEquals(0, DanmakuSetting.getMaxBottomLines());
    }

    @Test
    public void resetDensityRestoresFlavorDefaultsInsteadOfUniversalDefaults() {
        DanmakuConfig defaults = DanmakuConfig.DEFAULT;
        if (Util.isLeanback()) {
            assertEquals(80, DanmakuSetting.getDefaultMaxOnScreen());
            assertEquals(0.42f, DanmakuSetting.getDefaultScrollAreaRatio(), 1e-4f);
        } else {
            assertEquals(150, DanmakuSetting.getDefaultMaxOnScreen());
            assertEquals(0.5f, DanmakuSetting.getDefaultScrollAreaRatio(), 1e-4f);
        }
        DanmakuSetting.putMaxOnScreen(400);
        DanmakuSetting.putScrollAreaRatio(0.9f);
        DanmakuSetting.putMaxScrollLines(11);
        DanmakuSetting.resetDensity();
        assertEquals(DanmakuSetting.getDefaultMaxOnScreen(), DanmakuSetting.getConfig().maxOnScreen);
        assertEquals(DanmakuSetting.getDefaultScrollAreaRatio(), DanmakuSetting.getConfig().scrollAreaRatio, 1e-4f);
        assertEquals(defaults.maxScrollLines, DanmakuSetting.getMaxScrollLines());

        DanmakuSetting.putShowScroll(false);
        DanmakuSetting.putShowTop(false);
        DanmakuSetting.putShowBottom(false);
        DanmakuSetting.putShowReverse(false);
        DanmakuSetting.resetDisplay();
        assertEquals(defaults.showScroll, DanmakuSetting.isShowScroll());
        assertEquals(defaults.showTop, DanmakuSetting.isShowTop());
        assertEquals(defaults.showBottom, DanmakuSetting.isShowBottom());
        assertEquals(defaults.showReverse, DanmakuSetting.isShowReverse());

        DanmakuSetting.putTextScale(2.5f);
        DanmakuSetting.putFontKey("custom.ttf");
        DanmakuSetting.resetAppearance();
        assertEquals(defaults.textScale, DanmakuSetting.getTextScale(), 1e-4f);
        assertEquals("", DanmakuSetting.getFontKey());
    }

    @Test
    public void historicalOffsetNeverReappliesAndTimingResetNeverWritesIt() {
        Prefers.put("danmaku_time_offset", 4000L);
        assertEquals(0L, DanmakuSetting.getConfig().timeOffsetMs);
        DanmakuSetting.putDurationMs(12000L);
        DanmakuSetting.putFixedDurationMs(7000L);
        DanmakuSetting.resetTiming();
        assertEquals(4000L, Prefers.getLong("danmaku_time_offset", 0L));
        assertEquals(0L, DanmakuSetting.getConfig().timeOffsetMs);
        assertEquals(DanmakuConfig.DEFAULT.durationMs, DanmakuSetting.getDurationMs());
        assertEquals(DanmakuConfig.DEFAULT.fixedDurationMs, DanmakuSetting.getFixedDurationMs());
    }

    @Test
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    public void fontSelectionFlowsIntoConfigAndFallsBackToDefaultWhenMissingOrInvalid() throws Exception {
        File fontDir = com.fongmi.android.tv.player.danmaku.DanmakuFonts.getPrimaryDirectory();
        assertTrue(fontDir.isDirectory() || fontDir.mkdirs());
        File fixture = fontFixture();
        assertTrue("native font fixture missing: " + fixture, fixture.isFile());
        File installed = new File(fontDir, "DejaVuSans.ttf");
        Files.copy(fixture.toPath(), installed.toPath());

        DanmakuSetting.putFontKey("DejaVuSans.ttf");
        awaitFontResolution();
        assertNotSame(Typeface.DEFAULT, DanmakuSetting.getConfig().typeface);

        assertTrue(installed.delete());
        org.robolectric.shadows.ShadowSystemClock.advanceBy(java.time.Duration.ofMillis(1001));
        DanmakuSetting.getConfig();
        awaitFontResolution();
        assertSame(Typeface.DEFAULT, DanmakuSetting.getConfig().typeface);

        DanmakuSetting.putFontKey("../outside.ttf");
        awaitFontResolution();
        assertSame(Typeface.DEFAULT, DanmakuSetting.getConfig().typeface);
    }

    private static void awaitFontResolution() throws Exception {
        java.util.concurrent.Future<?> pending = org.robolectric.util.ReflectionHelpers.getStaticField(DanmakuSetting.class, "fontTask");
        if (pending != null) pending.get(3, java.util.concurrent.TimeUnit.SECONDS);
        org.robolectric.shadows.ShadowLooper.idleMainLooper();
    }

    @Test
    public void sliderUtilSnapsLegacyValuesToStepGrid() {
        assertEquals(0.40f, SliderUtil.snap(0.42f, 0.1f, 1.0f, 0.05f), 1e-4f);
        assertEquals(0.0f, SliderUtil.snap(-0.00001f, -300000f, 300000f, 1000f), 1e-4f);
        assertEquals(1.0f, SliderUtil.snap(2.5f, 0.1f, 1.0f, 0.05f), 1e-4f);
        assertEquals(0.1f, SliderUtil.snap(-1.0f, 0.1f, 1.0f, 0.05f), 1e-4f);
    }

    @Test
    public void uiBindsSevenDisplaySwitchesAndDependentDensitySliders() throws Exception {
        DanmakuSetting.putShowScroll(false);
        DanmakuSetting.putShowReverse(true);
        DanmakuSetting.putShowTop(true);
        DanmakuSetting.putShowBottom(false);
        DanmakuSetting.putShowPositioned(false);
        DanmakuSetting.putShowSubtitle(true);
        DanmakuSetting.putShowSpecial(false);
        bindPanel();

        assertFalse(binding.display.showScrollSwitch.isChecked());
        assertTrue(binding.display.showReverseSwitch.isChecked());
        assertTrue(binding.display.showTopSwitch.isChecked());
        assertFalse(binding.display.showBottomSwitch.isChecked());
        assertFalse(binding.display.showPositionedSwitch.isChecked());
        assertTrue(binding.display.showSubtitleSwitch.isChecked());
        assertFalse(binding.display.showSpecialSwitch.isChecked());

        assertTrue("scroll lines stay editable while reverse is shown", binding.density.maxScrollLinesSlider.isEnabled());
        assertTrue(binding.density.maxTopLinesSlider.isEnabled());
        assertFalse(binding.density.maxBottomLinesSlider.isEnabled());
        assertEquals(1f, binding.density.maxTopLinesRow.getAlpha(), 1e-4f);
        assertEquals(0.38f, binding.density.maxBottomLinesRow.getAlpha(), 1e-4f);

        binding.display.showReverseSwitch.performClick();
        assertFalse(DanmakuSetting.isShowReverse());
        assertFalse(binding.density.maxScrollLinesSlider.isEnabled());
        assertEquals(0.38f, binding.density.maxScrollLinesRow.getAlpha(), 1e-4f);

        binding.display.showScrollSwitch.performClick();
        assertTrue(DanmakuSetting.isShowScroll());
        assertTrue(binding.density.maxScrollLinesSlider.isEnabled());
        assertEquals(1f, binding.density.maxScrollLinesRow.getAlpha(), 1e-4f);

        binding.display.showBottomSwitch.performClick();
        assertTrue(DanmakuSetting.isShowBottom());
        assertTrue(binding.density.maxBottomLinesSlider.isEnabled());
        assertEquals(1f, binding.density.maxBottomLinesRow.getAlpha(), 1e-4f);

        binding.display.showTopSwitch.performClick();
        assertFalse(DanmakuSetting.isShowTop());
        assertFalse(binding.density.maxTopLinesSlider.isEnabled());

        binding.display.showPositionedSwitch.performClick();
        assertTrue(DanmakuSetting.isShowPositioned());
        assertTrue(binding.display.showPositionedSwitch.isChecked());
        binding.display.showSpecialSwitch.performClick();
        assertTrue(DanmakuSetting.isShowSpecial());
        assertTrue(binding.display.showSpecialSwitch.isChecked());
        binding.display.showSubtitleSwitch.performClick();
        assertFalse(DanmakuSetting.isShowSubtitle());
    }

    @Test
    public void uiTabClickRevealsOnlyItsPageAndTracksSelection() throws Exception {
        bindPanel();
        TextView[] tabs = tabs();
        assertOnlyPageVisible(0);
        for (int index = 0; index < tabs.length; index++) {
            assertTrue(tabs[index].performClick());
            assertOnlyPageVisible(index);
            for (int other = 0; other < tabs.length; other++) {
                assertEquals("tab " + other + " selected state while tab " + index + " is active", other == index, tabs[other].isSelected());
            }
        }
    }

    @Test
    public void uiProgrammaticTabSwitchKeepsActiveTabHighlighted() throws Exception {
        bindPanel();
        TextView[] tabs = tabs();
        for (int index = 0; index < tabs.length; index++) {
            showTab.invoke(panel, index);
            assertOnlyPageVisible(index);
            for (int other = 0; other < tabs.length; other++) {
                assertEquals("tab " + other + " selected state after programmatic showTab(" + index + ")", other == index, tabs[other].isSelected());
                if (!Util.isLeanback()) continue;
                assertEquals("highlight colour for tab " + other + " after programmatic showTab(" + index + ")", other == index ? 0xFFB9C6FF : 0x99FFFFFF, tabs[other].getCurrentTextColor());
            }
        }
    }

    @Test
    public void uiSlidersKeepIndependentCapsAndTemporaryOffsetRange() throws Exception {
        player = OffsetPlayer.create(4000L);
        DanmakuSetting.putMaxOnScreen(120);
        DanmakuSetting.putScrollAreaRatio(0.6f);
        DanmakuSetting.putMaxScrollLines(7);
        bindPanel();

        assertSlider(binding.timing.timeOffsetSlider, -300000f, 300000f, 1000f, 4000f);
        assertEquals("4.0s", binding.timing.timeOffsetValue.getText().toString());
        assertSlider(binding.timing.durationSlider, 3000f, 15000f, 500f, DanmakuSetting.getDurationMs());
        assertSlider(binding.timing.fixedDurationSlider, 2000f, 10000f, 500f, DanmakuSetting.getFixedDurationMs());
        assertSlider(binding.density.maxOnScreenSlider, 10f, 500f, 10f, 120f);
        assertSlider(binding.density.scrollAreaSlider, 0.1f, 1f, 0.05f, 0.6f);
        assertSlider(binding.density.scrollGapSlider, 0f, 5f, 0.1f, DanmakuSetting.getScrollGapRatio());
        assertSlider(binding.density.lineSpacingSlider, 1f, 2f, 0.1f, DanmakuSetting.getLineSpacing());
        assertSlider(binding.density.maxScrollLinesSlider, 0f, 20f, 1f, 7f);
        assertSlider(binding.density.maxTopLinesSlider, 0f, 10f, 1f, 0f);
        assertSlider(binding.density.maxBottomLinesSlider, 0f, 10f, 1f, 0f);
        assertSlider(binding.appearance.textSizeSlider, 0.5f, 3f, 0.1f, DanmakuSetting.getTextScale());
        assertSlider(binding.appearance.alphaSlider, 0f, 0.9f, 0.05f, DanmakuSetting.getTransparency());

        player.setDanmakuTimeOffsetMs(MAX_TIME_OFFSET_MS + 1L);
        assertEquals(MAX_TIME_OFFSET_MS, player.getDanmakuTimeOffsetMs());
        assertSlider(binding.timing.timeOffsetSlider, -300000f, 300000f, 1000f, 300000f);
        assertEquals("300.0s", binding.timing.timeOffsetValue.getText().toString());
    }

    @Test
    public void uiOffsetListenerUpdatesSynchronouslyAndStopsAfterRelease() throws Exception {
        player = OffsetPlayer.create(7000L);
        bindPanel();
        assertEquals(1, player.listeners.size());
        assertEquals(7000f, binding.timing.timeOffsetSlider.getValue(), 1e-4f);
        assertEquals("7.0s", binding.timing.timeOffsetValue.getText().toString());

        player.setDanmakuTimeOffsetMs(0L);
        assertEquals(0f, binding.timing.timeOffsetSlider.getValue(), 1e-4f);
        assertEquals("0.0s", binding.timing.timeOffsetValue.getText().toString());

        Method release = panel.getClass().getDeclaredMethod("release");
        release.setAccessible(true);
        release.invoke(panel);
        assertTrue(player.listeners.isEmpty());

        player.setDanmakuTimeOffsetMs(9000L);
        assertEquals(0f, binding.timing.timeOffsetSlider.getValue(), 1e-4f);
        assertEquals("0.0s", binding.timing.timeOffsetValue.getText().toString());
    }

    @Test
    public void timingPageResetClearsTemporaryOffsetWhileAppearanceResetPreservesIt() throws Exception {
        player = OffsetPlayer.create(-9000L);
        DanmakuSetting.putTextScale(2.5f);
        DanmakuSetting.putDurationMs(12000L);
        bindPanel();

        assertTrue(tabs()[0].performClick());
        assertTrue(binding.reset.performClick());
        assertEquals(DanmakuConfig.DEFAULT.textScale, DanmakuSetting.getTextScale(), 1e-4f);
        assertEquals(-9000L, player.getDanmakuTimeOffsetMs());
        assertEquals(-9000f, binding.timing.timeOffsetSlider.getValue(), 1e-4f);

        DanmakuSetting.putTextScale(2.2f);
        assertTrue(tabs()[1].performClick());
        assertTrue(binding.reset.performClick());
        assertEquals(0L, player.getDanmakuTimeOffsetMs());
        assertEquals(0f, binding.timing.timeOffsetSlider.getValue(), 1e-4f);
        assertEquals("0.0s", binding.timing.timeOffsetValue.getText().toString());
        assertEquals(DanmakuConfig.DEFAULT.durationMs, DanmakuSetting.getDurationMs());
        assertEquals(2.2f, DanmakuSetting.getTextScale(), 1e-4f);
    }

    @Test
    public void richAppearanceIsIndependentAndPreservesDisabledValuesUntilReset() throws Exception {
        player = OffsetPlayer.create(0L);
        DanmakuSetting.putShowSpecial(false);
        bindPanel();
        var appearance = binding.appearance;
        assertFalse(appearance.richStyleSwitch.isChecked());
        assertFalse(appearance.richStyleStrengthLocal.isEnabled());
        assertFalse(appearance.richStyleStrengthLocal.isFocusable());
        assertFalse(appearance.richStyleRatioSlider.isFocusable());
        assertEquals(35f, appearance.richStyleRatioSlider.getValue(), 0f);
        assertEquals(5f, appearance.richStyleRatioSlider.getStepSize(), 0f);
        assertEquals(1, DanmakuSetting.getConfig().richStyleStrength);
        appearance.richStyleSwitch.performClick();
        assertTrue(player.applied.richStyleEnabled);
        assertTrue(appearance.richStyleRatioSlider.isEnabled());
        assertTrue(appearance.richStyleStrengthEnhanced.isEnabled());
        assertTrue(appearance.richStyleStrengthEnhanced.performClick());
        assertEquals(2, player.applied.richStyleStrength);
        assertFalse(player.applied.showSpecial);
        assertEquals(35, player.applied.richStyleRatio);
        assertTrue(appearance.richStyleRatioSlider.isFocusable());
        for (int i = 0; i < 6; i++) {
            int key = android.view.KeyEvent.KEYCODE_DPAD_RIGHT;
            assertTrue(appearance.richStyleRatioSlider.onKeyDown(key, new android.view.KeyEvent(android.view.KeyEvent.ACTION_DOWN, key)));
            appearance.richStyleRatioSlider.onKeyUp(key, new android.view.KeyEvent(android.view.KeyEvent.ACTION_UP, key));
        }
        assertEquals(65, player.applied.richStyleRatio);
        assertEquals("65%", appearance.richStyleRatioValue.getText().toString());
        appearance.richStyleSwitch.performClick();
        assertFalse(player.applied.richStyleEnabled);
        assertFalse(appearance.richStyleRatioSlider.isEnabled());
        assertFalse(appearance.richStyleStrengthStatic.isFocusable());
        appearance.richStyleSwitch.performClick();
        assertEquals(65, player.applied.richStyleRatio);
        assertEquals(2, player.applied.richStyleStrength);
        DanmakuSetting.resetDensity();
        DanmakuSetting.resetTiming();
        DanmakuSetting.resetDisplay();
        assertTrue(DanmakuSetting.getConfig().richStyleEnabled);
        assertEquals(65, DanmakuSetting.getConfig().richStyleRatio);
        assertTrue(binding.reset.performClick());
        assertFalse(player.applied.richStyleEnabled);
        assertEquals(1, player.applied.richStyleStrength);
        assertEquals(35, player.applied.richStyleRatio);
        assertFalse(appearance.richStyleRatioSlider.isEnabled());
        DanmakuSetting.putRichStyleRatio(150);
        DanmakuSetting.putRichStyleStrength(-1);
        assertEquals(100, DanmakuSetting.getConfig().richStyleRatio);
        assertEquals(0, DanmakuSetting.getConfig().richStyleStrength);
    }

    @Test
    public void uiResetAppliesToCurrentPageThenAllPagesOnLongPress() throws Exception {
        DanmakuSetting.putTextScale(2.5f);
        DanmakuSetting.putDurationMs(11000L);
        player = OffsetPlayer.create(12000L);
        DanmakuSetting.putMaxOnScreen(320);
        DanmakuSetting.putScrollAreaRatio(0.8f);
        DanmakuSetting.putMaxScrollLines(9);
        DanmakuSetting.putShowScroll(false);
        DanmakuSetting.putShowTop(false);
        bindPanel();

        assertTrue(tabs()[2].performClick());
        View reset = binding.reset;
        assertTrue(reset.performClick());

        assertEquals(DanmakuSetting.getDefaultMaxOnScreen(), DanmakuSetting.getMaxOnScreen());
        assertEquals(DanmakuSetting.getDefaultScrollAreaRatio(), DanmakuSetting.getScrollAreaRatio(), 1e-4f);
        assertEquals(DanmakuConfig.DEFAULT.maxScrollLines, DanmakuSetting.getMaxScrollLines());
        assertEquals(2.5f, DanmakuSetting.getTextScale(), 1e-4f);
        assertEquals(11000L, DanmakuSetting.getDurationMs());
        assertEquals(12000L, player.getDanmakuTimeOffsetMs());
        assertFalse(DanmakuSetting.isShowScroll());
        assertEquals(12000f, binding.timing.timeOffsetSlider.getValue(), 1e-4f);
        assertEquals(View.VISIBLE, pages()[2].getVisibility());

        assertTrue(reset.performLongClick());

        assertEquals(DanmakuConfig.DEFAULT.textScale, DanmakuSetting.getTextScale(), 1e-4f);
        assertEquals(DanmakuConfig.DEFAULT.durationMs, DanmakuSetting.getDurationMs());
        assertEquals(DanmakuConfig.DEFAULT.showScroll, DanmakuSetting.isShowScroll());
        assertEquals(DanmakuConfig.DEFAULT.showTop, DanmakuSetting.isShowTop());
        assertEquals(DanmakuSetting.getDefaultMaxOnScreen(), DanmakuSetting.getMaxOnScreen());
        assertEquals(DanmakuSetting.getDefaultScrollAreaRatio(), DanmakuSetting.getScrollAreaRatio(), 1e-4f);
        assertEquals(0L, player.getDanmakuTimeOffsetMs());
        assertEquals(0f, binding.timing.timeOffsetSlider.getValue(), 1e-4f);
        assertEquals("0.0s", binding.timing.timeOffsetValue.getText().toString());
        assertEquals(DanmakuConfig.DEFAULT.showScroll, binding.display.showScrollSwitch.isChecked());
    }

    @Test
    public void richStyleSwitchIsReachableFromColorAndStrengthRowsOnTv() throws Exception {
        Assume.assumeTrue("Leanback-only focus contract", Util.isLeanback());
        bindPanel();

        var appearance = binding.appearance;
        int switchId = appearance.richStyleSwitch.getId();
        assertEquals(appearance.colorDefault.getId(), appearance.richStyleSwitch.getNextFocusUpId());
        assertEquals(View.NO_ID, appearance.richStyleSwitch.getNextFocusDownId());
        assertEquals(switchId, appearance.colorDefault.getNextFocusDownId());
        assertEquals(switchId, appearance.colorColorful.getNextFocusDownId());
        assertEquals(switchId, appearance.colorGradient.getNextFocusDownId());

        appearance.richStyleSwitch.setChecked(true);
        assertTrue(appearance.richStyleSwitch.isChecked());
        assertEquals(appearance.richStyleStrengthLocal.getId(), appearance.richStyleSwitch.getNextFocusDownId());
        assertEquals(switchId, appearance.richStyleStrengthStatic.getNextFocusUpId());
        assertEquals(switchId, appearance.richStyleStrengthLocal.getNextFocusUpId());
        assertEquals(switchId, appearance.richStyleStrengthEnhanced.getNextFocusUpId());

        appearance.richStyleStrengthEnhanced.performClick();
        assertTrue(appearance.richStyleStrengthEnhanced.isSelected());
        assertEquals(DanmakuConfig.RICH_STRENGTH_ENHANCED, DanmakuSetting.getRichStyleStrength());
        assertEquals(appearance.richStyleStrengthEnhanced.getId(), appearance.richStyleSwitch.getNextFocusDownId());
        assertTrue(appearance.richStyleStrengthEnhanced.requestFocus());
        assertTrue(appearance.richStyleStrengthEnhanced.hasFocus());

        appearance.richStyleSwitch.setChecked(false);
        assertFalse(appearance.richStyleSwitch.isChecked());
        assertTrue(appearance.richStyleSwitch.hasFocus());
        assertEquals(View.NO_ID, appearance.richStyleSwitch.getNextFocusDownId());

        appearance.richStyleSwitch.setChecked(true);
        assertEquals(appearance.richStyleStrengthEnhanced.getId(), appearance.richStyleSwitch.getNextFocusDownId());
        assertEquals(switchId, appearance.colorDefault.getNextFocusDownId());
    }

    @Test
    @Config(sdk = 28, application = DanmakuSettingTest.TestApp.class, qualifiers = "zh-rCN-w600dp-h760dp-night-420dpi")
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    public void uiCapturesFourPagesAndFontStateInChineseNight() throws Exception {
        Configuration configuration = RuntimeEnvironment.getApplication().getResources().getConfiguration();
        assertEquals(Configuration.UI_MODE_NIGHT_YES, configuration.uiMode & Configuration.UI_MODE_NIGHT_MASK);
        assertEquals("zh", configuration.getLocales().get(0).getLanguage());
        assertEquals("CN", configuration.getLocales().get(0).getCountry());

        File fontDir = new File(Path.tv(), "fonts");
        assertTrue(fontDir.isDirectory() || fontDir.mkdirs());
        File fixture = fontFixture();
        if (fixture.isFile()) {
            Files.copy(fixture.toPath(), new File(fontDir, "DejaVuSans.ttf").toPath());
        }

        player = OffsetPlayer.create(0L);
        bindPanel();
        View root = binding.getRoot();
        float density = root.getResources().getDisplayMetrics().density;
        int width = Math.round(600 * density);
        int height = Math.round(760 * density);
        assertEquals(600, Math.round(width / density));
        assertEquals(760, Math.round(height / density));

        File directory = new File("build/reports/danmaku-ui");
        assertTrue(directory.isDirectory() || directory.mkdirs());
        String flavor = Util.isLeanback() ? "leanback" : "mobile";
        TextView[] tabs = tabs();
        for (int index = 0; index < PAGE_NAMES.length; index++) {
            assertTrue(tabs[index].performClick());
            layout(root, width, height);
            assertTabTitlesAreNotClipped(tabs, index);
            assertTrue("page " + PAGE_NAMES[index] + " has no size", pages()[index].getWidth() > 0 && pages()[index].getHeight() > 0);
            if (index == 0) {
                assertTrue("font chips missing", binding.appearance.fontGroup.getChildCount() >= 2);
                for (int child = 0; child < binding.appearance.fontGroup.getChildCount(); child++) {
                    TextView chip = (TextView) binding.appearance.fontGroup.getChildAt(child);
                    assertFalse("font chip label missing", chip.getText().toString().isBlank());
                    assertNotNull("font chip text layout missing", chip.getLayout());
                    assertTrue("font chip text width missing", chip.getLayout().getLineWidth(0) > 0);
                    Bitmap chipBitmap = Bitmap.createBitmap(chip.getWidth(), chip.getHeight(), Bitmap.Config.ARGB_8888);
                    try {
                        chip.draw(new Canvas(chipBitmap));
                        int visibleGlyphPixels = 0;
                        for (int y = 0; y < chipBitmap.getHeight(); y += 2) for (int x = 0; x < chipBitmap.getWidth(); x += 2) {
                            int pixel = chipBitmap.getPixel(x, y);
                            if (((pixel >>> 24) & 255) > 180 && ((pixel >> 16) & 255) > 150 && ((pixel >> 8) & 255) > 180 && (pixel & 255) > 180) visibleGlyphPixels++;
                        }
                        assertTrue("font chip glyph not visible in captured theme: text=" + chip.getText() + " color=" + Integer.toHexString(chip.getCurrentTextColor()) + " bounds=" + chip.getWidth() + "x" + chip.getHeight() + " glyphs=" + visibleGlyphPixels, visibleGlyphPixels > 0);
                    } finally { chipBitmap.recycle(); }
                    assertTrue("font chip text clipped height", chip.getHeight() >= chip.getTotalPaddingTop() + chip.getTotalPaddingBottom() + chip.getLayout().getHeight());
                }
            }
            renderToFile(root, new File(directory, "danmaku-" + flavor + "-zh-night-" + PAGE_NAMES[index] + ".png"), flavor + "/" + PAGE_NAMES[index]);
        }

        assertTrue(tabs[0].performClick());
        layout(root, width, height);
        View controls = (View) binding.appearance.getRoot().getParent().getParent();
        controls.scrollTo(0, binding.appearance.richStyleStrengthLabel.getTop() - Math.round(156 * density));
        renderToFile(root, new File(directory, "danmaku-" + flavor + "-rich-off.png"), flavor + "/rich-off");
        binding.appearance.richStyleSwitch.performClick();
        binding.appearance.richStyleStrengthEnhanced.performClick();
        layout(root, width, height);
        renderToFile(root, new File(directory, "danmaku-" + flavor + "-rich-on.png"), flavor + "/rich");
        controls.scrollTo(0, 0);

        if (binding.appearance.fontGroup.getChildCount() >= 3) {
            assertTrue(tabs[0].performClick());
            View externalChip = binding.appearance.fontGroup.getChildAt(1);
            assertTrue(externalChip.performClick());
            assertTrue("selected external font chip must be selected", binding.appearance.fontGroup.getChildAt(1).isSelected());
            layout(root, width, height);
            renderToFile(root, new File(directory, "danmaku-" + flavor + "-zh-night-font.png"), flavor + "/font");
        }
    }

    private void renderToFile(View root, File file, String label) throws Exception {
        Bitmap bitmap = Bitmap.createBitmap(root.getWidth(), root.getHeight(), Bitmap.Config.ARGB_8888);
        try {
            root.draw(new Canvas(bitmap));
            assertRenderHasContent(bitmap, label);
            try (FileOutputStream output = new FileOutputStream(file)) {
                assertTrue(bitmap.compress(Bitmap.CompressFormat.PNG, 100, output));
            }
            assertTrue(file.getPath() + " is empty", file.length() > 0);
        } finally {
            bitmap.recycle();
        }
    }

    private void bindPanel() throws Exception {
        ContextThemeWrapper context = new ContextThemeWrapper(RuntimeEnvironment.getApplication(), R.style.Theme_App);
        binding = DialogDanmakuSettingBinding.inflate(LayoutInflater.from(context));
        Class<?> type = Class.forName(PANEL_CLASS);
        Constructor<?> constructor = type.getDeclaredConstructor(DialogDanmakuSettingBinding.class, PlayerManager.class);
        constructor.setAccessible(true);
        panel = constructor.newInstance(binding, player);
        Method bind = type.getDeclaredMethod("bind");
        bind.setAccessible(true);
        bind.invoke(panel);
        showTab = type.getDeclaredMethod("showTab", int.class);
        showTab.setAccessible(true);
    }

    public static final class OffsetPlayer extends PlayerManager {
        private long offset;
        private DanmakuConfig applied;
        List<LongConsumer> listeners;

        private OffsetPlayer() {
            super(null);
        }

        static OffsetPlayer create(long offset) throws Exception {
            Class<?> unsafe = Class.forName("sun.misc.Unsafe");
            var field = unsafe.getDeclaredField("theUnsafe");
            field.setAccessible(true);
            OffsetPlayer result = (OffsetPlayer) unsafe.getMethod("allocateInstance", Class.class).invoke(field.get(null), OffsetPlayer.class);
            result.offset = offset;
            result.listeners = new ArrayList<>();
            return result;
        }

        @Override
        public boolean isReleased() {
            return false;
        }

        @Override
        public long getDanmakuTimeOffsetMs() {
            return offset;
        }

        @Override
        public void setDanmakuTimeOffsetMs(long value) {
            offset = Math.max(-300000L, Math.min(300000L, value));
            for (LongConsumer listener : List.copyOf(listeners)) listener.accept(offset);
        }

        @Override
        public void addDanmakuTimeOffsetListener(LongConsumer listener) {
            if (!listeners.contains(listener)) listeners.add(listener);
            listener.accept(offset);
        }

        @Override
        public void removeDanmakuTimeOffsetListener(LongConsumer listener) {
            listeners.remove(listener);
        }

        @Override
        public void setDanmakuConfig(DanmakuConfig config) {
            applied = config;
        }
    }

    private TextView[] tabs() {
        return new TextView[]{binding.tabAppearance, binding.tabTiming, binding.tabDensity, binding.tabDisplay};
    }

    private View[] pages() {
        return new View[]{binding.appearance.getRoot(), binding.timing.getRoot(), binding.density.getRoot(), binding.display.getRoot()};
    }

    private void assertOnlyPageVisible(int active) {
        View[] pages = pages();
        for (int index = 0; index < pages.length; index++) {
            assertEquals("page " + PAGE_NAMES[index] + " visibility while tab " + active + " is active", index == active ? View.VISIBLE : View.GONE, pages[index].getVisibility());
        }
    }

    private static void layout(View root, int width, int height) {
        root.measure(View.MeasureSpec.makeMeasureSpec(width, View.MeasureSpec.EXACTLY), View.MeasureSpec.makeMeasureSpec(height, View.MeasureSpec.EXACTLY));
        root.layout(0, 0, root.getMeasuredWidth(), root.getMeasuredHeight());
        assertEquals("panel width", width, root.getWidth());
        assertEquals("panel height", height, root.getHeight());
    }

    private static void assertTabTitlesAreNotClipped(TextView[] tabs, int active) {
        for (int index = 0; index < tabs.length; index++) {
            TextView tab = tabs[index];
            String label = "tab " + index + " (" + tab.getText() + ") while tab " + active + " is active";
            assertFalse(label + " has no title", tab.getText().toString().isEmpty());
            assertTrue(label + " has no size", tab.getWidth() > 0 && tab.getHeight() > 0);
            Layout textLayout = tab.getLayout();
            assertNotNull(label + " has no text layout", textLayout);
            assertEquals(label + " wraps onto several lines", 1, textLayout.getLineCount());
            float available = tab.getWidth() - tab.getTotalPaddingLeft() - tab.getTotalPaddingRight();
            assertTrue(label + " title is clipped: text " + textLayout.getLineWidth(0) + "px wider than " + available + "px", textLayout.getLineWidth(0) <= available + 0.5f);
        }
    }

    private static void assertRenderHasContent(Bitmap bitmap, String label) {
        Set<Integer> colors = new HashSet<>();
        int covered = 0;
        int sampled = 0;
        for (int y = 0; y < bitmap.getHeight(); y += 4) {
            for (int x = 0; x < bitmap.getWidth(); x += 4) {
                int pixel = bitmap.getPixel(x, y);
                sampled++;
                if ((pixel >>> 24) != 0) covered++;
                colors.add(pixel);
            }
        }
        assertTrue(label + " render is blank: covered " + covered + " of " + sampled + " samples", covered * 2 > sampled);
        assertTrue(label + " render lacks detail: only " + colors.size() + " distinct colors", colors.size() > 16);
    }

    private static void assertSlider(Slider slider, float from, float to, float step, float value) {
        assertEquals("valueFrom", from, slider.getValueFrom(), 1e-4f);
        assertEquals("valueTo", to, slider.getValueTo(), 1e-4f);
        assertEquals("stepSize", step, slider.getStepSize(), 1e-4f);
        assertEquals("bound value", SliderUtil.snap(value, from, to, step), slider.getValue(), 1e-4f);
    }
}
