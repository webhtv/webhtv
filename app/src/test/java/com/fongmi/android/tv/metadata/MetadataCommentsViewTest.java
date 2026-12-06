package com.fongmi.android.tv.metadata;

import android.app.Application;
import android.content.Context;
import android.graphics.Rect;
import android.view.KeyEvent;
import android.view.View;
import android.view.ViewGroup;
import android.widget.LinearLayout;
import android.widget.TextView;
import androidx.core.widget.NestedScrollView;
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
    @Test public void hostContentColorsDoNotOverrideThemedControlContrast() {
        for (boolean tv : new boolean[] { false, true }) try (Fixture f = new Fixture(tv, true)) {
            TextView reference = new TextView(f.activity.get());
            com.fongmi.android.tv.ui.custom.MetadataCommentsStyle.action(reference);
            for (int hostColor : new int[] { 0xffffffff, 0xff000000 }) {
                f.view.setTextColors(hostColor, hostColor);
                f.bind(state(tab(Status.EMPTY, false), tab(Status.READY, true, entry(Kind.REVIEW, "review-body"))));
                for (int label : new int[] { R.string.metadata_comments_short, R.string.metadata_comments_review,
                        R.string.metadata_comments_view_more, R.string.metadata_comments_open }) {
                    f.control(label).setTextColor(hostColor);
                }
                f.view.setTextColors(hostColor, hostColor);
                for (int label : new int[] { R.string.metadata_comments_short, R.string.metadata_comments_review,
                        R.string.metadata_comments_view_more, R.string.metadata_comments_open }) {
                    assertEquals("control must retain its paired theme foreground",
                            reference.getTextColors().getDefaultColor(), f.control(label).getTextColors().getDefaultColor());
                    assertTrue("disabled foreground remains stateful", f.control(label).getTextColors().isStateful());
                }
                assertEquals(hostColor, f.text("review-body").getCurrentTextColor());
            }
        }
    }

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

    @Test public void phoneReaderCapsPreviewAtFiveAndOpensSelectedKind() {
        try (Fixture f = new Fixture(false, true)) {
            f.bind(state(tab(Status.READY, true, entry(Kind.SHORT, "short-1"), entry(Kind.SHORT, "short-2"),
                    entry(Kind.SHORT, "short-3"), entry(Kind.SHORT, "short-4"), entry(Kind.SHORT, "short-5"), entry(Kind.SHORT, "short-6")),
                    tab(Status.READY, false, entry(Kind.REVIEW, "review-reader"))));
            assertNotNull(f.text("short-5"));
            assertNull(f.text("short-6"));
            f.control(R.string.metadata_comments_view_more).performClick();
            f.control(R.string.metadata_comments_review).performClick();
            f.control(R.string.metadata_comments_view_more).performClick();
            assertEquals(List.of(Kind.SHORT, Kind.REVIEW), f.more);
            assertEquals(List.of(Kind.REVIEW), f.selections);
            assertTrue(f.pages.isEmpty());
        }
    }

    @Test public void phoneWithoutReaderKeepsAllLoadedRowsAndInlinePaging() {
        try (Fixture f = new Fixture(false)) {
            f.bind(state(tab(Status.READY, true, entry(Kind.SHORT, "one"), entry(Kind.SHORT, "two"),
                    entry(Kind.SHORT, "three"), entry(Kind.SHORT, "four"), entry(Kind.SHORT, "five"), entry(Kind.SHORT, "six")),
                    tab(Status.IDLE, false)));
            assertNotNull(f.text("six"));
            assertNull(f.control(R.string.metadata_comments_view_more));
            f.control(R.string.metadata_comments_more).performClick();
            assertEquals(List.of(Kind.SHORT), f.pages);
        }
    }

    @Test public void phoneReaderPreservesRetryBeforeReturningToReader() {
        try (Fixture f = new Fixture(false, true)) {
            f.bind(state(tab(Status.ERROR, true, entry(Kind.SHORT, "retained")), tab(Status.IDLE, false)));
            f.control(R.string.metadata_comments_retry).performClick();
            assertEquals(List.of(Kind.SHORT), f.pages);
            assertTrue(f.more.isEmpty());
            f.bind(state(tab(Status.READY, false, entry(Kind.SHORT, "retained")), tab(Status.IDLE, false)));
            f.control(R.string.metadata_comments_view_more).performClick();
            assertEquals(List.of(Kind.SHORT), f.more);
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

    @Test public void tvWholeShortRowsAreLinkedBeforeMoreWithoutOriginalLinks() {
        try (Fixture f = new Fixture(true)) {
            f.bind(state(tab(Status.READY, true, entry(Kind.SHORT, "first"), entry(Kind.SHORT, "last")),
                    tab(Status.READY, false, entry(Kind.REVIEW, "review"))));
            TextView shortTab = f.control(R.string.metadata_comments_short);
            TextView first = f.text("first"), last = f.text("last"), more = f.control(R.string.metadata_comments_view_more);
            assertNull(f.control(R.string.metadata_comments_open));
            View firstRow = (View) first.getParent(), lastRow = (View) last.getParent();
            assertTrue("the whole comment owns focus", firstRow.isFocusable());
            assertTrue(lastRow.isFocusable());
            assertFalse("body must not remain a separate focus target", first.isFocusable());
            assertFalse(last.isFocusable());
            assertEquals(firstRow.getId(), shortTab.getNextFocusDownId());
            assertEquals(lastRow.getId(), firstRow.getNextFocusDownId());
            assertEquals(more.getId(), lastRow.getNextFocusDownId());
            assertEquals(lastRow.getId(), more.getNextFocusUpId());
            assertTrue(firstRow.requestFocus());
            assertSame(firstRow, f.root.findFocus());
            assertTrue(f.view.handlesContextualFocus(firstRow));
            f.control(R.string.metadata_comments_review).performClick();
            assertFalse("reused review row must not keep short-row focus", firstRow.isFocusable());
            assertFalse(f.view.handlesContextualFocus(firstRow));
            assertNotNull(f.control(R.string.metadata_comments_open));
            assertFalse(f.text("review").isFocusable());
        }
    }

    @Test public void phoneShortRowDoesNotAddKeyboardFocus() {
        try (Fixture f = new Fixture(false)) {
            f.bind(state(tab(Status.READY, true, entry(Kind.SHORT, "phone body")), tab(Status.IDLE, false)));
            TextView body = f.text("phone body");
            assertFalse(body.isFocusable());
            assertFalse(((View) body.getParent()).isFocusable());
            assertFalse(f.view.handlesContextualFocus((View) body.getParent()));
        }
    }

    @Test public void focusingShortRowRestoresAuthorRatingAndBodyTogether() {
        try (Fixture f = new Fixture(true)) {
            NestedScrollView scroll = new NestedScrollView(f.activity.get());
            scroll.setPadding(0, 8, 0, 8);
            scroll.setClipToPadding(true);
            ((ViewGroup) f.root.getParent()).removeView(f.root);
            f.activity.get().setContentView(scroll);
            scroll.addView(f.root);
            f.root.addView(new View(f.activity.get()), new LinearLayout.LayoutParams(1, 1600));
            f.bind(state(tab(Status.READY, true, entry(Kind.SHORT, "first"), entry(Kind.SHORT, "last")),
                    tab(Status.IDLE, false)));
            View row = (View) f.text("first").getParent();
            Rect context = rectIn(scroll, row), body = rectIn(scroll, f.text("first"));
            int height = context.height() + scroll.getPaddingTop() + scroll.getPaddingBottom() + 24;
            scroll.layout(0, 0, 1280, height);
            assertTrue(f.control(R.string.metadata_comments_short).requestFocus());
            scroll.scrollTo(0, body.top - scroll.getPaddingTop());
            assertTrue("fixture clips comment metadata", context.top < scroll.getScrollY() + scroll.getPaddingTop());
            assertTrue(row.requestFocus());
            assertSame(row, f.root.findFocus());
            assertTrue("author and rating stay above body", context.top >= scroll.getScrollY() + scroll.getPaddingTop());
            assertTrue("entire short row remains in viewport", context.bottom <=
                    scroll.getScrollY() + scroll.getHeight() - scroll.getPaddingBottom());
        }
    }

    @Test public void focusingMoreRequestsLastSummaryAndActionTogetherWithinViewport() {
        try (Fixture f = new Fixture(true)) {
            RecordingScrollView scroll = new RecordingScrollView(f.activity.get());
            ((ViewGroup) f.root.getParent()).removeView(f.root);
            f.activity.get().setContentView(scroll);
            scroll.addView(f.root);
            f.bind(state(tab(Status.READY, true, entry(Kind.SHORT, "first"), entry(Kind.SHORT, "last")),
                    tab(Status.IDLE, false)));
            TextView last = f.text("last"), more = f.control(R.string.metadata_comments_view_more);
            Rect lastRect = rectIn(f.root, last), actionRect = rectIn(f.root, more);
            assertTrue(((View) last.getParent()).requestFocus());
            assertTrue(more.requestFocus());
            assertNotNull("More must request context, not only its focused button", scroll.requested);
            assertTrue(scroll.requested.top <= lastRect.top);
            assertTrue(scroll.requested.bottom >= actionRect.bottom);
            assertTrue(scroll.requested.height() <= scroll.getHeight());

            assertTrue(((View) last.getParent()).requestFocus());
            scroll.layout(0, 0, 1280, actionRect.height() + 8);
            scroll.requested = null;
            assertTrue(more.requestFocus());
            assertNotNull(scroll.requested);
            assertTrue(scroll.requested.height() <= scroll.getHeight());
            assertTrue(scroll.requested.top <= actionRect.top);
            assertTrue(scroll.requested.bottom >= actionRect.bottom);
        }
    }

    @Test public void focusingOriginalRestoresItsOwnSummaryAboveButton() {
        try (Fixture f = new Fixture(true)) {
            NestedScrollView scroll = new NestedScrollView(f.activity.get());
            scroll.setPadding(0, 8, 0, 8);
            scroll.setClipToPadding(true);
            ((ViewGroup) f.root.getParent()).removeView(f.root);
            f.activity.get().setContentView(scroll);
            scroll.addView(f.root);
            f.root.addView(new View(f.activity.get()), new LinearLayout.LayoutParams(1, 720));
            f.bind(state(tab(Status.EMPTY, false), tab(Status.READY, true,
                    entry(Kind.REVIEW, "own review"), entry(Kind.REVIEW, "next review"))));
            TextView own = f.text("own review"), open = f.control(R.string.metadata_comments_open);
            assertSame(own.getParent(), open.getParent());
            Rect summary = rectIn(scroll, own), action = rectIn(scroll, open);
            int height = action.bottom - summary.top + scroll.getPaddingTop() + scroll.getPaddingBottom() + 24;
            scroll.layout(0, 0, 1280, height);
            assertTrue(f.control(R.string.metadata_comments_review).requestFocus());
            scroll.scrollTo(0, action.top - scroll.getPaddingTop());
            assertTrue("fixture starts with own summary clipped", summary.top < scroll.getScrollY() + scroll.getPaddingTop());

            assertTrue(open.requestFocus());
            assertTrue("original link restores its own entire summary: " + summary + ", scrollY=" + scroll.getScrollY(),
                    summary.top >= scroll.getScrollY() + scroll.getPaddingTop());
            assertTrue("original link stays above clipped bottom padding: " + action + ", scrollY=" + scroll.getScrollY(),
                    action.bottom <= scroll.getScrollY() + scroll.getHeight() - scroll.getPaddingBottom());
        }
    }

    @Test public void focusingMoreRevealsEntireReviewAboveClippedBottomPadding() {
        try (Fixture f = new Fixture(true)) {
            NestedScrollView scroll = new NestedScrollView(f.activity.get());
            scroll.setPadding(0, 0, 0, 8);
            scroll.setClipToPadding(true);
            ((ViewGroup) f.root.getParent()).removeView(f.root);
            f.activity.get().setContentView(scroll);
            scroll.addView(f.root);
            f.root.addView(new View(f.activity.get()), new LinearLayout.LayoutParams(1, 720));
            f.bind(state(tab(Status.EMPTY, false), tab(Status.READY, true,
                    entry(Kind.REVIEW, "earlier"), entry(Kind.REVIEW, "last review"))));
            TextView last = f.text("last review"), more = f.control(R.string.metadata_comments_view_more);
            Rect summary = rectIn(f.root, last), action = rectIn(f.root, more);
            int height = action.bottom - summary.top + scroll.getPaddingBottom() + 24;
            scroll.layout(0, 0, 1280, height);
            assertTrue(f.control(R.string.metadata_comments_open).requestFocus());
            scroll.scrollTo(0, action.bottom - height);
            assertEquals(action.bottom, scroll.getScrollY() + scroll.getHeight());

            assertTrue(more.requestFocus());
            assertTrue("review remains entirely above More", summary.top >= scroll.getScrollY());
            assertTrue("More must clear native scroll padding", action.bottom <=
                    scroll.getScrollY() + scroll.getHeight() - scroll.getPaddingBottom());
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
        return new Entry(Source.DOUBAN, kind, text, "", text, "Fixture author", 8, 10, "2026-01-01", 3, 0,
                "https://movie.douban.com/review/123/");
    }

    private static Rect rectIn(ViewGroup parent, View child) {
        Rect rect = new Rect();
        child.getDrawingRect(rect);
        parent.offsetDescendantRectToMyCoords(child, rect);
        return rect;
    }

    private static final class RecordingScrollView extends NestedScrollView {
        Rect requested;

        RecordingScrollView(Context context) { super(context); }

        @Override public boolean requestChildRectangleOnScreen(View child, Rect rect, boolean immediate) {
            requested = new Rect(rect);
            return true;
        }
    }

    private static final class Fixture implements AutoCloseable {
        final ActivityController<FragmentActivity> activity = Robolectric.buildActivity(FragmentActivity.class).setup();
        final LinearLayout root = new LinearLayout(activity.get());
        final TextView before = new TextView(activity.get());
        final MetadataCommentsView view = new MetadataCommentsView(activity.get());
        final List<Kind> selections = new ArrayList<>(), pages = new ArrayList<>(), more = new ArrayList<>();
        final boolean tv;
        final boolean reader;
        int matches;

        Fixture(boolean tv) { this(tv, tv); }
        Fixture(boolean tv, boolean reader) {
            this.tv = tv;
            this.reader = reader;
            root.setOrientation(LinearLayout.VERTICAL);
            before.setText("Outside comments");
            before.setFocusable(true);
            root.addView(before);
            root.addView(view);
            activity.get().setContentView(root);
        }
        void bind(MetadataCommentsState state) {
            view.bind(state, tv, selections::add, pages::add, reader ? more::add : null, () -> matches++);
            View layout = root.getParent() instanceof NestedScrollView scroll ? scroll : root;
            layout.measure(View.MeasureSpec.makeMeasureSpec(1280, View.MeasureSpec.EXACTLY),
                    View.MeasureSpec.makeMeasureSpec(720, View.MeasureSpec.EXACTLY));
            layout.layout(0, 0, 1280, 720);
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
