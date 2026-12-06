package com.fongmi.android.tv.ui.activity;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import android.view.View;
import android.widget.EditText;

import com.fongmi.android.tv.R;
import com.fongmi.android.tv.bean.Word;
import com.fongmi.android.tv.setting.Setting;
import com.github.catvod.net.OkHttp;

import org.junit.After;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.android.controller.ActivityController;
import org.robolectric.annotation.Config;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = 28)
public class SearchSuggestInvalidationTest {

    private static final String IQIYI_A = "{\"data\":[{\"title\":\"Alpha Result\"}]}";
    private static final String IQIYI_B = "{\"data\":[{\"title\":\"Beta Result\"}]}";

    @After
    public void tearDown() {
        OkHttp.cancelAll();
    }

    @Test
    public void staleSuggestFromAIsRejectedDuringBDebounceWindow() {
        ActivityController<SearchActivity> controller = Robolectric.buildActivity(SearchActivity.class).create().start().resume();
        SearchActivity activity = controller.get();
        activity.findViewById(R.id.mic).clearAnimation();
        EditText keyword = activity.findViewById(R.id.keyword);

        // Type "A" -> sequence increments immediately
        keyword.setText("A");
        int seqA = activity.getSuggestSeqForTest();

        // User immediately types "B" before B's 220ms debounce runnable runs
        keyword.setText("B");
        int seqB = activity.getSuggestSeqForTest();
        assertTrue("Typing B must immediately advance sequence before 220ms debounce", seqB > seqA);

        // Deliver late suggest result for A while B is still inside the 220ms debounce window
        activity.setSuggestAdapter(seqA, "A", IQIYI_A, false);
        assertEquals("Stale suggest from A must NOT populate word adapter under B", 0, activity.getWordAdapterForTest().getItemCount());

        // Delivering valid result for current seqB & keyword "B" succeeds
        activity.setSuggestAdapter(seqB, "B", IQIYI_B, false);
        assertEquals(1, activity.getWordAdapterForTest().getItemCount());

        controller.pause().stop().destroy();
    }

    @Test
    public void clearingInputAndDestroyingActivityRejectPendingSuggestResults() {
        ActivityController<SearchActivity> controller = Robolectric.buildActivity(SearchActivity.class).create().start().resume();
        SearchActivity activity = controller.get();
        activity.findViewById(R.id.mic).clearAnimation();
        EditText keyword = activity.findViewById(R.id.keyword);

        keyword.setText("B");
        int seqB = activity.getSuggestSeqForTest();

        // User clears input -> immediately switches back to hot words and invalidates seqB
        keyword.setText("");
        assertEquals(View.VISIBLE, activity.getHotGroupForTest().getVisibility());

        // Late suggest for B arrives after clearing input
        activity.setSuggestAdapter(seqB, "B", IQIYI_B, false);
        assertEquals("Cleared input must reject stale suggest", 0, activity.getWordAdapterForTest().getItemCount());
        assertEquals(View.VISIBLE, activity.getHotGroupForTest().getVisibility());

        // Type "C", capture pending 220ms debounce runnable, then exit/destroy activity
        keyword.setText("C");
        int seqC = activity.getSuggestSeqForTest();
        Runnable pendingRunnable = activity.getSuggestRunnableForTest();
        assertNotNull("Debounced suggest runnable should be scheduled for C", pendingRunnable);

        activity.finish();
        controller.pause().stop().destroy();
        assertNull("onDestroy must remove and clear pending suggest runnable", activity.getSuggestRunnableForTest());

        // Even if the captured runnable or a late HTTP callback fires post-destroy, both must safely no-op
        pendingRunnable.run();
        activity.setSuggestAdapter(seqC, "C", IQIYI_A, false);
        assertEquals(0, activity.getWordAdapterForTest().getItemCount());
    }

    @Test
    public void whitespaceInputOnSearchCancelsSuggestAndHotResponsePersistsWhileTyping() {
        Setting.putHotTv("");
        ActivityController<SearchActivity> controller = Robolectric.buildActivity(SearchActivity.class).create().start().resume();
        SearchActivity activity = controller.get();
        activity.findViewById(R.id.mic).clearAnimation();
        EditText keyword = activity.findViewById(R.id.keyword);

        // Whitespace-only input must treat query as empty (show hot words, no suggest runnable)
        keyword.setText("   ");
        assertNull("Whitespace-only query must not schedule suggest runnable", activity.getSuggestRunnableForTest());
        assertEquals(View.VISIBLE, activity.getHotGroupForTest().getVisibility());

        // Start typing before hot-word rank response arrives -> hot response must STILL persist to Setting
        keyword.setText("Drama");
        int seqBeforeSearch = activity.getSuggestSeqForTest();
        assertNotNull(activity.getSuggestRunnableForTest());
        String hotJson = "{\"data\":[{\"title\":\"Hot Show 1\"}]}";
        activity.deliverHotTvForTest(hotJson);
        assertEquals("Hot words arriving while typing must still be saved", hotJson, Setting.getHotTv());
        assertEquals(1, Word.objectFrom(Setting.getHotTv()).getData().size());
        assertEquals("Hot Show 1", Word.objectFrom(Setting.getHotTv()).getData().get(0).getTitle());

        // Triggering onSearch() must cancel the pending 220ms suggest runnable and advance sequence immediately
        activity.onSearch();
        assertNull("onSearch must cancel pending suggest runnable", activity.getSuggestRunnableForTest());
        assertTrue("onSearch must invalidate prior suggest sequence", activity.getSuggestSeqForTest() > seqBeforeSearch);

        // Clearing input later restores hot group visibility with saved hot words available
        keyword.setText("");
        assertEquals(View.VISIBLE, activity.getHotGroupForTest().getVisibility());
        assertEquals(hotJson, Setting.getHotTv());

        controller.pause().stop().destroy();
    }
}
