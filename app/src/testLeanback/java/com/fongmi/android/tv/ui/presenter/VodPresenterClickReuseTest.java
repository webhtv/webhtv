package com.fongmi.android.tv.ui.presenter;

import android.view.View;
import android.widget.FrameLayout;

import androidx.appcompat.view.ContextThemeWrapper;
import androidx.leanback.widget.Presenter;

import com.fongmi.android.tv.App;
import com.fongmi.android.tv.R;
import com.fongmi.android.tv.bean.Style;
import com.fongmi.android.tv.bean.Vod;

import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.annotation.Config;
import org.robolectric.annotation.ConscryptMode;
import org.robolectric.shadow.api.Shadow;
import org.robolectric.shadows.ShadowView;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = 28, application = App.class)
@ConscryptMode(ConscryptMode.Mode.OFF)
public class VodPresenterClickReuseTest {

    @Test
    public void threeCardStylesReuseHandlersAcrossBindsAndRecycling() {
        for (Style style : styles()) {
            VodPresenter presenter = newPresenter(style, new RecordingClicks());
            Presenter.ViewHolder holder = createHolder(presenter);
            ShadowView view = Shadow.extract(holder.view);
            presenter.onBindViewHolder(holder, vod("first"));
            View.OnClickListener click = view.getOnClickListener();
            View.OnLongClickListener longClick = view.getOnLongClickListener();
            assertNotNull(click);
            assertNotNull(longClick);

            presenter.onBindViewHolder(holder, vod("second"));
            assertSame(style.getType() + " click allocated again", click, view.getOnClickListener());
            assertSame(style.getType() + " long click allocated again", longClick, view.getOnLongClickListener());
            presenter.onUnbindViewHolder(holder);
            presenter.onBindViewHolder(holder, vod("third"));
            assertSame(style.getType() + " click changed after recycling", click, view.getOnClickListener());
            assertSame(style.getType() + " long click changed after recycling", longClick, view.getOnLongClickListener());
            presenter.onUnbindViewHolder(holder);
        }
    }

    @Test
    public void callbacksUseCurrentItemAndDoNotDispatchAfterUnbind() {
        for (Style style : styles()) {
            RecordingClicks clicks = new RecordingClicks();
            VodPresenter presenter = newPresenter(style, clicks);
            Presenter.ViewHolder holder = createHolder(presenter);
            Vod first = vod("first");
            Vod second = vod("second");
            Vod third = vod("third");
            presenter.onBindViewHolder(holder, first);
            holder.view.performClick();
            assertFalse(holder.view.performLongClick());
            assertSame(first, clicks.clicked);
            assertSame(first, clicks.longClicked);

            holder.view.setOnClickListener(view -> { throw new AssertionError("binding lost click ownership"); });
            holder.view.setOnLongClickListener(view -> { throw new AssertionError("binding lost long-click ownership"); });
            presenter.onBindViewHolder(holder, second);
            holder.view.performClick();
            assertTrue(holder.view.performLongClick());
            assertSame(second, clicks.clicked);
            assertSame(second, clicks.longClicked);

            presenter.onUnbindViewHolder(holder);
            holder.view.performClick();
            assertFalse(style.getType() + " dispatched recycled long click", holder.view.performLongClick());
            assertEquals(2, clicks.clickCount);
            assertEquals(2, clicks.longClickCount);

            presenter.onBindViewHolder(holder, third);
            holder.view.performClick();
            assertFalse(holder.view.performLongClick());
            assertSame(third, clicks.clicked);
            assertSame(third, clicks.longClicked);
            assertEquals(3, clicks.clickCount);
            assertEquals(3, clicks.longClickCount);
            presenter.onUnbindViewHolder(holder);
        }
    }

    private static Style[] styles() {
        return new Style[]{Style.list(), Style.get(0, 1, 1f), Style.rect()};
    }

    private static VodPresenter newPresenter(Style style, RecordingClicks clicks) {
        return new VodPresenter(clicks, style, new int[]{100, 100});
    }

    private static Presenter.ViewHolder createHolder(VodPresenter presenter) {
        var context = new ContextThemeWrapper(RuntimeEnvironment.getApplication(), R.style.Theme_App);
        var parent = new FrameLayout(context);
        Presenter.ViewHolder holder = presenter.onCreateViewHolder(parent);
        parent.addView(holder.view);
        return holder;
    }

    private static Vod vod(String id) {
        Vod item = new Vod();
        item.setId(id);
        item.setName(id);
        return item;
    }

    private static final class RecordingClicks implements VodPresenter.OnClickListener {
        Vod clicked;
        Vod longClicked;
        int clickCount;
        int longClickCount;

        @Override
        public void onItemClick(Vod item) {
            clicked = item;
            clickCount++;
        }

        @Override
        public boolean onLongClick(Vod item) {
            longClicked = item;
            longClickCount++;
            return "second".equals(item.getId());
        }
    }
}
