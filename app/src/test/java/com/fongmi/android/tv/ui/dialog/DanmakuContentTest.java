package com.fongmi.android.tv.ui.dialog;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;

import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.os.Looper;
import android.view.LayoutInflater;
import android.view.View;

import androidx.appcompat.view.ContextThemeWrapper;
import androidx.media3.common.Player;
import androidx.media3.ui.danmaku.Danmaku;

import com.fongmi.android.tv.R;
import com.fongmi.android.tv.databinding.DialogDanmakuContentBinding;
import com.fongmi.android.tv.player.PlayerManager;
import com.fongmi.android.tv.setting.DanmakuSettingTest;
import com.fongmi.android.tv.utils.Util;

import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.shadows.ShadowLooper;
import org.robolectric.annotation.Config;
import org.robolectric.annotation.GraphicsMode;
import org.robolectric.annotation.LooperMode;

import java.io.File;
import java.io.FileOutputStream;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.LongConsumer;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = 28, application = DanmakuSettingTest.TestApp.class)
@LooperMode(LooperMode.Mode.PAUSED)
public class DanmakuContentTest {

    @Test
    public void filterUsesLoadedTextAndPreservesTimelineOrder() {
        List<Danmaku> source = List.of(new Danmaku("BETA", 9000), new Danmaku("Alpha beta", 1000), new Danmaku("Other", 2000));
        List<Danmaku> rows = DanmakuContent.filter(source, "  BeTa  ");
        assertEquals(2, rows.size());
        assertEquals(1000L, rows.get(0).timeMs);
        assertEquals("BETA", rows.get(1).text);
        assertEquals(0, DanmakuContent.filter(source, "missing").size());
        assertEquals(3, source.size());
    }

    @Test
    public void jumpAddsTemporaryOffsetAndClampsWithoutOverflow() {
        assertEquals(12500L, DanmakuContent.seekPosition(10000L, 2500L, 30000L));
        assertEquals(7500L, DanmakuContent.seekPosition(10000L, -2500L, 30000L));
        assertEquals(0L, DanmakuContent.seekPosition(1000L, -3000L, -1L));
        assertEquals(30000L, DanmakuContent.seekPosition(29000L, 3000L, 30000L));
        assertEquals(Long.MAX_VALUE, DanmakuContent.seekPosition(Long.MAX_VALUE, 1000L, -1L));
    }

    @Test
    public void currentSelectionUsesShiftedTimelineAndBinarySearch() {
        List<Danmaku> rows = List.of(new Danmaku("one", 1000), new Danmaku("two", 3000), new Danmaku("three", 8000));
        assertEquals(-1, DanmakuContent.currentIndex(rows, 0L, 2000L));
        assertEquals(0, DanmakuContent.currentIndex(rows, 4999L, 2000L));
        assertEquals(1, DanmakuContent.currentIndex(rows, 5000L, 2000L));
        assertEquals(2, DanmakuContent.currentIndex(rows, 20000L, 2000L));
        assertEquals(-1, DanmakuContent.currentIndex(List.of(), 1000L, 0L));
    }

    @Test
    public void sourceOwnershipRejectsNewEpisodeAndReplacedSnapshot() {
        Object engine = new Object();
        List<Danmaku> snapshot = List.of(new Danmaku("one", 1000));
        List<Danmaku> copiedSnapshot = Collections.unmodifiableList(new ArrayList<>(snapshot));
        DanmakuContent.Owner token = new DanmakuContent.Owner(engine, "series", "episode1", snapshot);
        assertTrue(token.matches(engine, "series", "episode1", snapshot));
        assertTrue("defensive copy of same immutable cues must remain current", token.matches(engine, "series", "episode1", copiedSnapshot));
        assertFalse(token.matches(engine, "series", "episode2", snapshot));
        assertFalse(token.matches(new Object(), "series", "episode1", snapshot));
        assertFalse(token.matches(engine, "series", "episode1", List.of(new Danmaku("one", 1000))));
    }

    @Test
    public void panelFiltersFollowsAndSeeksWithTemporaryOffset() throws Exception {
        List<Danmaku> snapshot = List.of(
                new Danmaku("开场名场面", 1000),
                new Danmaku("高能预警", 4000),
                new Danmaku("结尾高能", 12000)
        );
        FakeContentPlayer player = FakeContentPlayer.create("ep1", "https://example.com/1.m3u8", snapshot, 2500L, 6500L, 60000L);
        DialogDanmakuContentBinding binding = inflate();
        AtomicInteger dismissed = new AtomicInteger();
        DanmakuContentPanel panel = new DanmakuContentPanel(binding, player, dismissed::incrementAndGet, Runnable::run);
        panel.bind();
        ShadowLooper.idleMainLooper();

        assertEquals(3, ((DanmakuContentAdapter) binding.recycler.getAdapter()).getItemCount());
        assertEquals(1, ((DanmakuContentAdapter) binding.recycler.getAdapter()).getActiveIndex());
        assertTrue(binding.current.isSelected());
        assertEquals(View.VISIBLE, binding.recycler.getVisibility());
        assertEquals(View.GONE, binding.empty.getVisibility());

        panel.setFilterNow("高能");
        ShadowLooper.idleMainLooper();
        assertFalse(binding.current.isSelected());
        assertEquals(2, ((DanmakuContentAdapter) binding.recycler.getAdapter()).getItemCount());
        assertEquals(4000L, ((DanmakuContentAdapter) binding.recycler.getAdapter()).getItem(0).timeMs);

        panel.onItemClick(((DanmakuContentAdapter) binding.recycler.getAdapter()).getItem(1));
        assertEquals(14500L, player.lastSeekMs);
        assertEquals(1, player.seekCalls);
        assertEquals(1, dismissed.get());

        panel.release();
        assertTrue(player.listeners.isEmpty());
    }

    @Test
    public void panelShowsLoadedItemsWhenPlayerReturnsFreshDefensiveListPerRead() throws Exception {
        List<Danmaku> source = List.of(new Danmaku("加载完成", 1200));
        FakeContentPlayer player = FakeContentPlayer.create("ep1", "https://example.com/1.m3u8", source, 0L, 0L, 60000L);
        player.copyItemsOnRead = true;
        DialogDanmakuContentBinding binding = inflate();
        AtomicInteger filterRuns = new AtomicInteger();
        AtomicInteger dismissed = new AtomicInteger();
        DanmakuContentPanel panel = new DanmakuContentPanel(binding, player, dismissed::incrementAndGet, task -> { filterRuns.incrementAndGet(); task.run(); });
        panel.bind();
        ShadowLooper.idleMainLooper();
        assertEquals(1, ((DanmakuContentAdapter) binding.recycler.getAdapter()).getItemCount());
        assertEquals(View.VISIBLE, binding.recycler.getVisibility());
        assertEquals(View.GONE, binding.empty.getVisibility());
        assertEquals(1, filterRuns.get());
        panel.refresh(false);
        ShadowLooper.idleMainLooper();
        assertEquals("stable defensive copy on tick must not refilter", 1, filterRuns.get());
        panel.onItemClick(((DanmakuContentAdapter) binding.recycler.getAdapter()).getItem(0));
        assertEquals(1, player.seekCalls);
        assertEquals(1200L, player.lastSeekMs);
        assertEquals(1, dismissed.get());
        panel.release();
    }

    @Test
    public void panelRejectsStaleSeekAfterEpisodeOrSnapshotChange() throws Exception {
        List<Danmaku> ep1Items = List.of(new Danmaku("第一集弹幕", 5000));
        List<Danmaku> ep2Items = List.of(new Danmaku("第二集弹幕", 9000));
        FakeContentPlayer player = FakeContentPlayer.create("ep1", "https://example.com/1.m3u8", ep1Items, 0L, 1000L, 60000L);
        DialogDanmakuContentBinding binding = inflate();
        AtomicInteger dismissed = new AtomicInteger();
        DanmakuContentPanel panel = new DanmakuContentPanel(binding, player, dismissed::incrementAndGet, Runnable::run);
        panel.bind();
        ShadowLooper.idleMainLooper();

        Danmaku staleItem = ((DanmakuContentAdapter) binding.recycler.getAdapter()).getItem(0);
        assertNotNull(staleItem);
        player.url = "https://example.com/2.m3u8";
        player.items = ep2Items;

        panel.onItemClick(staleItem);
        ShadowLooper.idleMainLooper();
        assertEquals(0, player.seekCalls);
        assertEquals(0, dismissed.get());
        assertEquals("第二集弹幕", ((DanmakuContentAdapter) binding.recycler.getAdapter()).getItem(0).text);
        panel.release();
    }

    @Test
    public void panelShowsEmptyAndNoMatchStatesCleanly() throws Exception {
        FakeContentPlayer emptyPlayer = FakeContentPlayer.create("ep1", "https://example.com/1.m3u8", List.of(), 0L, 0L, 60000L);
        DialogDanmakuContentBinding binding = inflate();
        DanmakuContentPanel panel = new DanmakuContentPanel(binding, emptyPlayer, null, Runnable::run);
        panel.bind();
        ShadowLooper.idleMainLooper();

        assertEquals(View.VISIBLE, binding.empty.getVisibility());
        assertEquals(View.GONE, binding.recycler.getVisibility());
        assertFalse(binding.current.isEnabled());
        panel.release();

        FakeContentPlayer populated = FakeContentPlayer.create("ep1", "https://example.com/1.m3u8", List.of(new Danmaku("测试弹幕", 2000)), 0L, 0L, 60000L);
        DialogDanmakuContentBinding binding2 = inflate();
        DanmakuContentPanel panel2 = new DanmakuContentPanel(binding2, populated, null, Runnable::run);
        panel2.bind();
        ShadowLooper.idleMainLooper();
        panel2.setFilterNow("不存在的关键词");
        ShadowLooper.idleMainLooper();
        assertEquals(View.VISIBLE, binding2.empty.getVisibility());
        assertEquals(View.GONE, binding2.recycler.getVisibility());
        assertTrue(binding2.current.isEnabled());
        panel2.release();
    }

    @Test public void panelRejectsOldRowWhenSameUrlStartsANewPlaybackTrace() throws Exception {
        List<Danmaku> items = List.of(new Danmaku("旧弹幕", 1000));
        FakeContentPlayer player = FakeContentPlayer.create("ep", "https://example.com/same", items, 0, 0, 30000);
        DialogDanmakuContentBinding binding = inflate();
        DanmakuContentPanel panel = new DanmakuContentPanel(binding, player, null, Runnable::run);
        panel.bind();
        ShadowLooper.idleMainLooper();
        player.trace = "new-media";
        panel.onItemClick(items.get(0));
        assertEquals(0, player.seekCalls);
        panel.release();
    }

    @Test public void nativeUnseekableOrCommandUnavailableDoesNotMutateManagerOrDismiss() throws Exception {
        List<Danmaku> items = List.of(new Danmaku("loaded", 5000));
        for (boolean[] state : List.of(new boolean[]{false, true}, new boolean[]{true, false}, new boolean[]{true, true})) {
            FakeContentPlayer player = FakeContentPlayer.create("ep", "https://example.com/1", items, 2000, 0, 30000);
            player.seekCommand = state[0];
            player.seekable = state[1];
            AtomicInteger dismisses = new AtomicInteger();
            DialogDanmakuContentBinding binding = inflate();
            DanmakuContentPanel panel = new DanmakuContentPanel(binding, player, dismisses::incrementAndGet, Runnable::run);
            panel.bind();
            ShadowLooper.idleMainLooper();
            panel.onItemClick(items.get(0));
            int expected = state[0] && state[1] ? 1 : 0;
            assertEquals(expected, player.seekCalls);
            assertEquals(expected, dismisses.get());
            if (expected == 1) assertEquals(7000L, player.lastSeekMs);
            panel.release();
        }
    }

    @Test
    @Config(sdk = 28, application = DanmakuSettingTest.TestApp.class, qualifiers = "zh-rCN-w600dp-h760dp-night-420dpi")
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    public void uiCapturesContentBrowserInChineseNight() throws Exception {
        List<Danmaku> snapshot = List.of(
                new Danmaku("前排打卡，画质很清晰", 12000),
                new Danmaku("前方高能名场面预警！", 45000),
                new Danmaku("这段配乐太顶了", 78000),
                new Danmaku("哈哈哈哈笑死我了", 112000),
                new Danmaku("弹幕护体", 156000)
        );
        FakeContentPlayer player = FakeContentPlayer.create("ep1", "https://example.com/1.m3u8", snapshot, 2000L, 48000L, 300000L);
        DialogDanmakuContentBinding binding = inflate();
        DanmakuContentPanel panel = new DanmakuContentPanel(binding, player, null, Runnable::run);
        panel.bind();
        ShadowLooper.idleMainLooper();

        View root = binding.getRoot();
        float density = root.getResources().getDisplayMetrics().density;
        int width = Math.round(600 * density);
        int height = Math.round(760 * density);
        root.measure(View.MeasureSpec.makeMeasureSpec(width, View.MeasureSpec.EXACTLY), View.MeasureSpec.makeMeasureSpec(height, View.MeasureSpec.EXACTLY));
        root.layout(0, 0, root.getMeasuredWidth(), root.getMeasuredHeight());

        assertEquals(width, root.getWidth());
        assertEquals(height, root.getHeight());
        assertTrue("title must have size", binding.title.getWidth() > 0 && binding.title.getHeight() > 0);
        assertTrue("content title text missing", binding.title.getText().toString().length() > 0);
        assertTrue("recycler must render rows", binding.recycler.getChildCount() >= 3);
        assertFalse("current position label missing", binding.current.getText().toString().isBlank());
        assertTrue("current position text layout missing", binding.current.getLayout() != null && binding.current.getLayout().getLineWidth(0) > 0);
        Bitmap currentBitmap = Bitmap.createBitmap(binding.current.getWidth(), binding.current.getHeight(), Bitmap.Config.ARGB_8888);
        try {
            binding.current.draw(new Canvas(currentBitmap));
            assertTrue("current button label must be visible in image", brightGlyphs(currentBitmap) > 0);
        } finally { currentBitmap.recycle(); }

        File directory = new File("build/reports/danmaku-ui");
        assertTrue(directory.isDirectory() || directory.mkdirs());
        String flavor = Util.isLeanback() ? "leanback" : "mobile";
        File file = new File(directory, "danmaku-" + flavor + "-zh-night-content.png");
        Bitmap bitmap = Bitmap.createBitmap(root.getWidth(), root.getHeight(), Bitmap.Config.ARGB_8888);
        try {
            root.draw(new Canvas(bitmap));
            assertNonBlank(bitmap, flavor + "/content");
            try (FileOutputStream out = new FileOutputStream(file)) {
                assertTrue(bitmap.compress(Bitmap.CompressFormat.PNG, 100, out));
            }
            assertTrue(file.length() > 0);
        } finally {
            bitmap.recycle();
            panel.release();
        }
    }

    private DialogDanmakuContentBinding inflate() {
        ContextThemeWrapper context = new ContextThemeWrapper(RuntimeEnvironment.getApplication(), R.style.Theme_App);
        return DialogDanmakuContentBinding.inflate(LayoutInflater.from(context));
    }

    private static void assertNonBlank(Bitmap bitmap, String label) {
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
        assertTrue(label + " blank", covered * 2 > sampled);
        assertTrue(label + " flat", colors.size() > 16);
    }

    private static int brightGlyphs(Bitmap bitmap) {
        int count = 0;
        for (int y = 0; y < bitmap.getHeight(); y += 2) for (int x = 0; x < bitmap.getWidth(); x += 2) {
            int pixel = bitmap.getPixel(x, y);
            if (((pixel >>> 24) & 255) > 180 && ((pixel >> 16) & 255) > 180 && ((pixel >> 8) & 255) > 180 && (pixel & 255) > 180) count++;
        }
        return count;
    }

    public static final class FakeContentPlayer extends PlayerManager {
        Player nativePlayer;
        boolean seekable;
        boolean seekCommand;
        String key;
        String trace;
        String url;
        List<Danmaku> items;
        boolean copyItemsOnRead;
        long offsetMs;
        long positionMs;
        long durationMs;
        long lastSeekMs = -1L;
        int seekCalls;
        List<LongConsumer> listeners;

        private FakeContentPlayer() {
            super(null);
        }

        static FakeContentPlayer create(String key, String url, List<Danmaku> items, long offsetMs, long positionMs, long durationMs) throws Exception {
            Class<?> unsafe = Class.forName("sun.misc.Unsafe");
            var field = unsafe.getDeclaredField("theUnsafe");
            field.setAccessible(true);
            FakeContentPlayer result = (FakeContentPlayer) unsafe.getMethod("allocateInstance", Class.class).invoke(field.get(null), FakeContentPlayer.class);
            result.seekable = true;
            result.seekCommand = true;
            result.nativePlayer = (Player) java.lang.reflect.Proxy.newProxyInstance(Player.class.getClassLoader(), new Class<?>[]{Player.class}, (proxy, method, args) -> {
                if (method.getName().equals("isCommandAvailable")) return result.seekCommand && ((Integer) args[0]) == Player.COMMAND_SEEK_IN_CURRENT_MEDIA_ITEM;
                if (method.getName().equals("isCurrentMediaItemSeekable")) return result.seekable;
                if (method.getName().equals("equals")) return proxy == args[0];
                if (method.getName().equals("hashCode")) return System.identityHashCode(proxy);
                if (method.getName().equals("toString")) return "NativePlayerFixture";
                throw new UnsupportedOperationException(method.getName());
            });
            result.key = key;
            result.trace = "current-media";
            result.url = url;
            result.items = items;
            result.offsetMs = offsetMs;
            result.positionMs = positionMs;
            result.durationMs = durationMs;
            result.listeners = new ArrayList<>();
            return result;
        }

        @Override public boolean isReleased() { return false; }
        @Override public Player getPlayer() { return nativePlayer; }
        @Override public String getKey() { return key; }
        @Override public String getPlaybackTraceId() { return trace; }
        @Override public String getUrl() { return url; }
        @Override public long getPosition() { return positionMs; }
        @Override public long getDuration() { return durationMs; }
        @Override public List<Danmaku> getDanmakuItems() { return copyItemsOnRead ? Collections.unmodifiableList(new ArrayList<>(items)) : items; }
        @Override public long getDanmakuTimeOffsetMs() { return offsetMs; }
        @Override public void setDanmakuTimeOffsetMs(long value) {
            offsetMs = value;
            for (LongConsumer l : List.copyOf(listeners)) l.accept(offsetMs);
        }
        @Override public void addDanmakuTimeOffsetListener(LongConsumer listener) {
            if (!listeners.contains(listener)) listeners.add(listener);
            listener.accept(offsetMs);
        }
        @Override public void removeDanmakuTimeOffsetListener(LongConsumer listener) { listeners.remove(listener); }
        @Override public void seekTo(long time) { lastSeekMs = time; seekCalls++; }
    }
}
