package com.fongmi.android.tv.ui.dialog;

import android.app.Application;
import android.content.Intent;
import android.graphics.Rect;
import android.os.Looper;
import android.view.ContextThemeWrapper;
import android.view.FocusFinder;
import android.view.KeyEvent;
import android.view.LayoutInflater;
import android.view.MotionEvent;
import android.os.SystemClock;
import android.view.View;
import android.view.ViewGroup;
import androidx.fragment.app.FragmentActivity;
import com.fongmi.android.tv.R;
import com.fongmi.android.tv.databinding.AdapterMetadataCommentBinding;
import com.fongmi.android.tv.databinding.DialogMetadataCommentsBinding;
import com.fongmi.android.tv.event.ConfigEvent;
import com.fongmi.android.tv.metadata.DetailMetadata;
import com.fongmi.android.tv.metadata.DetailMetadata.*;
import com.fongmi.android.tv.metadata.MetadataComments.*;
import com.fongmi.android.tv.metadata.MetadataCommentsController;
import com.fongmi.android.tv.metadata.MetadataCommentsState.Status;
import com.fongmi.android.tv.metadata.MetadataFieldRules;
import com.fongmi.android.tv.metadata.MetadataPreferences;
import com.fongmi.android.tv.metadata.MetadataProvider;
import com.fongmi.android.tv.metadata.MetadataRepository;
import com.fongmi.android.tv.service.PersonalRecommendationService.DoubanRateLimitException;
import com.github.catvod.Init;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.annotation.Config;
import org.robolectric.annotation.ConscryptMode;
import org.robolectric.shadow.api.Shadow;
import org.robolectric.shadows.ShadowActivity;
import org.robolectric.shadows.ShadowLooper;
import org.robolectric.util.ReflectionHelpers;
import java.io.IOException;
import java.time.Clock;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.Future;
import java.util.concurrent.atomic.AtomicBoolean;
import static org.junit.Assert.*;

@RunWith(RobolectricTestRunner.class)
@ConscryptMode(ConscryptMode.Mode.OFF)
@Config(sdk = 28, application = Application.class)
public class MetadataCommentsDialogTest {
    private static final Resource RESOURCE = new Resource("comments-config", "site", "9");
    private static final Query QUERY = new Query("Film", 2024, MediaType.MOVIE, "en");
    private static final Identity ID = new Identity(Source.DOUBAN, MediaType.MOVIE, "99");

    @Test public void tabsLoadSeparatelyAndMoreRetriesSameRawOffsetWithoutDroppingRows() {
        try (Fixture f = new Fixture()) {
            assertEquals(1, f.work.size());
            f.runNext();
            assertEquals(List.of("SHORT:0"), f.calls);
            assertEquals(1, f.count());
            f.binding.commentsPage.performClick();
            f.binding.commentsPage.performClick();
            assertEquals(1, f.work.size());
            f.failNext = true;
            f.runNext();
            assertEquals(1, f.count());
            assertEquals(f.activity.getString(R.string.metadata_comments_error), f.binding.commentsStatus.getText());
            assertEquals(f.activity.getString(R.string.metadata_comments_retry), f.binding.commentsPage.getText());
            f.binding.commentsPage.performClick();
            f.runNext();
            assertEquals(List.of("SHORT:0", "SHORT:2", "SHORT:2"), f.calls);
            assertEquals(2, f.count());
            f.binding.commentsReview.performClick();
            f.runNext();
            assertEquals("REVIEW:0", f.calls.get(3));
            assertEquals(1, f.count());
            f.binding.commentsShort.performClick();
            assertTrue(f.work.isEmpty());
            assertEquals(2, f.count());
            f.binding.commentsPage.performClick();
            f.runNext();
            assertEquals("SHORT:4", f.calls.get(4));
            assertEquals(2, f.count());
            assertEquals("Duplicate raw page must stop More", View.GONE, f.binding.commentsPage.getVisibility());
        }
    }

    @Test public void sharedInFlightPageSurvivesDismissAndReopensFromTheSameCache() {
        try (Fixture f = new Fixture(Kind.REVIEW)) {
            assertTrue(f.binding.commentsReview.isSelected());
            assertEquals(1, f.work.size());
            assertFalse(((Future<?>) f.work.element()).isCancelled());
            assertEquals(Status.LOADING, f.comments.state().tab(Kind.REVIEW).status());
            f.runNext();
            assertEquals(List.of("REVIEW:0"), f.calls);
            assertEquals(1, f.count());
            f.binding.commentsPage.performClick();
            f.binding.commentsPage.performClick();
            assertEquals(1, f.work.size());
            Future<?> page = (Future<?>) f.work.element();
            f.dialog.dismiss();
            assertTrue(f.comments.isCurrent());
            assertFalse(page.isCancelled());
            f.runNext();
            assertEquals(List.of("REVIEW:0", "REVIEW:2"), f.calls);
            assertEquals(2, f.comments.state().tab(Kind.REVIEW).entries().size());
            assertEquals(Status.READY, f.comments.state().tab(Kind.REVIEW).status());
            assertEquals("Dismissed panel must stop observing", 1, f.count());
            f.showShared(Kind.REVIEW);
            assertTrue(f.work.isEmpty());
            assertTrue(f.binding.commentsReview.isSelected());
            assertEquals(2, f.count());
        }
    }

    @Test public void activityStopDismissesAndDetachesSharedPanelWithoutClosingController() {
        try (Fixture f = new Fixture(Kind.SHORT)) {
            Future<?> pending = (Future<?>) f.work.element();
            f.controller.pause().stop();
            assertFalse(f.dialog.isShowing());
            assertFalse(org.greenrobot.eventbus.EventBus.getDefault().isRegistered(f.dialog));
            assertTrue(f.comments.isCurrent());
            assertFalse(pending.isCancelled());
            f.runNext();
            assertEquals(1, f.comments.state().tab(Kind.SHORT).entries().size());
            assertEquals(0, f.count());
        }
    }

    @Test public void sharedDismissRestartsAnInitialTabCancelledBySwitching() {
        try (Fixture f = new Fixture(Kind.SHORT)) {
            Future<?> initial = (Future<?>) f.work.element();
            f.binding.commentsReview.performClick();
            assertTrue(initial.isCancelled());
            f.runNext();
            f.runNext();
            assertEquals(Status.IDLE, f.comments.state().tab(Kind.SHORT).status());
            f.dialog.dismiss();
            assertTrue(f.comments.isCurrent());
            assertEquals(1, f.work.size());
            f.runNext();
            assertEquals(List.of("REVIEW:0", "SHORT:0"), f.calls);
            assertEquals(1, f.comments.state().tab(Kind.SHORT).entries().size());
            assertEquals(1, f.comments.state().tab(Kind.REVIEW).entries().size());
        }
    }

    @Test public void leavingTabCancelsItsQueuedFutureAndDoesNotLoadOnRepeatedTabClick() {
        try (Fixture f = new Fixture()) {
            Future<?> shortTask = (Future<?>) f.work.element();
            f.binding.commentsReview.performClick();
            f.binding.commentsReview.performClick();
            assertTrue(shortTask.isCancelled());
            f.runNext();
            assertTrue(f.calls.isEmpty());
            f.runNext();
            assertEquals(List.of("REVIEW:0"), f.calls);
            f.binding.commentsShort.performClick();
            f.runNext();
            assertEquals(List.of("REVIEW:0", "SHORT:0"), f.calls);
        }
    }

    @Test public void dismissPinAndPolicyChangesRevokePendingWork() {
        for (String change : List.of("dismiss", "pin", "master", "wikidata", "source", "field", "config")) {
            try (Fixture f = new Fixture()) {
                Future<?> task = (Future<?>) f.work.element();
                switch (change) {
                    case "dismiss" -> f.dialog.dismiss();
                    case "pin" -> f.repository.pin(RESOURCE, new Identity(Source.DOUBAN, MediaType.MOVIE, "100"));
                    case "master" -> MetadataPreferences.setEnabled(false);
                    case "wikidata" -> MetadataPreferences.setWikidataEnabled(false);
                    case "source" -> MetadataPreferences.setFieldRules(withoutDouban(MetadataPreferences.fieldRules()));
                    case "field" -> MetadataPreferences.setFieldRules(MetadataPreferences.fieldRules().withRule(
                            MetadataFieldRules.Field.COMMENTS, new MetadataFieldRules.Rule(MetadataFieldRules.Mode.AGGREGATE, List.of())));
                    case "config" -> {
                        f.current.set(false);
                        com.fongmi.android.tv.event.ConfigEvent.vod();
                    }
                }
                Shadow.<ShadowLooper>extract(Looper.getMainLooper()).idle();
                assertTrue(change, task.isCancelled());
                f.runNext();
                assertTrue(change, f.calls.isEmpty());
            }
        }
    }

    @Test public void disabledNoMatchAndActualEmptyHaveDistinctStates() {
        try (Fixture f = new Fixture(false, true, false)) {
            assertTrue(f.work.isEmpty());
            assertEquals(f.activity.getString(R.string.metadata_comments_disabled), f.binding.commentsStatus.getText());
        }
        try (Fixture f = new Fixture(true, false, false)) {
            f.runNext();
            assertTrue(f.calls.isEmpty());
            assertEquals(f.activity.getString(R.string.metadata_comments_no_match), f.binding.commentsStatus.getText());
        }
        try (Fixture f = new Fixture(true, true, true)) {
            f.runNext();
            assertEquals(List.of("SHORT:0"), f.calls);
            assertEquals(f.activity.getString(R.string.metadata_comments_empty), f.binding.commentsStatus.getText());
        }
    }

    @Test public void contradictoryEmptyPageIsRetryableNotNoComments() {
        try (Fixture f = new Fixture()) {
            f.contradictoryPage = true;
            f.runNext();
            assertEquals(f.activity.getString(R.string.metadata_comments_error), f.binding.commentsStatus.getText());
            assertTrue(f.binding.commentsPage.performClick());
            f.runNext();
            assertEquals(List.of("SHORT:0", "SHORT:0"), f.calls);
            assertEquals(1, f.count());
        }
    }

    @Test public void vodConfigEventCancelsBeforeProviderCall() {
        try (Fixture f = new Fixture()) {
            Future<?> request = (Future<?>) f.work.element();
            ConfigEvent.vod();
            Shadow.<ShadowLooper>extract(Looper.getMainLooper()).idle();
            assertTrue(request.isCancelled());
            f.runNext();
            assertFalse(f.dialog.isShowing());
            assertTrue(f.calls.isEmpty());
        }
    }

    @Test public void policyAbaDiscardsAResultAlreadyPostedToMain() {
        try (Fixture f = new Fixture()) {
            f.work.remove().run();
            assertEquals(List.of("SHORT:0"), f.calls);
            var original = MetadataPreferences.fieldRules();
            MetadataPreferences.setFieldRules(withoutDouban(original));
            assertFalse(MetadataPreferences.isSourceEnabled(Source.DOUBAN));
            assertEquals(ID, f.repository.pinned(RESOURCE));
            MetadataPreferences.setFieldRules(original);
            assertTrue(MetadataPreferences.isSourceEnabled(Source.DOUBAN));
            assertEquals(original, MetadataPreferences.fieldRules());
            assertEquals(ID, f.repository.pinned(RESOURCE));
            Shadow.<ShadowLooper>extract(Looper.getMainLooper()).idle();
            assertFalse(f.dialog.isShowing());
            assertEquals(0, f.count());
        }
    }

    @Test public void unpinnedIdentityTransportFailureRetriesRatherThanShowingNoMatch() {
        assertIdentitySearchRetry(new IOException("transport detail"), R.string.metadata_comments_error);
    }

    @Test public void unpinnedIdentityRateLimitRetriesRatherThanShowingNoMatch() {
        assertIdentitySearchRetry(new DoubanRateLimitException(), R.string.metadata_comments_rate_limited);
    }

    private void assertIdentitySearchRetry(Exception failure, int expectedStatus) {
        try (Fixture f = new Fixture(true, false, false)) {
            f.searchFailure = failure;
            f.searchMatch = true;
            assertNull(f.repository.pinned(RESOURCE));
            f.runNext();
            assertEquals(1, f.searchCalls);
            assertEquals(0, f.count());
            assertTrue(f.calls.isEmpty());
            assertEquals(f.activity.getString(expectedStatus), f.binding.commentsStatus.getText());
            assertNotEquals(f.activity.getString(R.string.metadata_comments_no_match), f.binding.commentsStatus.getText());
            assertEquals(View.VISIBLE, f.binding.commentsPage.getVisibility());
            assertEquals(f.activity.getString(R.string.metadata_comments_retry), f.binding.commentsPage.getText());
            assertTrue(f.binding.commentsPage.performClick());
            assertEquals(View.VISIBLE, f.binding.commentsPage.getVisibility());
            assertEquals(f.activity.getString(R.string.metadata_comments_retry), f.binding.commentsPage.getText());
            f.runNext();
            assertEquals(2, f.searchCalls);
            assertEquals(List.of("SHORT:0"), f.calls);
            assertEquals(1, f.count());
        }
    }

    @Test public void rateLimitAndInvalidProviderNullPreserveRowsAndRetryRawOffset() {
        try (Fixture f = new Fixture()) {
            f.runNext();
            f.failure = new DoubanRateLimitException();
            f.binding.commentsPage.performClick();
            f.runNext();
            assertEquals(f.activity.getString(R.string.metadata_comments_rate_limited), f.binding.commentsStatus.getText());
            assertEquals(1, f.count());
            f.nullNext = true;
            f.binding.commentsPage.performClick();
            f.runNext();
            assertEquals(f.activity.getString(R.string.metadata_comments_error), f.binding.commentsStatus.getText());
            assertEquals(1, f.count());
            f.binding.commentsPage.performClick();
            f.runNext();
            assertEquals(List.of("SHORT:0", "SHORT:2", "SHORT:2", "SHORT:2"), f.calls);
            assertEquals(2, f.count());
        }
    }

    @Test public void plainRowsShareRatingAndOnlyReviewsLaunchSafeActionView() {
        try (Fixture f = new Fixture()) {
            f.runNext();
            var shortRow = f.row(0);
            assertFalse(shortRow.commentFacts.getText().toString().contains("4/5"));
            assertEquals(View.VISIBLE, shortRow.commentRating.getVisibility());
            assertEquals(View.GONE, shortRow.commentKind.getVisibility());
            assertTrue(shortRow.commentFacts.getText().toString().contains("Author"));
            assertTrue(shortRow.commentFacts.getText().toString().contains("2024-01-02"));
            assertEquals("plain <text>", shortRow.commentText.getText().toString());
            assertEquals(View.GONE, shortRow.commentOpen.getVisibility());
            assertFalse(shortRow.commentOpen.isFocusable());
            assertNull(Shadow.<ShadowActivity>extract(f.activity).getNextStartedActivity());
            f.binding.commentsReview.performClick();
            f.runNext();
            var reviewRow = f.row(0);
            assertEquals(View.GONE, reviewRow.commentKind.getVisibility());
            assertEquals(View.VISIBLE, reviewRow.commentRating.getVisibility());
            assertEquals("Title", reviewRow.commentTitle.getText());
            assertEquals(View.VISIBLE, reviewRow.commentOpen.getVisibility());
            assertTrue(reviewRow.commentOpen.isFocusable());
            assertFalse(reviewRow.commentOpen.isFocusableInTouchMode());
            reviewRow.commentOpen.performClick();
            Intent intent = Shadow.<ShadowActivity>extract(f.activity).getNextStartedActivity();
            assertNotNull(intent);
            assertEquals(Intent.ACTION_VIEW, intent.getAction());
            assertEquals("https://movie.douban.com/review/1/", intent.getDataString());
        }
    }

    @Test public void reducedViewportKeepsFooterUnclippedAndActionsTouchableAndDpadFocusable() {
        var app = RuntimeEnvironment.getApplication();
        Init.set(app);
        var inflater = LayoutInflater.from(new ContextThemeWrapper(app, R.style.Theme_WebHTV_Dialog));
        var b = DialogMetadataCommentsBinding.inflate(inflater);
        ViewGroup root = b.getRoot();
        assertSame(root, b.commentsFooter.getParent());
        assertSame(root, b.commentsList.getParent().getParent());
        assertSame(root, b.commentsShort.getParent().getParent());
        for (int[] viewport : new int[][]{{360, 640}, {640, 320}, {900, 420}, {640, 150}}) {
            b.commentsTitle.setVisibility(viewport[1] < 210 ? View.GONE : View.VISIBLE);
            float density = app.getResources().getDisplayMetrics().density;
            int width = Math.round(viewport[0] * density), height = Math.round(viewport[1] * density);
            root.measure(View.MeasureSpec.makeMeasureSpec(width, View.MeasureSpec.EXACTLY),
                    View.MeasureSpec.makeMeasureSpec(height, View.MeasureSpec.EXACTLY));
            root.layout(0, 0, width, height);
            assertTrue(b.commentsList.getHeight() > 0);
            for (View button : List.of(b.commentsShort, b.commentsReview, b.commentsPage, b.commentsClose)) {
                Rect bounds = new Rect(0, 0, button.getWidth(), button.getHeight());
                root.offsetDescendantRectToMyCoords(button, bounds);
                assertTrue(bounds.toString(), bounds.top >= 0 && bounds.bottom <= height && bounds.left >= 0 && bounds.right <= width);
                assertTrue(button.getHeight() >= Math.round(48 * density));
                assertTrue(button.isFocusable());
                assertFalse(button.isFocusableInTouchMode());
            }
        }
        assertEquals(R.id.commentsReview, b.commentsShort.getNextFocusRightId());
        assertEquals(R.id.commentsShort, b.commentsReview.getNextFocusLeftId());
        assertEquals(R.id.commentsClose, b.commentsPage.getNextFocusRightId());
        assertSame(b.commentsReview, FocusFinder.getInstance().findNextFocus(root, b.commentsShort, View.FOCUS_RIGHT));
        try (Fixture f = new Fixture()) {
            View close = f.binding.commentsClose;
            int size = Math.round(80 * app.getResources().getDisplayMetrics().density);
            close.layout(0, 0, size, size);
            long now = SystemClock.uptimeMillis();
            MotionEvent down = MotionEvent.obtain(now, now, MotionEvent.ACTION_DOWN, size / 2f, size / 2f, 0);
            MotionEvent up = MotionEvent.obtain(now, now + 20, MotionEvent.ACTION_UP, size / 2f, size / 2f, 0);
            try {
                assertTrue(close.dispatchTouchEvent(down));
                assertTrue(close.dispatchTouchEvent(up));
                Shadow.<ShadowLooper>extract(Looper.getMainLooper()).idle();
                assertFalse(f.dialog.isShowing());
                assertTrue(f.calls.isEmpty());
            } finally {
                down.recycle();
                up.recycle();
            }
        }
    }

    @org.robolectric.annotation.GraphicsMode(org.robolectric.annotation.GraphicsMode.Mode.NATIVE)
    @Test public void longReviewRetainsFullTextAndDpadScrollsWithinTheRow() {
        try (Fixture f = new Fixture()) {
            f.runNext();
            f.reviewText = "A complete review paragraph. ".repeat(200).trim();
            f.binding.commentsReview.performClick();
            f.runNext();
            var list = f.binding.commentsList;
            list.measure(View.MeasureSpec.makeMeasureSpec(500, View.MeasureSpec.EXACTLY),
                    View.MeasureSpec.makeMeasureSpec(300, View.MeasureSpec.EXACTLY));
            list.layout(0, 0, 500, 300);
            var holder = list.findViewHolderForAdapterPosition(0);
            assertNotNull(holder);
            var row = AdapterMetadataCommentBinding.bind(holder.itemView);
            assertEquals(f.reviewText, row.commentText.getText().toString());
            assertEquals(Integer.MAX_VALUE, row.commentText.getMaxLines());
            assertNull(row.commentText.getEllipsize());
            assertTrue(holder.itemView.getHeight() > list.getHeight());
            assertTrue(holder.itemView.requestFocusFromTouch());
            assertFalse(holder.itemView.isInTouchMode());
            assertTrue(holder.itemView.isFocused());
            int start = holder.itemView.getTop();
            assertTrue(list.dispatchKeyEvent(new KeyEvent(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_DPAD_DOWN)));
            assertTrue(holder.itemView.getTop() < start);
            assertTrue(list.dispatchKeyEvent(new KeyEvent(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_DPAD_UP)));
            assertEquals(start, holder.itemView.getTop());
        }
    }

    private static MetadataFieldRules withoutDouban(MetadataFieldRules rules) {
        for (var field : MetadataFieldRules.Field.values()) {
            var rule = rules.rule(field);
            var order = new ArrayList<>(rule.order());
            order.remove(MetadataFieldRules.Origin.DOUBAN);
            rules = rules.withRule(field, new MetadataFieldRules.Rule(rule.mode(), order));
        }
        return rules;
    }

    private static final class Fixture implements AutoCloseable {
        final org.robolectric.android.controller.ActivityController<FragmentActivity> controller;
        final FragmentActivity activity;
        final MetadataRepository repository;
        final MetadataCommentsController comments;
        MetadataCommentsDialog dialog;
        DialogMetadataCommentsBinding binding;
        final ArrayDeque<Runnable> work = new ArrayDeque<>();
        final List<String> calls = new ArrayList<>();
        String reviewText = "plain &lt;text&gt;";
        final AtomicBoolean current = new AtomicBoolean(true);
        boolean failNext, nullNext, contradictoryPage;
        IOException failure;
        Exception searchFailure;
        boolean searchMatch;
        int searchCalls;

        Fixture() { this(true, true, false); }

        Fixture(Kind initialKind) { this(true, true, false, initialKind); }

        Fixture(boolean enabled, boolean pinned, boolean emptyPage) { this(enabled, pinned, emptyPage, null); }

        Fixture(boolean enabled, boolean pinned, boolean emptyPage, Kind initialKind) {
            Init.set(RuntimeEnvironment.getApplication());
            MetadataPreferences.setEnabled(enabled);
            MetadataPreferences.setWikidataEnabled(true);
            MetadataPreferences.resetFieldRules();
            controller = Robolectric.buildActivity(FragmentActivity.class).setup();
            activity = controller.get();
            repository = new MetadataRepository(List.of(new MetadataProvider() {
                @Override public Source source() { return Source.DOUBAN; }
                @Override public Availability availability(Resource ignored) { return Availability.AVAILABLE; }
                @Override public List<Candidate> search(Resource resource, Query query) { return List.of(); }
                @Override public List<Candidate> searchComments(Resource r, Query q) throws Exception {
                    searchCalls++;
                    assertEquals(RESOURCE, r);
                    assertEquals(QUERY, q);
                    if (searchFailure != null) { Exception next = searchFailure; searchFailure = null; throw next; }
                    return searchMatch ? List.of(new Candidate(ID, q.title(), q.year(), "")) : List.of();
                }
                @Override public DetailMetadata detail(Resource resource, Identity id, String language) { return DetailMetadata.EMPTY; }
                @Override public Page comments(Resource r, Identity id, Kind kind, int offset, String language) throws IOException {
                    calls.add(kind.name() + ":" + offset);
                    if (failNext) { failNext = false; throw new IOException("fixture"); }
                    if (failure != null) { var error = failure; failure = null; throw error; }
                    if (nullNext) { nullNext = false; return null; }
                    if (contradictoryPage) { contradictoryPage = false; return new Page(kind, List.of(), 20, offset, 0); }
                    if (emptyPage) return new Page(kind, List.of(), 0, offset, 0);
                    boolean review = kind == Kind.REVIEW;
                    return new Page(kind, List.of(new Entry(Source.DOUBAN, kind, offset == 0 ? "1" : "2", "Title",
                            review ? reviewText : "plain &lt;text&gt;", "Author", 4, 5, "2024-01-02", 7, 3,
                            review ? "https://movie.douban.com/review/1/" : "https://movie.douban.com/subject/99/comments?comment_id=1")), 20, offset, 2);
                }
            }), new MetadataPreferences(), source -> MetadataPreferences.isEnabled() && MetadataPreferences.isSourceEnabled(source),
                    Clock.systemUTC(), MetadataPreferences::fieldRules, MetadataPreferences::policyRevision);
            if (enabled && pinned) assertTrue(repository.pin(RESOURCE, ID));
            if (initialKind == null) {
                comments = null;
                dialog = MetadataCommentsDialog.show(activity, repository, RESOURCE, QUERY, work::add, current::get);
                binding = ReflectionHelpers.getField(dialog, "binding");
            } else {
                comments = new MetadataCommentsController(repository, RESOURCE, QUERY, work::add,
                        new android.os.Handler(Looper.getMainLooper())::post, current::get, MetadataPreferences::policyRevision);
                comments.select(initialKind);
                showShared(initialKind);
            }
        }

        void showShared(Kind kind) {
            dialog = MetadataCommentsDialog.show(activity, comments, kind);
            binding = ReflectionHelpers.getField(dialog, "binding");
        }

        void runNext() { work.remove().run(); Shadow.<ShadowLooper>extract(Looper.getMainLooper()).idle(); }
        int count() { return binding.commentsList.getAdapter().getItemCount(); }
        @SuppressWarnings("unchecked") AdapterMetadataCommentBinding row(int position) {
            var adapter = (androidx.recyclerview.widget.RecyclerView.Adapter<androidx.recyclerview.widget.RecyclerView.ViewHolder>)
                    binding.commentsList.getAdapter();
            var holder = adapter.createViewHolder(binding.commentsList, adapter.getItemViewType(position));
            adapter.bindViewHolder(holder, position);
            return AdapterMetadataCommentBinding.bind(holder.itemView);
        }
        @Override public void close() {
            dialog.dismiss();
            if (comments != null) comments.close();
            repository.clear(RESOURCE);
            MetadataPreferences.setEnabled(true);
            MetadataPreferences.setWikidataEnabled(true);
            MetadataPreferences.resetFieldRules();
            if (activity.getLifecycle().getCurrentState().isAtLeast(androidx.lifecycle.Lifecycle.State.STARTED)) controller.pause().stop();
            controller.destroy();
            Shadow.<ShadowLooper>extract(Looper.getMainLooper()).idle();
        }
    }
}
