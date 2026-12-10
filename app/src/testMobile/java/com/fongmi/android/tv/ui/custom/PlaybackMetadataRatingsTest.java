package com.fongmi.android.tv.ui.custom;

import static org.junit.Assert.*;

import android.app.Activity;
import android.app.Application;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.FrameLayout;
import android.widget.TextView;

import com.fongmi.android.tv.R;
import com.fongmi.android.tv.metadata.DetailMetadata;
import com.fongmi.android.tv.metadata.DetailMetadata.Rating;
import com.fongmi.android.tv.metadata.DetailMetadata.RatingSource;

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
import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.List;

@RunWith(RobolectricTestRunner.class)
@ConscryptMode(ConscryptMode.Mode.OFF)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = 28, application = Application.class, qualifiers = "zh-rCN-w960dp-h540dp-land-night-mdpi")
public class PlaybackMetadataRatingsTest {
    private ActivityController<Activity> controller;
    private TmdbHeaderView header;
    private View root;
    private ViewGroup ratings;

    @Before public void setUp() {
        controller = Robolectric.buildActivity(Activity.class);
        Activity activity = controller.get();
        activity.setTheme(R.style.Theme_App);
        controller.setup();
        com.fongmi.android.tv.App app = new com.fongmi.android.tv.App();
        ReflectionHelpers.setField(app, "mBase", activity.getApplicationContext());
        com.github.catvod.Init.set(activity.getApplicationContext());
        FrameLayout host = new FrameLayout(activity);
        root = LayoutInflater.from(activity).inflate(R.layout.view_tmdb_header, host, false);
        header = new TmdbHeaderView(activity, host);
        ReflectionHelpers.setField(header, "headerRoot", root);
        ratings = root.findViewById(R.id.tmdbRatingsContainer);
    }

    @After public void tearDown() {
        header.onDestroy();
        controller.pause().stop().destroy();
    }

    @Test public void eachMetadataSourceUsesAnIndependentSingleLineChip() throws Exception {
        TextView title = root.findViewById(R.id.tmdbTitle);
        TextView meta = root.findViewById(R.id.tmdbMeta);
        TextView genres = root.findViewById(R.id.tmdbGenres);
        TextView badge = root.findViewById(R.id.tmdbRating);
        title.setText("逐玉");
        meta.setText("年份：2026  地区：CN  类型：剧情 / 动作冒险 / War & Politics");
        ((ViewGroup.MarginLayoutParams) meta.getLayoutParams()).setMarginStart(0);
        genres.setText("剧情 / 动作冒险 / War & Politics");
        genres.setVisibility(View.VISIBLE);
        if (System.getenv("WEBHTV_PLAYBACK_RATINGS_CAPTURE_DIR") != null) {
            badge.setText("TMDB 8.2/10\n豆瓣 6.4/10\nBangumi 5.8/10");
            badge.setVisibility(View.VISIBLE);
            capture("before-reconstructed.png");
            badge.setText("");
            badge.setVisibility(View.GONE);
        }
        overlay(threeRatings());
        assertEquals(List.of("TMDB ★ 8.2/10", "豆瓣 ★ 6.4/10", "Bangumi ★ 5.8/10"), labels());
        assertEquals(View.VISIBLE, ratings.getVisibility());
        for (int i = 0; i < ratings.getChildCount(); i++) {
            TextView chip = (TextView) ratings.getChildAt(i);
            assertEquals(1, chip.getMaxLines());
            assertFalse(chip.getText().toString().contains("\n"));
        }
        assertEquals(View.GONE, badge.getVisibility());
        layoutHeader();
        for (int i = 0; i < ratings.getChildCount(); i++) {
            TextView chip = (TextView) ratings.getChildAt(i);
            assertTrue("Chip label is within its layout: " + chip.getLayout().getWidth() + ":" + chip.getLayout().getLineLeft(0) + ":" + chip.getWidth(),
                    chip.getLayout().getLineLeft(0) < chip.getWidth() - chip.getTotalPaddingRight());
        }
        assertTrue(ratings.getTop() > ((View) meta.getParent()).getTop());
        capture("after.png");
    }

    @Test public void lateLegacyRefreshKeepsOverridesWithoutDuplicatesAndRestoresLatestValues() throws Exception {
        renderLegacy(List.of(new String[]{"TMDB", "8.0/10", "#21D07A"},
                new String[]{"烂番茄", "90%", "#FA320A"}));
        overlay(threeRatings());
        renderLegacy(List.of(new String[]{"TMDB", "8.1/10", "#21D07A"},
                new String[]{"豆瓣", "6.0/10", "#00B51D"},
                new String[]{"烂番茄", "91%", "#FA320A"}));
        assertEquals(List.of("烂番茄 ★ 91%", "TMDB ★ 8.2/10", "豆瓣 ★ 6.4/10", "Bangumi ★ 5.8/10"), labels());
        overlay(null);
        assertEquals(List.of("TMDB ★ 8.1/10", "豆瓣 ★ 6.0/10", "烂番茄 ★ 91%"), labels());
    }

    @Test public void replacementAndEmptyMetadataDoNotLeaveStaleScores() throws Exception {
        overlay(threeRatings());
        overlay(new DetailMetadata("next", "", "", "", 2026, "", "", "", "",
                new Rating(RatingSource.DOUBAN, 7, 10)));
        assertEquals(List.of("豆瓣 ★ 7/10"), labels());
        overlay(DetailMetadata.EMPTY);
        assertTrue(labels().isEmpty());
        assertEquals(View.GONE, ratings.getVisibility());
    }

    @Test public void imdbMetadataUsesTheSameSingleLinePresentation() throws Exception {
        overlay(new DetailMetadata("IMDb", "", "", "", 2026, "", "", "", "",
                new Rating(RatingSource.IMDB, 8.6, 10)));
        assertEquals(List.of("IMDb ★ 8.6/10"), labels());
    }

    private void layoutHeader() {
        root.measure(View.MeasureSpec.makeMeasureSpec(960, View.MeasureSpec.EXACTLY),
                View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED));
        root.layout(0, 0, 960, root.getMeasuredHeight());
    }

    private void capture(String name) throws IOException {
        String destination = System.getenv("WEBHTV_PLAYBACK_RATINGS_CAPTURE_DIR");
        if (destination == null) return;
        root.setBackgroundColor(Color.rgb(30, 30, 30));
        layoutHeader();
        Bitmap bitmap = Bitmap.createBitmap(960, 270, Bitmap.Config.ARGB_8888);
        Canvas canvas = new Canvas(bitmap);
        canvas.drawColor(Color.rgb(30, 30, 30));
        root.draw(canvas);
        try (FileOutputStream file = new FileOutputStream(new File(destination, name))) {
            assertTrue(bitmap.compress(Bitmap.CompressFormat.PNG, 100, file));
        } finally {
            bitmap.recycle();
        }
    }

    private void overlay(DetailMetadata value) {
        header.setMetadataRatings(value);
    }

    private void renderLegacy(List<String[]> chips) throws Exception {
        Method method = TmdbHeaderView.class.getDeclaredMethod("renderRatingChips", ViewGroup.class, List.class);
        method.setAccessible(true);
        method.invoke(header, ratings, chips);
    }

    private List<String> labels() {
        List<String> result = new ArrayList<>();
        for (int i = 0; i < ratings.getChildCount(); i++) {
            View child = ratings.getChildAt(i);
            if (child.getVisibility() == View.VISIBLE) result.add(((TextView) child).getText().toString());
        }
        return result;
    }

    private static DetailMetadata threeRatings() {
        return new DetailMetadata("逐玉", "", "", "", 2026, "剧情 / 动作冒险", "CN", "", "", null,
                List.of(new Rating(RatingSource.TMDB, 8.2, 10), new Rating(RatingSource.DOUBAN, 6.4, 10),
                        new Rating(RatingSource.BANGUMI, 5.8, 10)));
    }
}
