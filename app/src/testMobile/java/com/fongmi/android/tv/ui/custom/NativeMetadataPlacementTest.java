package com.fongmi.android.tv.ui.custom;

import static org.junit.Assert.*;

import android.app.Activity;
import android.app.Application;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.FrameLayout;
import android.widget.TextView;

import com.fongmi.android.tv.R;
import com.fongmi.android.tv.metadata.DetailMetadata.Source;
import com.fongmi.android.tv.metadata.MetadataComments.Entry;
import com.fongmi.android.tv.metadata.MetadataComments.Kind;
import com.fongmi.android.tv.metadata.MetadataCommentsState;
import com.fongmi.android.tv.metadata.MetadataCommentsState.Status;
import com.fongmi.android.tv.metadata.MetadataCommentsState.Tab;
import com.fongmi.android.tv.metadata.MetadataDetailContent;
import com.fongmi.android.tv.metadata.MetadataPeople.Credit;
import com.fongmi.android.tv.metadata.MetadataPeople.CreditKind;
import com.fongmi.android.tv.metadata.MetadataPeople.EntityKind;
import com.fongmi.android.tv.metadata.MetadataPeople.Ref;
import com.fongmi.android.tv.setting.Setting;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.android.controller.ActivityController;
import org.robolectric.annotation.Config;
import org.robolectric.annotation.ConscryptMode;
import org.robolectric.annotation.GraphicsMode;
import org.robolectric.util.ReflectionHelpers;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

@RunWith(RobolectricTestRunner.class)
@ConscryptMode(ConscryptMode.Mode.OFF)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = 28, application = Application.class, qualifiers = "zh-rCN-w411dp-h915dp-port-night-mdpi")
public class NativeMetadataPlacementTest {
    private ActivityController<Activity> controller;
    private Activity activity;
    private TmdbHeaderView header;

    @Before public void setUp() {
        controller = Robolectric.buildActivity(Activity.class);
        activity = controller.get();
        activity.setTheme(R.style.Theme_App);
        controller.setup();
        com.fongmi.android.tv.App app = new com.fongmi.android.tv.App();
        ReflectionHelpers.setField(app, "mBase", activity.getApplicationContext());
        com.github.catvod.Init.set(activity.getApplicationContext());
    }

    @After public void tearDown() {
        if (header != null) header.onDestroy();
        controller.pause().stop().destroy();
    }

    @Test public void nativeContentOnlyMetadataRendersBelowEpisodesAndAboveRecommendations() throws Exception {
        String videoSource = Files.readString(Path.of("src/mobile/java/com/fongmi/android/tv/ui/activity/VideoActivity.java"));
        String refresh = block(videoSource, "private void refreshMetadataContent()");

        View page = LayoutInflater.from(activity).inflate(R.layout.activity_video, new FrameLayout(activity), false);
        ViewGroup scroll = page.findViewById(R.id.scroll);
        ViewGroup flow = (ViewGroup) scroll.getChildAt(0);
        View contentLayout = page.findViewById(R.id.content_layout);
        View actionRow = page.findViewById(R.id.actionRow);
        View episode = page.findViewById(R.id.episode);
        View quick = page.findViewById(R.id.quick);
        View anchor = refresh.contains("inflateContentOnly(mBinding.episode)") ? episode : contentLayout;

        // Give episode list a concrete visible height so rendered Y coordinates match real native playback.
        episode.getLayoutParams().height = 140;
        ((TextView) page.findViewById(R.id.name)).setText("仙逆");
        ((TextView) page.findViewById(R.id.content)).setText("一个普通少年的逆袭之路。");

        // Simulate a user whose standalone detail theme is light (PROFILE) while using native playback (dark wallpaper).
        Setting.putDetailOpenMode(Setting.DETAIL_OPEN_DIRECT);
        Setting.putDetailThemeMode(Setting.DETAIL_STYLE_PROFILE);

        header = new TmdbHeaderView(activity, flow);
        header.inflateContentOnly(anchor);
        header.refreshTheme();
        header.setMetadataContent(new MetadataDetailContent(
                List.of("https://example.invalid/still-1.jpg"),
                List.of(
                        new Credit(new Ref(Source.DOUBAN, "1", EntityKind.PERSON), "王林", "主演", "", CreditKind.CAST),
                        new Credit(new Ref(Source.DOUBAN, "2", EntityKind.PERSON), "耳根", "原著", "", CreditKind.CREW)
                )));
        header.setMetadataComments(commentsState(), kind -> {}, kind -> {}, kind -> {}, () -> {});
        View metadataRoot = header.getHeaderRoot();
        metadataRoot.setVisibility(View.VISIBLE);

        layoutTree(flow, 411);
        capture(flow, System.getenv("WEBHTV_NATIVE_METADATA_CAPTURE"));

        int actionIdx = flow.indexOfChild(actionRow);
        int episodeIdx = flow.indexOfChild(episode);
        int metadataIdx = flow.indexOfChild(metadataRoot);
        int quickIdx = flow.indexOfChild(quick);
        assertTrue("actionRow must stay before episode list", actionIdx >= 0 && actionIdx < episodeIdx);
        assertTrue("metadata block must be inserted after episode list, not after contentLayout (actionIdx="
                + actionIdx + ", episodeIdx=" + episodeIdx + ", metadataIdx=" + metadataIdx + ")",
                metadataIdx > episodeIdx);
        assertTrue("metadata block must remain before quick search grid", metadataIdx < quickIdx);
        assertTrue("rendered metadata top (" + metadataRoot.getTop() + ") must be >= episode bottom (" + episode.getBottom() + ")",
                metadataRoot.getTop() >= episode.getBottom());
        assertTrue("rendered metadata top must be below actionRow (短显/设置)",
                metadataRoot.getTop() >= actionRow.getBottom());

        TextView castLabel = metadataRoot.findViewById(R.id.tmdbCastLabel);
        assertEquals("native content-only headings must stay readable white on dark native wallpaper",
                0xFFFFFFFF, castLabel.getCurrentTextColor());
    }

    @Test public void inflateContentOnlyHandlesNullOrDetachedAnchorWithoutMovingAboveActionRow() {
        View page = LayoutInflater.from(activity).inflate(R.layout.activity_video, new FrameLayout(activity), false);
        ViewGroup scroll = page.findViewById(R.id.scroll);
        ViewGroup flow = (ViewGroup) scroll.getChildAt(0);
        View actionRow = page.findViewById(R.id.actionRow);
        View detached = new View(activity);

        header = new TmdbHeaderView(activity, flow);
        header.inflateContentOnly(detached);
        View metadataRoot = header.getHeaderRoot();
        assertTrue("detached anchor falls back to end of flow rather than above actionRow",
                flow.indexOfChild(metadataRoot) > flow.indexOfChild(actionRow));

        View episode = page.findViewById(R.id.episode);
        header.anchorAfter(episode);
        assertEquals("re-anchoring after episode returns metadata right below episode",
                flow.indexOfChild(episode) + 1, flow.indexOfChild(metadataRoot));
    }

    private static MetadataCommentsState commentsState() {
        Tab shortTab = new Tab(List.of(
                new Entry(Source.DOUBAN, Kind.SHORT, "c1", "", "节奏明快，画面很有质感。", "豆瓣观众", 4.5, 5, "2026-01-01", 12, 0, "")
        ), Status.READY, false);
        Tab reviewTab = new Tab(List.of(), Status.EMPTY, false);
        return new MetadataCommentsState(true, shortTab, reviewTab);
    }

    private static void layoutTree(ViewGroup flow, int widthPx) {
        flow.setBackgroundColor(0xFF10141A);
        flow.measure(
                View.MeasureSpec.makeMeasureSpec(widthPx, View.MeasureSpec.EXACTLY),
                View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED));
        flow.layout(0, 0, flow.getMeasuredWidth(), flow.getMeasuredHeight());
    }

    private static void capture(ViewGroup flow, String path) throws IOException {
        if (path == null || path.isBlank()) return;
        File file = new File(path);
        if (file.getParentFile() != null) file.getParentFile().mkdirs();
        int width = Math.max(1, flow.getWidth());
        int height = Math.max(1, Math.min(flow.getHeight(), 1600));
        Bitmap bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888);
        try {
            Canvas canvas = new Canvas(bitmap);
            canvas.drawColor(0xFF10141A);
            flow.draw(canvas);
            try (FileOutputStream out = new FileOutputStream(file)) {
                assertTrue(bitmap.compress(Bitmap.CompressFormat.PNG, 100, out));
            }
        } finally {
            bitmap.recycle();
        }
    }

    private static String block(String source, String marker) {
        int start = source.indexOf(marker);
        assertTrue("missing " + marker, start >= 0);
        int open = source.indexOf('{', start), depth = 1, end = open + 1;
        for (; depth > 0 && end < source.length(); end++) {
            if (source.charAt(end) == '{') depth++;
            if (source.charAt(end) == '}') depth--;
        }
        return source.substring(start, end);
    }
}
