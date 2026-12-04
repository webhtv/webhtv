package com.fongmi.android.tv.following;

import android.app.Activity;
import android.content.Intent;

import androidx.room.Room;

import com.fongmi.android.tv.App;
import com.fongmi.android.tv.bean.History;
import com.fongmi.android.tv.db.AppDatabase;
import com.fongmi.android.tv.playback.HistoryResumePayload;
import com.fongmi.android.tv.playback.TmdbSeasonProgressStore;
import com.fongmi.android.tv.playback.origin.OriginHistoryPlayback;
import com.fongmi.android.tv.setting.Setting;
import com.fongmi.android.tv.ui.activity.VideoActivity;
import com.github.catvod.Init;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.shadow.api.Shadow;
import org.robolectric.shadows.ShadowActivity;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.annotation.Config;
import org.robolectric.annotation.ConscryptMode;
import org.robolectric.util.ReflectionHelpers;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;

@RunWith(RobolectricTestRunner.class)
@ConscryptMode(ConscryptMode.Mode.OFF)
@Config(sdk = 28, application = FollowingContinueHistoryTest.TestApp.class)
public class FollowingContinueHistoryTest {
    public static class TestApp extends App {
        @Override
        public void onCreate() {
            Init.set(this);
        }
    }

    private AppDatabase database;

    @Before
    public void setUp() {
        database = Room.inMemoryDatabaseBuilder(RuntimeEnvironment.getApplication(), AppDatabase.class)
                .allowMainThreadQueries().build();
        ReflectionHelpers.setStaticField(AppDatabase.class, "instance", database);
    }

    @After
    public void tearDown() {
        database.close();
        ReflectionHelpers.setStaticField(AppDatabase.class, "instance", null);
    }

    @Test
    public void continueUsesSeasonSnapshotOwnerInsteadOfOlderPreferredSource() {
        History preferred = history("source-a", "vod-a", 1, 3, 100);
        History latest = history("source-b", "vod-b", 1, 8, 200);
        insert(preferred, latest);
        TmdbSeasonProgressStore.write(latest);

        History selected = FollowingStore.historyFor(following(1), source("source-a", "vod-a"));

        assertNotNull(selected);
        assertEquals("source-b@@@vod-b@@@7", selected.getKey());
        History restored = HistoryResumePayload.restore(7, HistoryResumePayload.encode(selected));
        assertNotNull("selected history must survive the player's real restore check", restored);
        assertEquals(8, restored.getTmdbEpisodeNumber());
        assertEquals(8_000, restored.getPosition());
    }

    @Test
    public void continueRestoresTrackedSeasonWhenRouteHistoryHasAdvancedToAnotherSeason() {
        History oldSeason = history("source-a", "vod-a", 1, 8, 100);
        TmdbSeasonProgressStore.write(oldSeason);
        insert(history("source-a", "vod-a", 2, 2, 200));

        History selected = FollowingStore.historyFor(following(1), source("source-a", "vod-a"));

        assertNotNull(selected);
        assertEquals(1, selected.getTmdbSeasonNumber());
        assertEquals(8, selected.getTmdbEpisodeNumber());
        assertEquals(8_000, selected.getPosition());
        assertNotNull(HistoryResumePayload.restore(7, HistoryResumePayload.encode(selected)));
        assertEquals(2, History.find(7, "source-a@@@vod-a@@@7").getTmdbSeasonNumber());
    }

    @Test
    public void sourceOnlyHistoryLookupIncludesConfigSuffix() {
        History history = history("source-a", "vod-a", 0, 0, 100);
        history.setTmdbId(0);
        insert(history);
        Following item = following(0);
        item.tmdbId = 0;

        History selected = FollowingStore.historyFor(item, source("source-a", "vod-a"));

        assertNotNull(selected);
        assertEquals("source-a@@@vod-a@@@7", selected.getKey());
    }

    @Test
    public void legacyLowercaseFollowingCanRecoverOriginalHistoryIdentifiers() {
        History history = history("CSP_Source", "AbC123", 0, 0, 100);
        history.setTmdbId(0);
        insert(history);
        Following item = following(0);
        item.tmdbId = 0;

        History selected = FollowingStore.historyFor(item, source("csp_source", "abc123"));

        assertNotNull(selected);
        assertEquals("CSP_Source@@@AbC123@@@7", selected.getKey());
        assertEquals("CSP_Source", selected.getSiteKey());
        assertEquals("AbC123", selected.getVodId());
    }

    @Test
    public void followStoresOpaquePlaybackIdentifiersWithoutChangingStableIdentity() {
        History history = history("CSP_Source", "AbC123", 1, 8, 100);

        Following item = FollowingPlaybackBridge.build(history, 1);
        FollowingSource source = FollowingPlaybackBridge.source(item, history);

        assertEquals("tmdb:tv:88:s1", item.identityKey);
        assertEquals("csp_source", item.siteKey);
        assertEquals("abc123", item.vodId);
        assertEquals("CSP_Source", source.siteKey);
        assertEquals("AbC123", source.vodId);
    }

    @Test
    public void legacyHistoryWithoutSeasonSnapshotStillContinues() {
        insert(history("source-a", "vod-a", 1, 4, 100));

        History selected = FollowingStore.historyFor(following(1), source("source-a", "vod-a"));

        assertNotNull(selected);
        assertEquals(4, selected.getTmdbEpisodeNumber());
        assertNotNull(HistoryResumePayload.restore(7, HistoryResumePayload.encode(selected)));
    }

    @Test
    public void deletedBackingHistoryIsNotRecreatedFromSeasonSnapshot() {
        TmdbSeasonProgressStore.write(history("source-a", "vod-a", 1, 8, 100));

        assertNull(FollowingStore.historyFor(following(1), source("source-a", "vod-a")));
    }

    @Test
    public void normalizedLegacyLookupDoesNotGuessBetweenCaseSensitiveVodIds() {
        History first = history("CSP_Source", "AbC123", 0, 0, 100);
        History second = history("CSP_Source", "ABC123", 0, 0, 200);
        first.setTmdbId(0);
        second.setTmdbId(0);
        insert(first, second);
        Following item = following(0);
        item.tmdbId = 0;

        assertNull(FollowingStore.historyFor(item, source("csp_source", "abc123")));
    }

    @Test
    public void trackedSeasonDoesNotResumeAnotherSeasonWithoutItsSnapshot() {
        insert(history("source-a", "vod-a", 2, 2, 200));

        assertNull(FollowingStore.historyFor(following(1), source("source-a", "vod-a")));
    }

    @Test
    public void followingHistoryFromAnotherConfigUsesExistingOriginRoute() {
        com.fongmi.android.tv.bean.Config origin = com.fongmi.android.tv.bean.Config.create(0);
        origin.setId(7);
        origin.setUrl("https://following-fixture.invalid/config.json");
        database.getConfigDao().insertOrUpdate(origin);
        Setting.putGlobalHistoryMode(Setting.GLOBAL_HISTORY_AUTO);
        Setting.putDetailOpenMode(Setting.DETAIL_OPEN_DIRECT);
        Activity activity = Robolectric.buildActivity(Activity.class).create().get();
        try {
            VideoActivity.startFromFollowingHistory(activity, history("CSP_Source", "AbC123", 1, 8, 100));

            ShadowActivity shadow = Shadow.extract(activity);
            Intent launched = shadow.getNextStartedActivity();
            assertNotNull(launched);
            assertEquals(7, launched.getIntExtra(OriginHistoryPlayback.EXTRA_CID, -1));
            assertEquals("CSP_Source@@@AbC123@@@7", launched.getStringExtra(OriginHistoryPlayback.EXTRA_KEY));
        } finally {
            activity.finish();
        }
    }

    private void insert(History... histories) {
        for (History history : histories) database.getHistoryDao().insertOrUpdate(history);
    }

    private static Following following(int season) {
        Following item = new Following();
        item.cid = 7;
        item.mediaType = "tv";
        item.tmdbId = 88;
        item.trackedSeason = season;
        item.siteKey = "source-a";
        item.vodId = "vod-a";
        return item;
    }

    private static FollowingSource source(String siteKey, String vodId) {
        FollowingSource source = new FollowingSource();
        source.cid = 7;
        source.siteKey = siteKey;
        source.vodId = vodId;
        return source;
    }

    private static History history(String siteKey, String vodId, int season, int episode, long updatedAt) {
        History history = new History();
        history.setCid(7);
        history.setKey(siteKey + "@@@" + vodId + "@@@7");
        history.setMediaType("tv");
        history.setTmdbId(88);
        history.setTmdbEpisodePosition(season, episode);
        history.setPosition(episode * 1_000L);
        history.setDuration(24_000);
        history.setCreateTime(updatedAt);
        return history;
    }
}
