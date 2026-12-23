package com.fongmi.android.tv.ui.dialog;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;

import android.app.Dialog;
import android.view.KeyEvent;
import android.view.MotionEvent;
import android.view.View;

import androidx.fragment.app.DialogFragment;
import androidx.fragment.app.FragmentActivity;

import com.fongmi.android.tv.R;
import com.fongmi.android.tv.bean.Danmaku;
import com.fongmi.android.tv.databinding.DialogDanmakuBinding;
import com.fongmi.android.tv.setting.DanmakuSettingTest;
import com.fongmi.android.tv.ui.adapter.DanmakuAdapter;

import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;
import org.robolectric.shadows.ShadowLooper;

import java.util.List;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = 28, application = DanmakuSettingTest.TestApp.class, qualifiers = "w960dp-h540dp-land")
public class DanmakuDialogFocusTest {
    private FragmentActivity host;
    private DialogDanmakuBinding binding;

    @Before
    public void setUp() {
        host = Robolectric.buildActivity(FragmentActivity.class).setup().get();
        host.setTheme(R.style.Theme_App);
    }

    private Dialog show(DialogFragment fragment) {
        fragment.showNow(host.getSupportFragmentManager(), null);
        ShadowLooper.idleMainLooper();
        return fragment.requireDialog();
    }

    private Dialog showPicker() {
        DanmakuDialog picker = DanmakuDialog.create();
        Dialog dialog = show(picker);
        binding = DialogDanmakuBinding.bind(picker.requireView());
        binding.search.setVisibility(View.VISIBLE);
        binding.content.setVisibility(View.VISIBLE);
        binding.recycler.setVisibility(View.VISIBLE);
        binding.recycler.setAdapter(new DanmakuAdapter(item -> {}).addAll(List.of(Danmaku.empty())));
        ShadowLooper.idleMainLooper();
        return dialog;
    }

    @Test
    public void sourceAndToolbarAreReachableInBothDirections() {
        showPicker();
        View source = binding.recycler.getChildAt(0);
        assertTrue(source.requestFocus());
        move(View.FOCUS_UP, binding.search);
        move(View.FOCUS_RIGHT, binding.content);
        move(View.FOCUS_RIGHT, binding.load);
        move(View.FOCUS_RIGHT, binding.choose);
        move(View.FOCUS_RIGHT, binding.setting);
        move(View.FOCUS_LEFT, binding.choose);
        move(View.FOCUS_DOWN, source);
    }

    @Test
    public void upSkipsHiddenSearchAction() {
        showPicker();
        binding.search.setVisibility(View.GONE);
        ShadowLooper.idleMainLooper();
        assertTrue(binding.recycler.getChildAt(0).requestFocus());
        move(View.FOCUS_UP, binding.content);
    }

    @Test
    public void toolbarActionsCanKeepFocusWhenRemoteEntersTouchMode() {
        showPicker();
        for (View action : new View[]{binding.search, binding.content, binding.load, binding.choose, binding.setting}) {
            assertTrue(host.getResources().getResourceEntryName(action.getId()), action.isFocusableInTouchMode());
        }
    }

    @Test
    public void pickerKeepsSearchFocusAfterOutsideTouchUntilBack() {
        Dialog dialog = showPicker();
        assertTrue(binding.recycler.getChildAt(0).requestFocus());
        move(View.FOCUS_UP, binding.search);
        dialog.findViewById(com.google.android.material.R.id.touch_outside).performClick();
        ShadowLooper.idleMainLooper();
        assertTrue("Outside touch dismissed picker", dialog.isShowing());
        assertSame(binding.search, dialog.getCurrentFocus());
        move(View.FOCUS_RIGHT, binding.content);
        assertBackCloses(dialog);
    }

    @Test
    public void settingsKeepFocusedTabAfterOutsideTouchUntilBack() {
        DanmakuSettingDialog.SideSheet settings = new DanmakuSettingDialog.SideSheet();
        Dialog dialog = show(settings);
        View timing = dialog.findViewById(R.id.tabTiming);
        assertTrue(timing.requestFocus());
        settings.requireView().performClick();
        ShadowLooper.idleMainLooper();
        assertTrue("Outside touch dismissed settings", dialog.isShowing());
        assertSame(timing, dialog.getCurrentFocus());
        assertTrue(timing.isFocusableInTouchMode());
        assertBackCloses(dialog);
    }

    @Test
    public void searchSurvivesOutsideTouchUntilBack() {
        Dialog dialog = show(DanmakuSearchDialog.create());
        MotionEvent outside = MotionEvent.obtain(0, 0, MotionEvent.ACTION_DOWN, -100, -100, 0);
        try {
            dialog.dispatchTouchEvent(outside);
        } finally {
            outside.recycle();
        }
        ShadowLooper.idleMainLooper();
        assertTrue("Outside touch dismissed search", dialog.isShowing());
        assertBackCloses(dialog);
    }

    private void assertBackCloses(Dialog dialog) {
        dialog.dispatchKeyEvent(new KeyEvent(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_BACK));
        dialog.dispatchKeyEvent(new KeyEvent(KeyEvent.ACTION_UP, KeyEvent.KEYCODE_BACK));
        ShadowLooper.idleMainLooper();
        assertFalse(dialog.isShowing());
    }

    private void move(int direction, View expected) {
        View focus = binding.getRoot().findFocus();
        assertSame(expected, focus.focusSearch(direction));
        assertTrue(expected.requestFocus());
    }
}
