package com.fongmi.android.tv.ui.activity;

import android.content.Context;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.FrameLayout;
import android.widget.HorizontalScrollView;

import com.fongmi.android.tv.App;
import com.fongmi.android.tv.databinding.ActivityVideoBinding;

import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.annotation.Config;
import org.robolectric.annotation.ConscryptMode;
import org.robolectric.util.ReflectionHelpers;

import java.lang.reflect.Field;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertSame;

@RunWith(RobolectricTestRunner.class)
@ConscryptMode(ConscryptMode.Mode.OFF)
@Config(sdk = 28, application = VideoActivityCustomButtonLayoutTest.TestApp.class,
        qualifiers = "land-mdpi")
public class VideoActivityCustomButtonLayoutTest {
    private VideoActivity activity;
    private FrameLayout video;
    private RecordingScrollView left;
    private RecordingScrollView right;

    public static class TestApp extends App {
        @Override
        public void onCreate() {
        }
    }

    @Before
    public void setUp() throws Exception {
        Context context = RuntimeEnvironment.getApplication();
        video = new FrameLayout(context);
        video.setTag("land");
        video.layout(0, 0, 1920, 1080);
        left = new RecordingScrollView(context);
        right = new RecordingScrollView(context);
        FrameLayout.LayoutParams leftParams = new FrameLayout.LayoutParams(1, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.TOP | Gravity.START);
        FrameLayout.LayoutParams rightParams = new FrameLayout.LayoutParams(1, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.TOP | Gravity.END);
        leftParams.leftMargin = 8;
        rightParams.rightMargin = 8;
        video.addView(left, leftParams);
        video.addView(right, rightParams);
        ActivityVideoBinding binding = allocate(ActivityVideoBinding.class);
        ReflectionHelpers.setField(binding, "rootView", video);
        ReflectionHelpers.setField(binding, "video", video);
        activity = allocate(VideoActivity.class);
        ReflectionHelpers.setField(activity, "mBinding", binding);
        ReflectionHelpers.setField(activity, "mCustomLeftButtons", left);
        ReflectionHelpers.setField(activity, "mCustomRightButtons", right);
        resetRequests();
    }

    @Test
    public void unchangedBoundsDoNotRequestAnotherLayout() {
        update();
        assertBounds(944, 682);
        resetRequests();

        update();
        update();

        assertRequests(0, 0);
    }

    @Test
    public void changedWidthUpdatesOnlyTheStaleSide() {
        update();
        left.getLayoutParams().width--;
        resetRequests();

        update();

        assertBounds(944, 682);
        assertRequests(1, 0);
    }

    @Test
    public void changedTopMarginUpdatesOnlyTheStaleSide() {
        update();
        ((FrameLayout.LayoutParams) right.getLayoutParams()).topMargin--;
        resetRequests();

        update();

        assertBounds(944, 682);
        assertRequests(0, 1);
    }

    @Test
    public void resizedViewportUpdatesBothSidesOnceAndPreservesOtherParams() {
        update();
        FrameLayout.LayoutParams leftParams = (FrameLayout.LayoutParams) left.getLayoutParams();
        FrameLayout.LayoutParams rightParams = (FrameLayout.LayoutParams) right.getLayoutParams();
        video.layout(0, 0, 1280, 720);
        resetRequests();

        update();
        update();

        assertBounds(624, 448);
        assertRequests(1, 1);
        assertSame(leftParams, left.getLayoutParams());
        assertSame(rightParams, right.getLayoutParams());
        assertEquals(Gravity.TOP | Gravity.START, leftParams.gravity);
        assertEquals(Gravity.TOP | Gravity.END, rightParams.gravity);
        assertEquals(8, leftParams.leftMargin);
        assertEquals(8, rightParams.rightMargin);
        assertEquals(ViewGroup.LayoutParams.WRAP_CONTENT, leftParams.height);
        assertEquals(ViewGroup.LayoutParams.WRAP_CONTENT, rightParams.height);
    }

    @Test
    public void measuredButtonHeightUpdatesVerticalPlacementOnce() {
        update();
        left.measure(View.MeasureSpec.makeMeasureSpec(944, View.MeasureSpec.EXACTLY),
                View.MeasureSpec.makeMeasureSpec(80, View.MeasureSpec.EXACTLY));
        resetRequests();

        update();
        update();

        assertBounds(944, 662);
        assertRequests(1, 1);
    }

    @Test
    public void portraitAndUnmeasuredVideoDoNotChangeLayout() {
        video.setTag("port");
        update();
        video.setTag("land");
        video.layout(0, 0, 0, 0);
        update();

        assertRequests(0, 0);
        assertEquals(1, left.getLayoutParams().width);
        assertEquals(1, right.getLayoutParams().width);
    }

    @Test
    public void narrowVideoPreservesMinimumWidthAndTopMargin() {
        video.layout(0, 0, 100, 20);

        update();
        update();

        assertBounds(96, 8);
        assertRequests(1, 1);
    }

    private void update() {
        ReflectionHelpers.callInstanceMethod(activity, "updateCustomButtonLayout");
    }

    private void resetRequests() {
        left.layoutRequests = 0;
        right.layoutRequests = 0;
    }

    private void assertRequests(int leftRequests, int rightRequests) {
        assertEquals("left button layout requests", leftRequests, left.layoutRequests);
        assertEquals("right button layout requests", rightRequests, right.layoutRequests);
    }

    private void assertBounds(int width, int top) {
        FrameLayout.LayoutParams leftParams = (FrameLayout.LayoutParams) left.getLayoutParams();
        FrameLayout.LayoutParams rightParams = (FrameLayout.LayoutParams) right.getLayoutParams();
        assertEquals(width, leftParams.width);
        assertEquals(width, rightParams.width);
        assertEquals(top, leftParams.topMargin);
        assertEquals(top, rightParams.topMargin);
    }

    private static <T> T allocate(Class<T> type) throws Exception {
        Class<?> unsafe = Class.forName("sun.misc.Unsafe");
        Field field = unsafe.getDeclaredField("theUnsafe");
        field.setAccessible(true);
        return type.cast(unsafe.getMethod("allocateInstance", Class.class).invoke(field.get(null), type));
    }

    private static class RecordingScrollView extends HorizontalScrollView {
        int layoutRequests;

        RecordingScrollView(Context context) {
            super(context);
        }

        @Override
        public void requestLayout() {
            layoutRequests++;
            super.requestLayout();
        }
    }
}
