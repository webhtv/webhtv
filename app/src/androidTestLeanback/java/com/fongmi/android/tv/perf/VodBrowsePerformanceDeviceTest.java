package com.fongmi.android.tv.perf;

import android.app.Instrumentation;
import android.graphics.Bitmap;
import android.os.Bundle;
import android.os.Handler;
import android.os.HandlerThread;
import android.os.SystemClock;
import android.util.Base64;
import android.view.FrameMetrics;
import android.view.KeyEvent;
import android.view.View;
import android.view.Window;

import androidx.annotation.NonNull;
import androidx.leanback.widget.ArrayObjectAdapter;
import androidx.leanback.widget.ItemBridgeAdapter;
import androidx.leanback.widget.ListRow;
import androidx.leanback.widget.Presenter;
import androidx.recyclerview.widget.RecyclerView;
import androidx.test.core.app.ActivityScenario;
import androidx.test.ext.junit.runners.AndroidJUnit4;
import androidx.test.filters.SdkSuppress;
import androidx.test.platform.app.InstrumentationRegistry;

import com.fongmi.android.tv.Product;
import com.fongmi.android.tv.R;
import com.fongmi.android.tv.bean.Style;
import com.fongmi.android.tv.bean.Vod;
import com.fongmi.android.tv.databinding.FragmentTypeBinding;
import com.fongmi.android.tv.theme.TmdbScrimHostActivity;
import com.fongmi.android.tv.ui.custom.CustomRowPresenter;
import com.fongmi.android.tv.ui.custom.CustomVerticalGridView;
import com.fongmi.android.tv.ui.presenter.VodPresenter;
import com.fongmi.android.tv.utils.ResUtil;

import org.junit.Test;
import org.junit.runner.RunWith;

import java.io.ByteArrayOutputStream;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

@RunWith(AndroidJUnit4.class)
@SdkSuppress(minSdkVersion = 26)
public class VodBrowsePerformanceDeviceTest {
    private static final int ROWS = 14;
    private static final int COLUMNS = 5;
    private static final int DISTANCE = 10;
    private static final int MAX_FRAMES = 1024;
    private static final long FRAME_BUDGET_NS = 16_666_667L;
    private final Instrumentation instrument = InstrumentationRegistry.getInstrumentation();

    @Test
    public void measureFixedCatalogDpadMovement() throws InterruptedException {
        String poster = poster();
        for (int run = 1; run <= 3; run++) measure(run, poster);
    }

    private void measure(int run, String poster) throws InterruptedException {
        var gridRef = new AtomicReference<CustomVerticalGridView>();
        var cardsRef = new AtomicReference<TimedPresenter>();
        var focus = new ArrayList<Long>();
        var measures = new Frames();
        var thread = new HandlerThread("catalog-frame-metrics");
        thread.start();
        Handler metricsHandler = new Handler(thread.getLooper());
        Window.OnFrameMetricsAvailableListener listener = (window, frame, dropped) -> measures.observe(frame, dropped);
        try (var scenario = ActivityScenario.launch(TmdbScrimHostActivity.class)) {
            scenario.onActivity(activity -> {
                var binding = FragmentTypeBinding.inflate(activity.getLayoutInflater());
                var cards = new TimedPresenter();
                var rows = new ArrayObjectAdapter(new CustomRowPresenter(ResUtil.dpOf(R.dimen.webhtv_size_tv_card_gap), true));
                for (int i = 0; i < ROWS; i++) {
                    var columns = new ArrayObjectAdapter(cards);
                    var items = new ArrayList<Vod>();
                    for (int j = 0; j < COLUMNS; j++) {
                        int id = i * COLUMNS + j;
                        var vod = new Vod();
                        vod.setId(Integer.toString(id));
                        vod.setName("Fixture " + id);
                        vod.setYear("2020");
                        vod.setRemarks("HD");
                        vod.setPic(poster);
                        items.add(vod);
                    }
                    columns.addAll(0, items);
                    rows.add(new ListRow(columns));
                }
                var grid = binding.recycler;
                grid.setAdapter(new ItemBridgeAdapter(rows));
                grid.setVerticalSpacing(ResUtil.dp2px(16));
                binding.progressLayout.showContent();
                activity.setContentView(binding.getRoot());
                grid.setSelectedPosition(0);
                grid.post(grid::requestFocus);
                gridRef.set(grid);
                cardsRef.set(cards);
            });
            var grid = gridRef.get();
            awaitRow(grid, 0);
            move(grid, KeyEvent.KEYCODE_DPAD_DOWN, 1);
            move(grid, KeyEvent.KEYCODE_DPAD_UP, 0);

            scenario.onActivity(activity -> {
                activity.getWindow().addOnFrameMetricsAvailableListener(listener, metricsHandler);
                cardsRef.get().recording = true;
                measures.started = System.nanoTime();
            });
            try {
                for (int i = 1; i <= DISTANCE; i++) focus.add(move(grid, KeyEvent.KEYCODE_DPAD_DOWN, i));
                for (int i = DISTANCE - 1; i >= 0; i--) focus.add(move(grid, KeyEvent.KEYCODE_DPAD_UP, i));
            } finally {
                scenario.onActivity(activity -> {
                    measures.ended = System.nanoTime();
                    cardsRef.get().recording = false;
                    activity.getWindow().removeOnFrameMetricsAvailableListener(listener);
                });
            }
            var drained = new CountDownLatch(1);
            assertTrue("frame metrics handler stopped", metricsHandler.post(drained::countDown));
            assertTrue("frame metrics handler did not drain", drained.await(3, TimeUnit.SECONDS));
            var binds = new AtomicReference<List<Long>>();
            scenario.onActivity(activity -> binds.set(List.copyOf(cardsRef.get().elapsed)));
            publish(run, focus, binds.get(), measures);
        } finally {
            thread.quitSafely();
            thread.join(2000);
        }
    }

    private long move(CustomVerticalGridView grid, int key, int expected) {
        long start = System.nanoTime();
        instrument.sendKeyDownUpSync(key);
        awaitRow(grid, expected);
        return System.nanoTime() - start;
    }

    private void awaitRow(CustomVerticalGridView grid, int expected) {
        long deadline = SystemClock.uptimeMillis() + 2500;
        var focused = new AtomicBoolean();
        do {
            instrument.runOnMainSync(() -> {
                View child = grid.getFocusedChild();
                focused.set(child != null && child.hasFocus() && grid.hasWindowFocus()
                        && grid.getChildAdapterPosition(child) == expected
                        && grid.getSelectedPosition() == expected
                        && grid.getScrollState() == RecyclerView.SCROLL_STATE_IDLE);
            });
            if (focused.get()) return;
            SystemClock.sleep(16);
        } while (SystemClock.uptimeMillis() < deadline);
        fail("D-pad did not settle on fixture row " + expected);
    }

    private static void publish(int run, List<Long> focus, List<Long> binds, Frames frames) {
        assertTrue("focus trace incomplete", focus.size() == DISTANCE * 2);
        assertTrue("no real card bindings", !binds.isEmpty());
        assertTrue("insufficient in-window frame metrics", frames.durations.size() >= focus.size());
        assertTrue("frame trace overflowed", !frames.overflow);
        long overBudget = frames.durations.stream().filter(value -> value > FRAME_BUDGET_NS).count();
        String line = String.format(Locale.ROOT,
                "catalog-perf-v1 run=%d actions=%d frames=%d over_16_7ms=%d frame_p50_us=%d frame_p95_us=%d focus_p95_us=%d bind_count=%d bind_p95_us=%d dropped=%d",
                run, focus.size(), frames.durations.size(), overBudget, percentileUs(frames.durations, 50),
                percentileUs(frames.durations, 95), percentileUs(focus, 95), binds.size(), percentileUs(binds, 95), frames.dropped);
        var report = new Bundle(1);
        report.putString("stream", line + "\n");
        InstrumentationRegistry.getInstrumentation().sendStatus(0, report);
    }

    private static long percentileUs(List<Long> samples, int percentile) {
        var sorted = new ArrayList<>(samples);
        sorted.sort(Long::compare);
        return sorted.get((sorted.size() * percentile + 99) / 100 - 1) / 1000;
    }

    private static String poster() {
        var bitmap = Bitmap.createBitmap(320, 480, Bitmap.Config.ARGB_8888);
        try {
            bitmap.eraseColor(0xff315884);
            var encoded = new ByteArrayOutputStream();
            assertTrue(bitmap.compress(Bitmap.CompressFormat.PNG, 100, encoded));
            return "data:image/png;base64," + Base64.encodeToString(encoded.toByteArray(), Base64.NO_WRAP);
        } finally {
            bitmap.recycle();
        }
    }

    private static final class TimedPresenter extends VodPresenter {
        private final List<Long> elapsed = new ArrayList<>();
        private boolean recording;

        TimedPresenter() {
            super(new OnClickListener() {
                @Override public void onItemClick(Vod item) { }
                @Override public boolean onLongClick(Vod item) { return false; }
            }, Style.rect(), Product.getSpec(ResUtil.dp2px(48 + 16 * (COLUMNS - 1)), COLUMNS, Style.rect()));
        }

        @Override
        public void onBindViewHolder(@NonNull Presenter.ViewHolder holder, Object item) {
            long start = recording ? System.nanoTime() : 0;
            super.onBindViewHolder(holder, item);
            if (recording) elapsed.add(System.nanoTime() - start);
        }
    }

    private static final class Frames {
        private final List<Long> durations = new ArrayList<>();
        private volatile long started = Long.MAX_VALUE;
        private volatile long ended = Long.MAX_VALUE;
        private long dropped;
        private boolean overflow;

        void observe(FrameMetrics frame, int lost) {
            long intended = frame.getMetric(FrameMetrics.INTENDED_VSYNC_TIMESTAMP);
            long duration = frame.getMetric(FrameMetrics.TOTAL_DURATION);
            if (intended < started || intended >= ended || duration <= 0 || frame.getMetric(FrameMetrics.FIRST_DRAW_FRAME) != 0) return;
            dropped += lost;
            if (durations.size() < MAX_FRAMES) durations.add(duration);
            else overflow = true;
        }
    }
}
