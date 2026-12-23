package com.fongmi.android.tv.ui.dialog;

import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;

import android.app.Activity;
import android.view.View;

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
    private Activity host;
    private DialogDanmakuBinding binding;

    @Before
    public void setUp() {
        host = Robolectric.buildActivity(Activity.class).setup().get();
        host.setTheme(com.google.android.material.R.style.Theme_MaterialComponents_DayNight_NoActionBar);
        binding = DialogDanmakuBinding.inflate(host.getLayoutInflater());
        binding.search.setVisibility(View.VISIBLE);
        binding.recycler.setAdapter(new DanmakuAdapter(item -> {}).addAll(List.of(Danmaku.empty())));
        host.setContentView(binding.getRoot());
        ShadowLooper.idleMainLooper();
    }

    @Test
    public void sourceAndToolbarAreReachableInBothDirections() {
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
        binding.search.setVisibility(View.GONE);
        ShadowLooper.idleMainLooper();
        assertTrue(binding.recycler.getChildAt(0).requestFocus());
        move(View.FOCUS_UP, binding.content);
    }

    @Test
    public void toolbarActionsCanKeepFocusWhenRemoteEntersTouchMode() {
        for (View action : new View[]{binding.search, binding.content, binding.load, binding.choose, binding.setting}) {
            assertTrue(host.getResources().getResourceEntryName(action.getId()), action.isFocusableInTouchMode());
        }
    }

    private void move(int direction, View expected) {
        View focus = binding.getRoot().findFocus();
        assertSame(expected, focus.focusSearch(direction));
        assertTrue(expected.requestFocus());
    }
}
