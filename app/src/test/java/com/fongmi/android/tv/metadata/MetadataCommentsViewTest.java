package com.fongmi.android.tv.metadata;

import android.app.Application;
import android.view.KeyEvent;
import android.view.View;
import android.view.ViewGroup;
import android.widget.LinearLayout;
import android.widget.TextView;
import androidx.fragment.app.FragmentActivity;
import com.fongmi.android.tv.R;
import com.fongmi.android.tv.metadata.DetailMetadata.Source;
import com.fongmi.android.tv.metadata.MetadataComments.Entry;
import com.fongmi.android.tv.metadata.MetadataComments.Kind;
import com.fongmi.android.tv.metadata.MetadataCommentsState.Status;
import com.fongmi.android.tv.metadata.MetadataCommentsState.Tab;
import com.fongmi.android.tv.ui.custom.MetadataCommentsView;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.android.controller.ActivityController;
import org.robolectric.annotation.Config;
import org.robolectric.annotation.ConscryptMode;
import java.util.ArrayList;
import java.util.List;
import static org.junit.Assert.*;

@RunWith(RobolectricTestRunner.class)
@ConscryptMode(ConscryptMode.Mode.OFF)
@Config(sdk = 28, application = Application.class)
public class MetadataCommentsViewTest {
    @Test public void reviewOnlyContentAppearsOnReviewTabWithoutStealingFocus() {
        for (boolean tv : new boolean[] { false, true }) try (Fixture f = new Fixture(tv)) {
            assertTrue(f.before.requestFocus());
            f.bind(state(tab(Status.EMPTY, false), tab(Status.LOADING, false)));
            f.bind(state(tab(Status.EMPTY, false), tab(Status.READY, false, entry(Kind.REVIEW, "review-body"))));
            assertNotNull(f.text("review-body"));
            assertTrue(f.control(R.string.metadata_comments_review).isSelected());
            assertEquals(f.control(R.string.metadata_comments_review).getId(), f.view.getEntryFocusId());
            assertSame(f.before, f.root.findFocus());
            assertTrue(f.selections.isEmpty());
        }
    }

    @Test public void allNoRowsStatesHideTheEntireSection() {
        for (boolean tv : new boolean[] { false, true }) try (Fixture f = new Fixture(tv)) {
            for (Status status : Status.values()) {
                f.bind(state(tab(status, status == Status.FILTERED), tab(Status.IDLE, false)));
                assertEquals(status.name(), View.GONE, f.view.getVisibility());
                assertNull(f.control(R.string.metadata_comments_title));
            }
        }
    }

    @Test public void paginationFailureRetainsRowsAndFocusAndRetriesSameKind() {
        for (boolean tv : new boolean[] { false, true }) try (Fixture f = new Fixture(tv)) {
            Entry first = entry(Kind.SHORT, "first-body");
            f.bind(state(tab(Status.READY, true, first), tab(Status.IDLE, false)));
            TextView action = f.control(tv ? R.string.metadata_comments_view_more : R.string.metadata_comments_more);
            assertTrue(action.requestFocus());
            action.performClick();
            f.bind(state(tab(Status.ERROR, true, first), tab(Status.IDLE, false)));
            assertNotNull(f.text("first-body"));
            assertNotNull(f.control(R.string.metadata_comments_error));
            assertSame(action, f.control(R.string.metadata_comments_retry));
            assertSame(action, f.root.findFocus());
            action.performClick();
            assertEquals(tv ? List.of(Kind.SHORT) : List.of(Kind.SHORT, Kind.SHORT), f.pages);
            f.bind(state(tab(Status.READY, false, first, entry(Kind.SHORT, "recovered-body")), tab(Status.IDLE, false)));
            assertNotNull(f.text("first-body"));
            assertNotNull(f.text("recovered-body"));
            assertNull(f.control(R.string.metadata_comments_retry));
        }
    }

    @Test public void tvCapsEachPreviewAtThreeAndDpadChangesActualFocusAndMoreKind() {
        try (Fixture f = new Fixture(true)) {
            MetadataCommentsState state = state(tab(Status.READY, true,
                    entry(Kind.SHORT, "short-1"), entry(Kind.SHORT, "short-2"), entry(Kind.SHORT, "short-3"), entry(Kind.SHORT, "short-4")),
                    tab(Status.READY, true, entry(Kind.REVIEW, "review-1"), entry(Kind.REVIEW, "review-2"), entry(Kind.REVIEW, "review-3"), entry(Kind.REVIEW, "review-4")));
            f.bind(state);
            assertNotNull(f.text("short-1"));
            assertNotNull(f.text("short-3"));
            assertNull(f.text("short-4"));
            f.control(R.string.metadata_comments_view_more).performClick();
            TextView shortTab = f.control(R.string.metadata_comments_short), reviewTab = f.control(R.string.metadata_comments_review);
            assertTrue(shortTab.requestFocus());
            f.key(KeyEvent.KEYCODE_DPAD_RIGHT);
            assertSame(reviewTab, f.root.findFocus());
            assertEquals(List.of(Kind.REVIEW), f.selections);
            assertNotNull(f.text("review-3"));
            assertNull(f.text("review-4"));
            f.control(R.string.metadata_comments_view_more).performClick();
            assertEquals(List.of(Kind.SHORT, Kind.REVIEW), f.more);
            f.bind(state(tab(Status.READY, true, entry(Kind.SHORT, "short-1")),
                    tab(Status.LOADING, true, entry(Kind.REVIEW, "review-1"))));
            assertSame("async bind keeps the same focused tab", reviewTab, f.root.findFocus());
            f.key(KeyEvent.KEYCODE_DPAD_LEFT);
            assertSame(shortTab, f.root.findFocus());
            assertEquals(List.of(Kind.REVIEW, Kind.SHORT), f.selections);
        }
    }

    @Test public void asynchronousBindDoesNotStealFocusFromOutsideTheComments() {
        try (Fixture f = new Fixture(true)) {
            f.bind(state(tab(Status.LOADING, false), tab(Status.IDLE, false)));
            assertTrue(f.before.requestFocus());
            f.bind(state(tab(Status.READY, false, entry(Kind.SHORT, "loaded")), tab(Status.IDLE, false)));
            assertSame(f.before, f.root.findFocus());
        }
    }

    @Test public void unmatchedAndDisabledStatesHideTheSectionAndRemovePriorRows() {
        try (Fixture f = new Fixture(false)) {
            f.bind(state(tab(Status.READY, false, entry(Kind.SHORT, "private-body")), tab(Status.IDLE, false)));
            f.bind(state(tab(Status.NO_MATCH, false), tab(Status.NO_MATCH, false)));
            assertEquals(View.GONE, f.view.getVisibility());
            assertNull(f.control(R.string.metadata_comments_match));
            f.bind(MetadataCommentsState.INACTIVE);
            assertEquals(View.GONE, f.view.getVisibility());
            assertNull(f.text("private-body"));
        }
    }

    private static MetadataCommentsState state(Tab shorts, Tab reviews) { return new MetadataCommentsState(true, shorts, reviews); }
    private static Tab tab(Status status, boolean more, Entry... entries) { return new Tab(List.of(entries), status, more); }
    private static Entry entry(Kind kind, String text) {
        return new Entry(Source.DOUBAN, kind, text, "", text, "Fixture author", 8, 10, "2026-01-01", 3, 0, "");
    }

    private static final class Fixture implements AutoCloseable {
        final ActivityController<FragmentActivity> activity = Robolectric.buildActivity(FragmentActivity.class).setup();
        final LinearLayout root = new LinearLayout(activity.get());
        final TextView before = new TextView(activity.get());
        final MetadataCommentsView view = new MetadataCommentsView(activity.get());
        final List<Kind> selections = new ArrayList<>(), pages = new ArrayList<>(), more = new ArrayList<>();
        final boolean tv;
        int matches;

        Fixture(boolean tv) {
            this.tv = tv;
            root.setOrientation(LinearLayout.VERTICAL);
            before.setText("Outside comments");
            before.setFocusable(true);
            root.addView(before);
            root.addView(view);
            activity.get().setContentView(root);
        }
        void bind(MetadataCommentsState state) {
            view.bind(state, tv, selections::add, pages::add, more::add, () -> matches++);
            root.measure(View.MeasureSpec.makeMeasureSpec(1280, View.MeasureSpec.EXACTLY),
                    View.MeasureSpec.makeMeasureSpec(720, View.MeasureSpec.EXACTLY));
            root.layout(0, 0, 1280, 720);
        }
        void key(int code) {
            root.dispatchKeyEvent(new KeyEvent(KeyEvent.ACTION_DOWN, code));
            root.dispatchKeyEvent(new KeyEvent(KeyEvent.ACTION_UP, code));
        }
        TextView control(int resource) { return text(activity.get().getString(resource)); }
        TextView text(String text) { return find(view, text); }
        private TextView find(View node, String text) {
            if (node.getVisibility() != View.VISIBLE) return null;
            if (node instanceof TextView label && label.getText().toString().equals(text)) return label;
            if (node instanceof ViewGroup group) for (int i = 0; i < group.getChildCount(); i++) {
                TextView found = find(group.getChildAt(i), text);
                if (found != null) return found;
            }
            return null;
        }
        @Override public void close() { activity.pause().stop().destroy(); }
    }
}
