package com.fongmi.android.tv.perf;

import android.app.Instrumentation;
import android.content.Context;
import android.content.ContextWrapper;
import android.graphics.Bitmap;
import android.graphics.drawable.BitmapDrawable;
import android.graphics.drawable.Drawable;
import android.os.Bundle;
import android.os.Handler;
import android.os.HandlerThread;
import android.os.SystemClock;
import android.util.AttributeSet;
import android.util.Base64;
import android.view.FrameMetrics;
import android.view.KeyEvent;
import android.view.LayoutInflater;
import android.view.View;
import android.view.Window;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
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
import com.google.android.material.imageview.ShapeableImageView;

import org.junit.Test;
import org.junit.runner.RunWith;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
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
    public void measureFixedCatalogDpadMovement() throws IOException, InterruptedException {
        String poster = poster();
        boolean profiling = "true".equals(InstrumentationRegistry.getArguments().getString("catalogProfile"));
        for (int run = 1; run <= 3; run++) measure(run, poster, profiling);
    }

    private void measure(int run, String poster, boolean profiling) throws IOException, InterruptedException {
        var gridRef = new AtomicReference<CustomVerticalGridView>();
        var cardsRef = new AtomicReference<TimedPresenter>();
        var focus = new ArrayList<Long>();
        var measures = new Frames(profiling);
        Profile profile = profiling ? new Profile() : null;
        var thread = new HandlerThread("catalog-frame-metrics");
        thread.start();
        Handler metricsHandler = new Handler(thread.getLooper());
        Window.OnFrameMetricsAvailableListener listener = (window, frame, dropped) -> measures.observe(frame, dropped);
        try (var scenario = ActivityScenario.launch(TmdbScrimHostActivity.class)) {
            scenario.onActivity(activity -> {
                LayoutInflater inflater = activity.getLayoutInflater();
                var binding = FragmentTypeBinding.inflate(profile == null ? inflater : profile.wrap(inflater));
                var cards = new TimedPresenter(profile);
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
                    if (profile != null) profile.listening = false;
                    activity.getWindow().removeOnFrameMetricsAvailableListener(listener);
                });
            }
            var drained = new CountDownLatch(1);
            assertTrue("frame metrics handler stopped", metricsHandler.post(drained::countDown));
            assertTrue("frame metrics handler did not drain", drained.await(3, TimeUnit.SECONDS));
            var binds = new AtomicReference<List<Long>>();
            scenario.onActivity(activity -> binds.set(List.copyOf(cardsRef.get().elapsed)));
            publish(run, focus, binds.get(), measures);
            if (profile != null) {
                Path output = instrument.getTargetContext().getFilesDir().toPath().resolve("tv32-catalog-profile-" + run + ".csv");
                profile.write(output, measures);
            }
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
        private final Profile profile;
        private boolean recording;

        TimedPresenter(Profile profile) {
            super(new OnClickListener() {
                @Override public void onItemClick(Vod item) { }
                @Override public boolean onLongClick(Vod item) { return false; }
            }, Style.rect(), Product.getSpec(ResUtil.dp2px(48 + 16 * (COLUMNS - 1)), COLUMNS, Style.rect()));
            this.profile = profile;
        }

        @Override
        public void onBindViewHolder(@NonNull Presenter.ViewHolder holder, Object item) {
            long start = recording ? System.nanoTime() : 0;
            super.onBindViewHolder(holder, item);
            if (recording) {
                long end = System.nanoTime();
                elapsed.add(end - start);
                if (profile != null) profile.binds.add(new Bind(start, end));
            }
        }
    }

    private record Bind(long start, long end) { }

    private static final class Profile {
        private final List<Bind> binds = new ArrayList<>();
        private final List<Bind> imageApplies = new ArrayList<>();
        private boolean listening = true;
        private boolean imageOverflow;

        LayoutInflater wrap(LayoutInflater original) {
            return LayoutInflater.from(new ContextWrapper(original.getContext()) {
                private final LayoutInflater inflater = createInflater();

                private LayoutInflater createInflater() {
                    LayoutInflater copy = original.cloneInContext(this);
                    copy.setFactory2(new LayoutInflater.Factory2() {
                        @Override
                        public View onCreateView(View parent, String name, Context context, AttributeSet attrs) {
                            return onCreateView(name, context, attrs);
                        }

                        @Override
                        public View onCreateView(String name, Context context, AttributeSet attrs) {
                            if (!ShapeableImageView.class.getName().equals(name)
                                    || attrs.getAttributeResourceValue("http://schemas.android.com/apk/res/android", "id", View.NO_ID) != R.id.image) {
                                return null;
                            }
                            return new ProfiledPoster(context, attrs, Profile.this);
                        }
                    });
                    return copy;
                }

                @Override
                public Object getSystemService(String name) {
                    return Context.LAYOUT_INFLATER_SERVICE.equals(name) ? inflater : super.getSystemService(name);
                }
            });
        }

        void observeImage(long start, long end) {
            if (!listening) return;
            if (imageApplies.size() < MAX_FRAMES) imageApplies.add(new Bind(start, end));
            else imageOverflow = true;
        }

        void write(Path output, Frames frames) throws IOException {
            assertTrue("profile lost frame callbacks", frames.callbackDrops == 0);
            assertTrue("profile image callbacks overflowed", !imageOverflow);
            assertTrue("profile did not observe fixture bitmap assignments", !imageApplies.isEmpty());
            try (var out = Files.newBufferedWriter(output, StandardCharsets.UTF_8)) {
                out.write("catalog-frame-profile-v3," + (frames.ended - frames.started) + "," + frames.callbackDrops);
                out.newLine();
                for (long[] frame : frames.phases) {
                    out.write("f");
                    for (long value : frame) out.write("," + value);
                    out.newLine();
                }
                for (Bind bind : binds) {
                    out.write("b," + (bind.start() - frames.started) + "," + (bind.end() - frames.started));
                    out.newLine();
                }
                for (Bind apply : imageApplies) {
                    out.write("i," + (apply.start() - frames.started) + "," + (apply.end() - frames.started));
                    out.newLine();
                }
            }
        }
    }

    private static final class ProfiledPoster extends ShapeableImageView {
        private final Profile profile;

        ProfiledPoster(Context context, AttributeSet attrs, Profile profile) {
            super(context, attrs);
            this.profile = profile;
        }

        @Override
        public void setImageDrawable(@Nullable Drawable drawable) {
            if (profile == null || !(drawable instanceof BitmapDrawable)) {
                super.setImageDrawable(drawable);
                return;
            }
            long start = System.nanoTime();
            super.setImageDrawable(drawable);
            profile.observeImage(start, System.nanoTime());
        }
    }

    private static final class Frames {
        private final List<Long> durations = new ArrayList<>();
        private final List<long[]> phases;
        private volatile long started = Long.MAX_VALUE;
        private volatile long ended = Long.MAX_VALUE;
        private long dropped;
        private long callbackDrops;
        private boolean overflow;

        Frames(boolean profiling) {
            phases = profiling ? new ArrayList<>() : null;
        }

        void observe(FrameMetrics frame, int lost) {
            if (phases != null) callbackDrops += lost;
            long intended = frame.getMetric(FrameMetrics.INTENDED_VSYNC_TIMESTAMP);
            long duration = frame.getMetric(FrameMetrics.TOTAL_DURATION);
            if (intended < started || intended >= ended || duration <= 0 || frame.getMetric(FrameMetrics.FIRST_DRAW_FRAME) != 0) return;
            dropped += lost;
            if (durations.size() < MAX_FRAMES) {
                durations.add(duration);
                if (phases != null) {
                    long[] parts = new long[2 + FrameMetrics.TOTAL_DURATION];
                    parts[0] = intended - started;
                    parts[1] = duration;
                    for (int metric = 0; metric < FrameMetrics.TOTAL_DURATION; metric++) {
                        parts[metric + 2] = frame.getMetric(metric);
                    }
                    phases.add(parts);
                }
            } else overflow = true;
        }
    }
}
