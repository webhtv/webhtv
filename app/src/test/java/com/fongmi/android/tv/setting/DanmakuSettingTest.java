package com.fongmi.android.tv.setting;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;

import android.content.res.Configuration;
import android.graphics.Bitmap;
import android.graphics.Canvas;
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
import com.github.catvod.utils.Prefers;
import com.google.android.material.slider.Slider;

import org.junit.Before;
import org.junit.Test;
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
import java.util.HashSet;
import java.util.Set;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = 28, application = DanmakuSettingTest.TestApp.class)
@LooperMode(LooperMode.Mode.PAUSED)
public class DanmakuSettingTest {

    private static final long MAX_TIME_OFFSET_MS = 300000L;
    private static final String PANEL_CLASS = "com.fongmi.android.tv.ui.dialog.DanmakuSettingPanel";
    private static final String[] PAGE_NAMES = {"appearance", "timing", "density", "display"};

    public static class TestApp extends App {
        @Override
        public void onCreate() {
            Init.set(this);
        }
    }

    private DialogDanmakuSettingBinding binding;
    private Object panel;
    private Method showTab;

    @Before
    public void setUp() {
        Prefers.getPrefers().edit().clear().commit();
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
        DanmakuSetting.putTimeOffsetMs(1500L);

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
        assertEquals(1500L, config.timeOffsetMs);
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
        assertEquals(DanmakuSetting.getDefaultMaxOnScreen(), DanmakuSetting.getMaxOnScreen());
        assertEquals(DanmakuSetting.getDefaultScrollAreaRatio(), DanmakuSetting.getScrollAreaRatio(), 1e-4f);

        DanmakuSetting.putMaxOnScreen(320);
        DanmakuSetting.putScrollAreaRatio(0.9f);
        DanmakuSetting.putScrollGapRatio(2.0f);
        DanmakuSetting.putLineSpacing(1.9f);
        DanmakuSetting.putMaxScrollLines(13);
        DanmakuSetting.putMaxTopLines(7);
        DanmakuSetting.putMaxBottomLines(5);
        DanmakuSetting.resetDensity();

        assertEquals(DanmakuSetting.getDefaultMaxOnScreen(), DanmakuSetting.getMaxOnScreen());
        assertEquals(DanmakuSetting.getDefaultScrollAreaRatio(), DanmakuSetting.getScrollAreaRatio(), 1e-4f);
        assertEquals(defaults.scrollGapRatio, DanmakuSetting.getScrollGapRatio(), 1e-4f);
        assertEquals(defaults.lineSpacing, DanmakuSetting.getLineSpacing(), 1e-4f);
        assertEquals(defaults.maxScrollLines, DanmakuSetting.getMaxScrollLines());
        assertEquals(defaults.maxTopLines, DanmakuSetting.getMaxTopLines());
        assertEquals(defaults.maxBottomLines, DanmakuSetting.getMaxBottomLines());
        assertEquals(DanmakuSetting.getDefaultMaxOnScreen(), DanmakuSetting.getConfig().maxOnScreen);
        assertEquals(DanmakuSetting.getDefaultScrollAreaRatio(), DanmakuSetting.getConfig().scrollAreaRatio, 1e-4f);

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
        DanmakuSetting.resetAppearance();
        assertEquals(defaults.textScale, DanmakuSetting.getTextScale(), 1e-4f);
    }

    @Test
    public void persistentTimeOffsetSurvivesConfigRebuildAndResetsWithTiming() {
        assertEquals(0L, DanmakuSetting.getTimeOffsetMs());
        assertEquals(0L, DanmakuSetting.getConfig().timeOffsetMs);

        DanmakuSetting.putTimeOffsetMs(4000L);
        assertEquals(4000L, DanmakuSetting.getTimeOffsetMs());
        assertEquals(4000L, DanmakuSetting.getConfig().timeOffsetMs);
        assertEquals(4000L, DanmakuSetting.getConfig().timeOffsetMs);

        DanmakuSetting.putTimeOffsetMs(MAX_TIME_OFFSET_MS);
        assertEquals(MAX_TIME_OFFSET_MS, DanmakuSetting.getTimeOffsetMs());
        DanmakuSetting.putTimeOffsetMs(MAX_TIME_OFFSET_MS + 1L);
        assertEquals(MAX_TIME_OFFSET_MS, DanmakuSetting.getTimeOffsetMs());
        DanmakuSetting.putTimeOffsetMs(-MAX_TIME_OFFSET_MS);
        assertEquals(-MAX_TIME_OFFSET_MS, DanmakuSetting.getTimeOffsetMs());
        DanmakuSetting.putTimeOffsetMs(-MAX_TIME_OFFSET_MS - 1L);
        assertEquals(-MAX_TIME_OFFSET_MS, DanmakuSetting.getTimeOffsetMs());

        DanmakuSetting.putTimeOffsetMs(2400L);
        DanmakuSetting.putDurationMs(12000L);
        DanmakuSetting.putFixedDurationMs(7000L);
        DanmakuSetting.resetTiming();
        assertEquals(0L, DanmakuSetting.getTimeOffsetMs());
        assertEquals(0L, DanmakuSetting.getConfig().timeOffsetMs);
        assertEquals(DanmakuConfig.DEFAULT.durationMs, DanmakuSetting.getDurationMs());
        assertEquals(DanmakuConfig.DEFAULT.fixedDurationMs, DanmakuSetting.getFixedDurationMs());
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
                // Mobile tabs take their highlight from the XML state_selected selector; leanback has no checked-state
                // propagation for programmatic switches, so the panel drives the colour explicitly.
                if (!Util.isLeanback()) continue;
                assertEquals("highlight colour for tab " + other + " after programmatic showTab(" + index + ")", other == index ? 0xFFB9C6FF : 0x99FFFFFF, tabs[other].getCurrentTextColor());
            }
        }
    }

    @Test
    public void uiSlidersKeepIndependentCapsAndPersistentOffsetRange() throws Exception {
        DanmakuSetting.putTimeOffsetMs(4000L);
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

        DanmakuSetting.putTimeOffsetMs(MAX_TIME_OFFSET_MS + 1L);
        assertEquals(MAX_TIME_OFFSET_MS, DanmakuSetting.getTimeOffsetMs());
        bindPanel();
        assertSlider(binding.timing.timeOffsetSlider, -300000f, 300000f, 1000f, 300000f);
        assertEquals("300.0s", binding.timing.timeOffsetValue.getText().toString());
    }

    @Test
    public void uiResetAppliesToCurrentPageThenAllPagesOnLongPress() throws Exception {
        DanmakuSetting.putTextScale(2.5f);
        DanmakuSetting.putDurationMs(11000L);
        DanmakuSetting.putTimeOffsetMs(12000L);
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
        assertEquals(12000L, DanmakuSetting.getTimeOffsetMs());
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
        assertEquals(0L, DanmakuSetting.getTimeOffsetMs());
        assertEquals(0f, binding.timing.timeOffsetSlider.getValue(), 1e-4f);
        assertEquals("0.0s", binding.timing.timeOffsetValue.getText().toString());
        assertEquals(DanmakuConfig.DEFAULT.showScroll, binding.display.showScrollSwitch.isChecked());
    }

    @Test
    @Config(sdk = 28, application = DanmakuSettingTest.TestApp.class, qualifiers = "zh-rCN-w600dp-h760dp-night-420dpi")
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    public void uiCapturesFourPagesInChineseNight() throws Exception {
        Configuration configuration = RuntimeEnvironment.getApplication().getResources().getConfiguration();
        assertEquals(Configuration.UI_MODE_NIGHT_YES, configuration.uiMode & Configuration.UI_MODE_NIGHT_MASK);
        assertEquals("zh", configuration.getLocales().get(0).getLanguage());
        assertEquals("CN", configuration.getLocales().get(0).getCountry());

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
            Bitmap bitmap = Bitmap.createBitmap(root.getWidth(), root.getHeight(), Bitmap.Config.ARGB_8888);
            try {
                root.draw(new Canvas(bitmap));
                assertRenderHasContent(bitmap, flavor + "/" + PAGE_NAMES[index]);
                File file = new File(directory, "danmaku-" + flavor + "-zh-night-" + PAGE_NAMES[index] + ".png");
                try (FileOutputStream output = new FileOutputStream(file)) {
                    assertTrue(bitmap.compress(Bitmap.CompressFormat.PNG, 100, output));
                }
                assertTrue(file.getPath() + " is empty", file.length() > 0);
            } finally {
                bitmap.recycle();
            }
        }
    }

    private void bindPanel() throws Exception {
        ContextThemeWrapper context = new ContextThemeWrapper(RuntimeEnvironment.getApplication(), R.style.Theme_App);
        binding = DialogDanmakuSettingBinding.inflate(LayoutInflater.from(context));
        Class<?> type = Class.forName(PANEL_CLASS);
        Constructor<?> constructor = type.getDeclaredConstructor(DialogDanmakuSettingBinding.class, PlayerManager.class);
        constructor.setAccessible(true);
        panel = constructor.newInstance(binding, null);
        Method bind = type.getDeclaredMethod("bind");
        bind.setAccessible(true);
        bind.invoke(panel);
        showTab = type.getDeclaredMethod("showTab", int.class);
        showTab.setAccessible(true);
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
