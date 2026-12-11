package com.fongmi.android.tv.ui.presenter;

import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import android.app.Activity;
import android.app.Application;
import android.graphics.drawable.ColorDrawable;
import android.widget.FrameLayout;
import android.widget.ImageView;

import androidx.fragment.app.FragmentActivity;
import androidx.leanback.widget.Presenter;

import com.bumptech.glide.Glide;
import com.bumptech.glide.request.target.DrawableImageViewTarget;
import com.fongmi.android.tv.R;
import com.fongmi.android.tv.bean.Style;

import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.android.controller.ActivityController;
import org.robolectric.annotation.Config;
import org.robolectric.annotation.ConscryptMode;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = 28, application = Application.class)
@ConscryptMode(ConscryptMode.Mode.OFF)
public class VodPresenterRecycleTest {

    @Test
    public void recyclesRectCardAfterActivityDestroyed() {
        recycleAfterDestroy(Style.rect());
    }

    @Test
    public void recyclesListCardAfterActivityDestroyed() {
        recycleAfterDestroy(Style.list());
    }

    @Test
    public void recyclesOvalCardAfterActivityDestroyed() {
        recycleAfterDestroy(Style.get(0, 1, 1.0f));
    }

    @Test
    public void recyclingClearsRequestOwnedByLiveActivity() {
        ActivityController<FragmentActivity> controller = Robolectric.buildActivity(FragmentActivity.class).setup();
        FragmentActivity activity = controller.get();
        try {
            VodPresenter presenter = new VodPresenter(null, Style.rect(), new int[]{120, 180});
            Presenter.ViewHolder holder = createCard(activity, presenter);
            ImageView image = holder.view.findViewById(R.id.image);
            DrawableImageViewTarget target = new DrawableImageViewTarget(image);
            Glide.with(activity).load(new ColorDrawable(0xffcc2244)).into(target);
            assertNotNull(target.getRequest());

            presenter.onUnbindViewHolder(holder);

            assertNull(target.getRequest());
        } finally {
            controller.pause().stop().destroy();
        }
    }

    private void recycleAfterDestroy(Style style) {
        ActivityController<FragmentActivity> controller = Robolectric.buildActivity(FragmentActivity.class).setup();
        FragmentActivity activity = controller.get();
        VodPresenter presenter = new VodPresenter(null, style, new int[]{120, 180});
        Presenter.ViewHolder holder = createCard(activity, presenter);
        controller.pause().stop().destroy();
        assertTrue(activity.isDestroyed());

        presenter.onUnbindViewHolder(holder);
    }

    private Presenter.ViewHolder createCard(Activity activity, VodPresenter presenter) {
        activity.setTheme(R.style.Theme_WebHTV);
        return presenter.onCreateViewHolder(new FrameLayout(activity));
    }
}
