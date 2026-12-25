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
import com.fongmi.android.tv.bean.Collect;
import com.fongmi.android.tv.bean.Episode;
import com.fongmi.android.tv.bean.Flag;
import com.fongmi.android.tv.bean.Vod;
import com.fongmi.android.tv.ui.adapter.ArrayAdapter;
import com.fongmi.android.tv.ui.adapter.CollectAdapter;
import com.fongmi.android.tv.ui.adapter.EpisodeAdapter;
import com.fongmi.android.tv.ui.adapter.FlagAdapter;
import com.fongmi.android.tv.ui.dialog.QuickSearchDialog;

import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.annotation.Config;
import org.robolectric.shadows.ShadowLooper;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;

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

    @Test
    public void initialDetailDuringLayoutPopulatesFlagsSelectsDefaultAndTriggersAutoPlay() {
        Context context = RuntimeEnvironment.getApplication();
        context.setTheme(androidx.appcompat.R.style.Theme_AppCompat);
        LayoutComputingGridView flagGrid = new LayoutComputingGridView(context);
        LayoutComputingGridView episodeGrid = new LayoutComputingGridView(context);
        LayoutComputingGridView arrayGrid = new LayoutComputingGridView(context);

        FlagAdapter flagAdapter = new FlagAdapter(item -> {});
        EpisodeAdapter episodeAdapter = new EpisodeAdapter(item -> {});
        ArrayAdapter arrayAdapter = new ArrayAdapter(new ArrayAdapter.OnClickListener() {
            @Override
            public void onRevSort() {
            }

            @Override
            public void onRevPlay(android.widget.TextView view) {
            }
        });
        flagGrid.setAdapter(flagAdapter);
        episodeGrid.setAdapter(episodeAdapter);
        arrayGrid.setAdapter(arrayAdapter);

        Flag f1 = Flag.create("线路1", "第1集$http://a.mp4#第2集$http://b.mp4");
        Flag f2 = Flag.create("线路2", "第1集$http://c.mp4");
        List<Flag> flags = List.of(f1, f2);

        flagGrid.setComputingLayout(true);
        episodeGrid.setComputingLayout(true);

        List<String> autoPlayed = new ArrayList<>();
        AtomicInteger resultTaskId = new AtomicInteger(1);
        int expectedId = resultTaskId.get();

        // Simulate VideoActivity.setDetail(Vod) arriving while flag/episode grids are computing layout
        RecyclerSafe.runAll(() -> {
            if (expectedId != resultTaskId.get()) return;
            flagAdapter.addAll(flags);
            if (flagAdapter.getItemCount() == 0) return;
            Flag initialFlag = flagAdapter.get(0);
            flagAdapter.setSelected(initialFlag);
            episodeAdapter.addAll(initialFlag.getEpisodes());
            arrayAdapter.addAll(List.of("1-2"));
            Episode firstEpisode = episodeAdapter.getActivated();
            flagAdapter.toggle(firstEpisode);
            autoPlayed.add(initialFlag.getFlag() + "|" + firstEpisode.getUrl());
        }, flagGrid, episodeGrid, arrayGrid);

        // Must be deferred cleanly without empty-list misfire while layout is computing
        assertEquals(0, flagAdapter.getItemCount());
        assertEquals(0, episodeAdapter.getItemCount());
        assertEquals(0, autoPlayed.size());

        // Only flagGrid finishes first -> episodeGrid still computing, so init stays deferred
        flagGrid.setComputingLayout(false);
        ShadowLooper.shadowMainLooper().idle();
        assertEquals(0, autoPlayed.size());

        // Now episodeGrid finishes -> full chain executes synchronously and starts auto-play
        episodeGrid.setComputingLayout(false);
        ShadowLooper.shadowMainLooper().idleFor(20, java.util.concurrent.TimeUnit.MILLISECONDS);

        assertEquals(2, flagAdapter.getItemCount());
        assertEquals("线路1", flagAdapter.getActivated().getFlag());
        assertEquals(2, episodeAdapter.getItemCount());
        assertTrue(episodeAdapter.getActivated().isSelected());
        assertEquals(1, autoPlayed.size());
        assertEquals("线路1|http://a.mp4", autoPlayed.get(0));

        // Verify stale deferred detail init is skipped if source switches before layout ends
        flagGrid.setComputingLayout(true);
        int staleId = resultTaskId.incrementAndGet();
        RecyclerSafe.runAll(() -> {
            if (staleId != resultTaskId.get()) return;
            autoPlayed.add("STALE");
        }, flagGrid, episodeGrid);
        resultTaskId.incrementAndGet(); // switched VOD before layout completes
        flagGrid.setComputingLayout(false);
        ShadowLooper.shadowMainLooper().idle();
        assertEquals("Stale deferred detail init must not fire after VOD switch", 1, autoPlayed.size());
    }

    @Test
    public void fifoOrderingPreventsSynchronousMutationFromCuttingAheadOfDeferredMutation() {
        Context context = RuntimeEnvironment.getApplication();
        context.setTheme(androidx.appcompat.R.style.Theme_AppCompat);
        LayoutComputingGridView grid = new LayoutComputingGridView(context);
        FlagAdapter adapter = new FlagAdapter(item -> {});
        grid.setAdapter(adapter);

        Flag oldFlag = Flag.create("OLD", "E1$http://old");
        Flag newFlag = Flag.create("NEW", "E1$http://new");

        // 1. While layout is computing, old mutation is deferred.
        grid.setComputingLayout(true);
        adapter.addAll(List.of(oldFlag));
        assertEquals(0, adapter.getItemCount());

        // 2. Layout finishes BEFORE the deferred runnable drains, and a new synchronous mutation arrives.
        grid.setComputingLayout(false);
        adapter.addAll(List.of(newFlag));

        // 3. Drain main looper -> FIFO guarantees OLD runs first and NEW runs last (final state MUST be NEW).
        ShadowLooper.shadowMainLooper().idle();
        assertEquals(1, adapter.getItemCount());
        assertEquals("NEW", adapter.get(0).getFlag());
    }

    @Test
    public void collectAdapterAddVodsPreservesAllTabResultsWhenClearAndAddAllWereDeferred() {
        Context context = RuntimeEnvironment.getApplication();
        context.setTheme(androidx.appcompat.R.style.Theme_AppCompat);
        LayoutComputingGridView collectGrid = new LayoutComputingGridView(context);
        CollectAdapter adapter = new CollectAdapter((pos, item) -> {});
        collectGrid.setAdapter(adapter);

        Vod vod = new Vod();
        vod.setId("v1");
        vod.setName("Movie 1");

        collectGrid.setComputingLayout(true);
        adapter.clear();
        adapter.add(Collect.all());
        adapter.add(List.of(vod));
        assertEquals(0, adapter.getItemCount());

        collectGrid.setComputingLayout(false);
        ShadowLooper.shadowMainLooper().idle();
        assertEquals(1, adapter.getItemCount());
        assertEquals("All-tab Collect must contain deferred Vod results", 1, adapter.get(0).getList().size());
        assertEquals("v1", adapter.get(0).getList().get(0).getId());
    }

    @Test
    public void collectAdapterSelectionStateUpdatesImmediatelyDuringLayout() {
        Context context = RuntimeEnvironment.getApplication();
        context.setTheme(androidx.appcompat.R.style.Theme_AppCompat);
        LayoutComputingGridView collectGrid = new LayoutComputingGridView(context);
        CollectAdapter adapter = new CollectAdapter((pos, item) -> {});
        collectGrid.setAdapter(adapter);
        adapter.add(Collect.all());
        adapter.add(Collect.all());
        collectGrid.setComputingLayout(true);

        adapter.setSelected(1);

        assertEquals(1, adapter.getPosition());
        assertTrue(adapter.getActivated().isSelected());
        assertFalse(adapter.get(0).isSelected());
        collectGrid.setComputingLayout(false);
        ShadowLooper.shadowMainLooper().idle();
    }

    @Test
    public void cachedFlagViewHolderAppliesLatestFocusDownWhenAttached() {
        Context context = RuntimeEnvironment.getApplication();
        context.setTheme(androidx.appcompat.R.style.Theme_AppCompat);
        LayoutComputingGridView grid = new LayoutComputingGridView(context);
        FlagAdapter adapter = new FlagAdapter(item -> {});
        grid.setAdapter(adapter);
        Flag flag = Flag.create("线路1", "第1集$http://a.mp4");
        adapter.add(flag);

        FlagAdapter.ViewHolder holder = adapter.onCreateViewHolder(grid, 0);
        adapter.onBindViewHolder(holder, 0);
        int newId = R.id.quick;
        adapter.setNextFocusDown(newId);
        adapter.onViewAttachedToWindow(holder);

        View text = holder.itemView.findViewById(R.id.text);
        assertEquals(newId, text.getNextFocusDownId());
    }

    @Test
    public void runAllBoundsRetriesAcrossAlternatingBusyViews() {
        Context context = RuntimeEnvironment.getApplication();
        LayoutComputingRecyclerView v1 = new LayoutComputingRecyclerView(context);
        LayoutComputingRecyclerView v2 = new LayoutComputingRecyclerView(context);
        AtomicBoolean ran = new AtomicBoolean(false);

        v1.setComputingLayout(true);
        v2.setComputingLayout(false);
        RecyclerSafe.runAll(() -> ran.set(true), v1, v2);

        // Alternate busy state across 25 frames -> attempt counter must never reset and must stop cleanly.
        for (int i = 0; i < 25; i++) {
            boolean firstBusy = (i % 2) == 0;
            v1.setComputingLayout(firstBusy);
            v2.setComputingLayout(!firstBusy);
            ShadowLooper.shadowMainLooper().idleFor(20, java.util.concurrent.TimeUnit.MILLISECONDS);
        }
        assertFalse("Action must not execute while one view is always computing layout", ran.get());
        // The action must remain queued through the backoff and execute once both views are idle.
        v1.setComputingLayout(false);
        v2.setComputingLayout(false);
        ShadowLooper.shadowMainLooper().idleFor(100, java.util.concurrent.TimeUnit.MILLISECONDS);
        assertTrue("Backoff must retain the runAll action", ran.get());
    }

    @Test
    public void runAllBarrierBlocksFollowingSingleViewActionUntilAllViewsIdle() {
        Context context = RuntimeEnvironment.getApplication();
        LayoutComputingRecyclerView v1 = new LayoutComputingRecyclerView(context);
        LayoutComputingRecyclerView v2 = new LayoutComputingRecyclerView(context);
        List<String> order = new ArrayList<>();

        v1.setComputingLayout(true);
        RecyclerSafe.runAll(() -> order.add("multi"), v1, v2);
        RecyclerSafe.run(v2, () -> order.add("single-v2"));
        assertTrue(order.isEmpty());

        v1.setComputingLayout(false);
        ShadowLooper.shadowMainLooper().idleFor(100, java.util.concurrent.TimeUnit.MILLISECONDS);
        assertEquals(Arrays.asList("multi", "single-v2"), order);
    }

    @Test
    public void singleViewActionSurvivesMoreThanMaxDeferredFrames() {
        Context context = RuntimeEnvironment.getApplication();
        LayoutComputingRecyclerView rv = new LayoutComputingRecyclerView(context);
        AtomicBoolean ran = new AtomicBoolean(false);

        rv.setComputingLayout(true);
        RecyclerSafe.run(rv, () -> ran.set(true));
        for (int i = 0; i < 20; i++) {
            ShadowLooper.shadowMainLooper().idleFor(20, java.util.concurrent.TimeUnit.MILLISECONDS);
        }
        assertFalse(ran.get());
        rv.setComputingLayout(false);
        ShadowLooper.shadowMainLooper().idleFor(100, java.util.concurrent.TimeUnit.MILLISECONDS);
        assertTrue("Deferred action must execute after low-frequency backoff", ran.get());
    }

    @Test
    public void quickSearchDialogPreservesPendingItemsBeforeInitView() {
        QuickSearchDialog dialog = QuickSearchDialog.create();
        Vod first = new Vod();
        first.setName("Early 1");
        Vod second = new Vod();
        second.setName("Early 2");

        dialog.items(Collections.singletonList(first));
        dialog.addAll(Collections.singletonList(second));

        assertEquals("Early search results arriving before initView must not be cleared", 2, dialog.getPendingCountForTest());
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
