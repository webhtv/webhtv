package com.fongmi.android.tv.ui.custom;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import android.content.Context;
import android.view.View;
import android.widget.FrameLayout;

import androidx.leanback.widget.HorizontalGridView;
import androidx.recyclerview.widget.RecyclerView;

import com.fongmi.android.tv.R;
import com.fongmi.android.tv.bean.Episode;
import com.fongmi.android.tv.bean.Flag;
import com.fongmi.android.tv.ui.adapter.ArrayAdapter;
import com.fongmi.android.tv.ui.adapter.EpisodeAdapter;
import com.fongmi.android.tv.ui.adapter.FlagAdapter;

import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.annotation.Config;
import org.robolectric.shadows.ShadowLooper;

import java.util.List;
import java.util.concurrent.atomic.AtomicBoolean;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = 28)
public class RecyclerSafeTest {

    @Test
    public void runDefersWhileComputingLayoutAndExecutesAfter() {
        Context context = RuntimeEnvironment.getApplication();
        LayoutComputingRecyclerView rv = new LayoutComputingRecyclerView(context);
        AtomicBoolean ran = new AtomicBoolean(false);

        rv.setComputingLayout(true);
        RecyclerSafe.run(rv, () -> ran.set(true));
        assertFalse("Should defer while computing layout", ran.get());

        rv.setComputingLayout(false);
        ShadowLooper.shadowMainLooper().idle();
        assertTrue("Should execute once layout finishes", ran.get());
    }

    @Test
    public void flagAdapterToggleAndSetNextFocusDownDoNotCrashDuringLayout() {
        Context context = RuntimeEnvironment.getApplication();
        context.setTheme(androidx.appcompat.R.style.Theme_AppCompat);
        LayoutComputingGridView grid = new LayoutComputingGridView(context);
        FlagAdapter adapter = new FlagAdapter(item -> {});
        grid.setAdapter(adapter);

        Flag f1 = Flag.create("线路1", "第1集$http://a.mp4#第2集$http://b.mp4");
        Flag f2 = Flag.create("线路2", "第1集$http://c.mp4");
        adapter.addAll(List.of(f1, f2));
        adapter.setSelected(f1);

        grid.setComputingLayout(true);
        // Must not throw IllegalStateException during layout
        adapter.toggle(f1.getEpisodes().get(1));
        adapter.setNextFocusDown(R.id.quick);
        assertTrue(f1.getEpisodes().get(1).isSelected());

        grid.setComputingLayout(false);
    }

    @Test
    public void episodeAndArrayAdaptersFocusUpdateDoNotThrowDuringLayout() {
        Context context = RuntimeEnvironment.getApplication();
        context.setTheme(androidx.appcompat.R.style.Theme_AppCompat);
        LayoutComputingGridView episodeGrid = new LayoutComputingGridView(context);
        EpisodeAdapter episodeAdapter = new EpisodeAdapter(item -> {});
        episodeGrid.setAdapter(episodeAdapter);

        LayoutComputingGridView arrayGrid = new LayoutComputingGridView(context);
        ArrayAdapter arrayAdapter = new ArrayAdapter(new ArrayAdapter.OnClickListener() {
            @Override
            public void onRevSort() {
            }

            @Override
            public void onRevPlay(android.widget.TextView view) {
            }
        });
        arrayGrid.setAdapter(arrayAdapter);

        episodeGrid.setComputingLayout(true);
        arrayGrid.setComputingLayout(true);

        episodeAdapter.setNextFocusUp(R.id.flag);
        episodeAdapter.setNextFocusDown(R.id.quick);
        arrayAdapter.setNextFocus(R.id.flag, R.id.episode);

        // Mutations are safely deferred until layout ends
        episodeAdapter.addAll(List.of(Episode.create("1", "http://a")));
        assertEquals(0, episodeAdapter.getItemCount());

        episodeGrid.setComputingLayout(false);
        ShadowLooper.shadowMainLooper().idle();
        assertEquals(1, episodeAdapter.getItemCount());
    }

    private static class LayoutComputingRecyclerView extends RecyclerView {
        private boolean computing;

        LayoutComputingRecyclerView(Context context) {
            super(context);
            new FrameLayout(context).addView(this);
        }

        void setComputingLayout(boolean computing) {
            this.computing = computing;
        }

        @Override
        public boolean isComputingLayout() {
            return computing;
        }
    }

    private static class LayoutComputingGridView extends HorizontalGridView {
        private boolean computing;

        LayoutComputingGridView(Context context) {
            super(context);
            new FrameLayout(context).addView(this);
        }

        void setComputingLayout(boolean computing) {
            this.computing = computing;
        }

        @Override
        public boolean isComputingLayout() {
            return computing;
        }
    }
}
