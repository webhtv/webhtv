package com.fongmi.android.tv.ui.activity;

import static org.junit.Assert.*;
import static org.junit.Assume.assumeTrue;

import android.app.Activity;
import android.app.Instrumentation;
import android.content.Intent;
import android.graphics.Bitmap;
import android.graphics.Rect;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.view.View;
import android.view.ViewGroup;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import androidx.test.ext.junit.runners.AndroidJUnit4;
import androidx.test.platform.app.InstrumentationRegistry;

import com.fongmi.android.tv.BuildConfig;
import com.fongmi.android.tv.R;
import com.fongmi.android.tv.bean.Vod;
import com.fongmi.android.tv.metadata.DetailMetadata.Identity;
import com.fongmi.android.tv.metadata.DetailMetadata.MediaType;
import com.fongmi.android.tv.metadata.DetailMetadata.Query;
import com.fongmi.android.tv.metadata.DetailMetadata.Resource;
import com.fongmi.android.tv.metadata.DetailMetadata.Source;
import com.fongmi.android.tv.metadata.MetadataAccess;
import com.fongmi.android.tv.metadata.MetadataComments.Entry;
import com.fongmi.android.tv.metadata.MetadataComments.Kind;
import com.fongmi.android.tv.metadata.MetadataCommentsController;
import com.fongmi.android.tv.metadata.MetadataCommentsState.Status;
import com.fongmi.android.tv.metadata.MetadataCommentsState.Tab;
import com.fongmi.android.tv.metadata.MetadataRepository;
import com.fongmi.android.tv.metadata.provider.DoubanMetadataProvider;
import com.fongmi.android.tv.ui.custom.MetadataCommentsView;

import org.junit.Test;
import org.junit.runner.RunWith;

import java.io.File;
import java.io.FileOutputStream;
import java.lang.reflect.Field;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Supplier;

/** Opt-in public network smoke test. No provider override, seeded pin, or app metadata preference writes. */
@RunWith(AndroidJUnit4.class)
public class LiveMetadataCommentsDeviceTest {
    private static final String DEFAULT_TITLE = "武动乾坤";
    private final Instrumentation ins = InstrumentationRegistry.getInstrumentation();
    private Activity host;
    private MetadataCommentsController controller;
    private MetadataCommentsView comments;
    private ScrollView scroll;

    @Test public void exactTvIdentityLoadsAndRendersLiveDoubanComments() throws Exception {
        String pkg = ins.getTargetContext().getPackageName();
        Bundle args = InstrumentationRegistry.getArguments();
        assumeTrue("requires isolated fixture APK", pkg.equals("com.silent.android.webhtv.meta3ephone")
                || pkg.equals("com.silent.android.webhtv.meta3etv"));
        assumeTrue("requires explicit live network opt-in", "true".equals(args.getString("liveComments")));
        String title = args.getString("liveTitle", DEFAULT_TITLE);
        int year = Integer.parseInt(args.getString("liveYear", "2018"));
        String expectedId = args.getString("liveId", DEFAULT_TITLE.equals(title) && year == 2018 ? "26756260" : "");
        Vod vod = new Vod();
        vod.setName(title);
        vod.setYear(Integer.toString(year));
        vod.setTypeName(args.getString("liveType", "tv"));
        Query query = MetadataAccess.query(vod);
        assertEquals("source must resolve as TV", MediaType.TV, query.type());
        assertFalse("exact title required", query.title().isEmpty());
        assertTrue("exact year required", query.year() > 0);
        File dir = ins.getTargetContext().getExternalFilesDir("meta3i-live-comments");
        assertNotNull(dir);
        assertTrue(dir.isDirectory() || dir.mkdirs());
        File run = new File(dir, "run-" + System.currentTimeMillis());
        assertTrue(run.mkdir());
        System.out.println("Live Douban evidence: " + run.getAbsolutePath());
        StringBuilder evidence = new StringBuilder("package=").append(pkg).append(" title=").append(query.title())
                .append(" year=").append(query.year()).append(" sourceType=").append(vod.getTypeName())
                .append(" queryType=").append(query.type()).append(" expectedId=").append(expectedId).append('\n');
        Resource resource = new Resource("isolated-live-comments", "exact-tv-source", "unbound-subject");
        MetadataRepository repository = new MetadataRepository(List.of(new DoubanMetadataProvider()),
                new MetadataRepository.Bindings() {
                    @Override public Identity get(Resource ignored) { return null; }
                    @Override public void put(Resource ignored, Identity identity) { throw new AssertionError("no pin writes"); }
                    @Override public void clear(Resource ignored) { throw new AssertionError("no pin deletes"); }
                }, source -> source == Source.DOUBAN, Clock.systemUTC());
        ExecutorService worker = Executors.newSingleThreadExecutor();
        try {
            launch(title, year, repository, resource, query, worker);
            Tab shortTab = awaitResult(Kind.SHORT);
            Identity identity = onUi(this::identity);
            evidence.append("resolved=").append(identity).append('\n');
            record(evidence, Kind.SHORT, shortTab);
            assertNotNull("exact real Douban identity; SHORT status=" + shortTab.status(), identity);
            assertEquals(Source.DOUBAN, identity.source());
            assertEquals(MediaType.TV, identity.type());
            if (!expectedId.isEmpty()) assertEquals("exact Douban subject", expectedId, identity.id());
            if (!shortTab.entries().isEmpty()) captureRendered(run, evidence, "short", shortTab);

            ins.runOnMainSync(() -> {
                if (comments.isShown() && !shortTab.entries().isEmpty()) {
                    TextView review = findLabel(comments, host.getString(R.string.metadata_comments_review), true, false);
                    assertNotNull("real review tab", review);
                    assertTrue("review tab click", review.performClick());
                } else {
                    // If SHORT has no rows, let the controller's first-page review discovery complete.
                    // If SHORT failed, still collect the actual REVIEW result without substituting data.
                    controller.select(Kind.REVIEW);
                }
            });
            Tab reviewTab = awaitResult(Kind.REVIEW);
            record(evidence, Kind.REVIEW, reviewTab);
            if (!reviewTab.entries().isEmpty()) captureRendered(run, evidence, "review", reviewTab);
            assertEquals("live short-comment request produced real rows", Status.READY, shortTab.status());
            assertFalse(shortTab.entries().isEmpty());
            assertEquals("live review request produced real rows", Status.READY, reviewTab.status());
            assertFalse(reviewTab.entries().isEmpty());
            assertEquals("both tabs use the same subject", identity, onUi(this::identity));
            evidence.append("PASS\n");
        } catch (Exception | AssertionError failure) {
            evidence.append("FAIL ").append(failure).append('\n');
            throw failure;
        } finally {
            try (FileOutputStream out = new FileOutputStream(new File(run, "evidence.txt"))) {
                out.write(evidence.toString().getBytes(StandardCharsets.UTF_8));
            } finally {
                try {
                    ins.runOnMainSync(() -> {
                        if (controller != null) controller.close();
                        if (host != null) host.finish();
                    });
                    ins.waitForIdleSync();
                } finally {
                    worker.shutdownNow();
                }
            }
        }
    }

    private void launch(String title, int year, MetadataRepository repository, Resource resource, Query query,
                        ExecutorService worker) {
        // Use an existing declared activity only as a themed window; no App Branding save action is invoked.
        Intent intent = new Intent(ins.getTargetContext(), AppBrandingActivity.class).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        host = ins.startActivitySync(intent);
        ins.runOnMainSync(() -> {
            scroll = new ScrollView(host);
            LinearLayout content = new LinearLayout(host);
            content.setOrientation(LinearLayout.VERTICAL);
            int inset = Math.round(24 * host.getResources().getDisplayMetrics().density);
            content.setPadding(inset, inset, inset, inset);
            TextView subject = new TextView(host);
            subject.setText(title + " (" + year + ") · Douban TV");
            subject.setTextSize(24);
            content.addView(subject);
            comments = new MetadataCommentsView(host);
            content.addView(comments, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT));
            scroll.addView(content);
            host.setContentView(scroll);
            Handler handler = new Handler(Looper.getMainLooper());
            controller = new MetadataCommentsController(repository, resource, query, worker, handler::post,
                    () -> !host.isFinishing() && !host.isDestroyed(), () -> 0L);
            boolean tv = !"mobile".equals(BuildConfig.FLAVOR_mode);
            controller.observe(state -> comments.bind(state, tv, controller::select, controller::request, null, null));
            controller.select(Kind.SHORT);
        });
    }

    private Tab awaitResult(Kind kind) {
        long deadline = SystemClock.elapsedRealtime() + 45_000;
        Tab tab;
        do {
            tab = onUi(() -> controller.state().tab(kind));
            if (tab.status() != Status.IDLE && tab.status() != Status.LOADING) return tab;
            SystemClock.sleep(100);
        } while (SystemClock.elapsedRealtime() < deadline);
        throw new AssertionError("live " + kind + " timed out; last status=" + tab.status());
    }

    private Identity identity() {
        try {
            Field field = MetadataCommentsController.class.getDeclaredField("identity");
            field.setAccessible(true);
            return (Identity) field.get(controller);
        } catch (ReflectiveOperationException error) {
            throw new AssertionError("resolved controller identity", error);
        }
    }

    private void record(StringBuilder evidence, Kind kind, Tab tab) {
        evidence.append(kind).append(" status=").append(tab.status()).append(" rows=").append(tab.entries().size())
                .append(" more=").append(tab.hasMore()).append('\n');
        for (Entry entry : tab.entries()) {
            assertEquals(Source.DOUBAN, entry.source());
            assertEquals(kind, entry.kind());
        }
    }

    private void captureRendered(File dir, StringBuilder evidence, String name, Tab tab) throws Exception {
        CountDownLatch frames = new CountDownLatch(1);
        ins.runOnMainSync(() -> {
            scroll.scrollTo(0, 0);
            comments.postOnAnimation(() -> comments.postOnAnimation(frames::countDown));
        });
        assertTrue("rendered live comment frames", frames.await(5, TimeUnit.SECONDS));
        ins.waitForIdleSync();
        int visibleRows = onUi(() -> {
            int count = 0;
            for (Entry entry : tab.entries()) {
                String text = entry.text().isEmpty() ? entry.title() : entry.text();
                if (!text.isEmpty() && findLabel(comments, text, false, true) != null) {
                    count++;
                    evidence.append(name).append(" rendered=").append(text.replace('\n', ' ')).append('\n');
                }
            }
            return count;
        });
        evidence.append(name).append(" renderedRows=").append(visibleRows).append('\n');
        assertTrue("at least one actual " + name + " row is rendered in the viewport", visibleRows > 0);
        Bitmap bitmap = ins.getUiAutomation().takeScreenshot();
        assertNotNull(bitmap);
        evidence.append(name).append(" screenshot=").append(bitmap.getWidth()).append('x').append(bitmap.getHeight()).append('\n');
        try (FileOutputStream out = new FileOutputStream(new File(dir, name + ".png"))) {
            assertTrue(bitmap.compress(Bitmap.CompressFormat.PNG, 100, out));
        } finally {
            bitmap.recycle();
        }
    }

    private static TextView findLabel(View view, String text, boolean clickable, boolean inViewport) {
        if (view instanceof TextView label && label.isShown() && (!clickable || label.isClickable())
                && text.contentEquals(label.getText()) && (!inViewport || label.getGlobalVisibleRect(new Rect()))) return label;
        if (view instanceof ViewGroup group) for (int i = 0; i < group.getChildCount(); i++) {
            TextView found = findLabel(group.getChildAt(i), text, clickable, inViewport);
            if (found != null) return found;
        }
        return null;
    }

    private <T> T onUi(Supplier<T> supplier) {
        AtomicReference<T> value = new AtomicReference<>();
        ins.runOnMainSync(() -> value.set(supplier.get()));
        return value.get();
    }
}
