package com.fongmi.android.tv.ui.dialog;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import android.os.Bundle;

import androidx.fragment.app.FragmentActivity;

import com.fongmi.android.tv.R;
import com.fongmi.android.tv.utils.Timer;

import org.junit.After;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.android.controller.ActivityController;
import org.robolectric.annotation.Config;

import java.lang.reflect.Field;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = 33)
public class TimerDialogTest {

    @After
    public void tearDown() {
        Timer.get().setCallback(null);
        Timer.get().reset();
    }

    @Test
    public void onFinish_afterOnSaveInstanceState_doesNotThrowIllegalStateException() throws Exception {
        ActivityController<HostActivity> controller = Robolectric.buildActivity(HostActivity.class).setup();
        HostActivity activity = controller.get();
        TimerDialog dialog = TimerDialog.create();
        dialog.show(activity);
        activity.getSupportFragmentManager().executePendingTransactions();
        assertTrue(dialog.isAdded());

        controller.pause().saveInstanceState(new Bundle()).stop();
        assertTrue(dialog.isStateSaved());

        dialog.onFinish();

        assertNull(getTimerCallback());
    }

    @Test
    public void dismiss_afterOnSaveInstanceState_usesStateLossSafePath() throws Exception {
        ActivityController<HostActivity> controller = Robolectric.buildActivity(HostActivity.class).setup();
        HostActivity activity = controller.get();
        TimerDialog dialog = TimerDialog.create();
        dialog.show(activity);
        activity.getSupportFragmentManager().executePendingTransactions();

        controller.pause().saveInstanceState(new Bundle()).stop();
        assertTrue(dialog.isStateSaved());

        dialog.dismiss();

        assertNull(getTimerCallback());
    }

    @Test
    public void onDestroyView_detachesTimerCallbackAndIgnoresLateTick() throws Exception {
        ActivityController<HostActivity> controller = Robolectric.buildActivity(HostActivity.class).setup();
        HostActivity activity = controller.get();
        TimerDialog dialog = TimerDialog.create();
        dialog.show(activity);
        activity.getSupportFragmentManager().executePendingTransactions();

        dialog.onDestroyView();

        assertNull(getTimerCallback());
        dialog.onTick(1000L);
        assertFalse(Timer.get().isRunning());
    }

    private static Object getTimerCallback() throws Exception {
        Field field = Timer.class.getDeclaredField("callback");
        field.setAccessible(true);
        return field.get(Timer.get());
    }

    public static class HostActivity extends FragmentActivity {
        @Override
        protected void onCreate(Bundle savedInstanceState) {
            setTheme(R.style.Theme_App);
            super.onCreate(savedInstanceState);
        }
    }
}
