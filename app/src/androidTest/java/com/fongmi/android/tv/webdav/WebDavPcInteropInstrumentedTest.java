package com.fongmi.android.tv.webdav;

import android.app.Instrumentation;
import android.content.Context;
import android.content.SharedPreferences;
import android.os.Bundle;
import android.os.Process;

import androidx.test.platform.app.InstrumentationRegistry;

import com.fongmi.android.tv.App;
import com.fongmi.android.tv.bean.Config;
import com.fongmi.android.tv.bean.History;
import com.fongmi.android.tv.bean.Keep;
import com.fongmi.android.tv.db.AppDatabase;
import com.fongmi.android.tv.playback.ViewingRecordSyncStore;
import com.github.catvod.Init;
import com.github.catvod.utils.Prefers;

import org.junit.Test;

import java.io.File;
import java.util.EnumSet;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.Assert.*;

/** Synthetic Room/Settings/manager acceptance, driven one step at a time by the host. */
public final class WebDavPcInteropInstrumentedTest {
    private static final String PREFIX = "com.silent.android.webhtv.c141";
    private static final String ENDPOINT = "http://127.0.0.1:39462/run/";
    private static final String SOURCE = "https://c141-shared.invalid/config.json";
    private static final String PC_SOURCE = "https://c141-pc.invalid/config.json";
    private static final String LIVE_SOURCE = "https://c141-live.invalid/config.m3u";
    private static final String PRIVATE_SOURCE = "file:///c141-private-config.json";
    private static final String SITE = "c141-site";
    private static final String PRIMARY = "primary", TOMB = "to-delete", UNMAPPED = "unmapped";
    private static final long BASE = 1700000000000L, DURATION = 120000L;
    private static final String OSD_PREF = "player_osd_media_badge_position";
    private static final String ACTIVE_PREF = "config_0";
    private static final String LOCAL_CID_PREF = "c141_fixture_cid";
    private static final String LIVE_KEY = "c141-live-channel";

    @Test public void step() throws Exception {
        Instrumentation instrumentation = InstrumentationRegistry.getInstrumentation();
        Bundle args = InstrumentationRegistry.getArguments();
        Context target = instrumentation.getTargetContext();
        String pkg = target.getPackageName();
        assertTrue("Refuse non-synthetic target", (PREFIX + "x").equals(pkg) || (PREFIX + "y").equals(pkg));
        requireContext(App.get(), pkg);
        requireContext(Init.context(), pkg);
        assertTrue("Synthetic target UID", target.getApplicationInfo().uid == Process.myUid());
        assertTrue("Only the fixed loopback collection is allowed", ENDPOINT.equals(args.getString("endpoint")));
        boolean x = (PREFIX + "x").equals(pkg);
        String phase = args.getString("op", "");
        File settings = new File(target.getNoBackupFilesDir(), "webdav-settings.enc");
        AppDatabase db = AppDatabase.get();
        if ("seed".equals(phase)) {
            assertFalse("Refuse existing WebDAV settings", settings.exists()
                    || new File(settings.getPath() + ".bak").exists() || new File(settings.getPath() + ".new").exists());
            assertTrue("Refuse non-empty synthetic Room", db.getConfigDao().findAll().isEmpty()
                    && db.getHistoryDao().findAll().isEmpty() && Keep.getVod().isEmpty() && Keep.getLive().isEmpty());
            seed(db, x);
        }
        assertTrue("Stored PC-only settings must be present", settings.isFile());
        assertOptions();
        Config shared = db.getConfigDao().find(SOURCE, 0);
        assertNotNull("Shared local config", shared);
        int cid = shared.getId();
        assertEquals("Shared config must retain its original local cid",
                Prefers.getPrefers().getInt(LOCAL_CID_PREF, -1), cid);
        String meta = " op=" + phase + " actor=" + (x ? "X" : "Y") + " uid=" + Process.myUid() + " cid=" + cid;
        long progress;
        String episode;
        boolean hasTomb = true;
        boolean pcCandidate = true;
        switch (phase) {
            case "seed":
                pcCandidate = false;
                progress = x ? 11000 : -1;
                episode = "Android resume";
                hasTomb = x;
                break;
            case "publish":
                assertTrue("Publish must be Android X", x);
                assertTrue("Initial Android export", sync(instrumentation, meta).uploaded > 0);
                progress = 11000;
                episode = "Android resume";
                pcCandidate = false;
                break;
            case "pull":
                assertTrue("First mapped download belongs to X", x);
                assertTrue("X applied the PC update", sync(instrumentation, meta).downloaded > 0);
                progress = 31000;
                episode = "PC resume";
                break;
            case "unmapped":
                assertFalse("Unmapped phase belongs to Y", x);
                assertTrue("Y imported PC history for its shared config", sync(instrumentation, meta).downloaded > 0);
                progress = 31000;
                episode = "PC resume";
                hasTomb = true;
                break;
            case "map":
                assertFalse("Mapped phase belongs to Y", x);
                putHistory(cid, PRIMARY, "C141 Primary", 9000, BASE - 1000, false);
                putHistory(cid, TOMB, "C141 To Delete", 8000, BASE - 1000, false);
                sync(instrumentation, meta);
                progress = 31000;
                episode = "PC resume";
                break;
            case "edit":
                History local = history(cid, PRIMARY);
                assertPlayback(local, cid, PRIMARY, 31000, "PC resume", x);
                progress = x ? 52000 : 73000;
                episode = x ? "X race" : "Y race";
                local.setPosition(progress);
                local.setVodRemarks(episode);
                local.setCreateTime(BASE + (x ? 2000L : 3000L));
                db.getHistoryDao().insertOrUpdate(local);
                break;
            case "race":
                WebDavPcRunResult race = sync(instrumentation, meta);
                if (x) assertTrue("X must observe a concurrent ETag rejection", race.conflicts > 0);
                else assertTrue("Y must actually change the remote document", race.uploaded > 0);
                progress = 73000;
                episode = "Y race";
                break;
            case "tombstone":
                assertNotNull("Exact deletion requires a pre-existing bound Room row", history(cid, TOMB));
                assertTrue("Incoming exact PC deletion applied", sync(instrumentation, meta).deleted > 0);
                progress = 73000;
                episode = "Y race";
                hasTomb = false;
                break;
            case "idle":
                assertEquals("No Android PC upload on idle", 0, sync(instrumentation, meta).uploaded);
                progress = 73000;
                episode = "Y race";
                hasTomb = false;
                break;
            default:
                throw new AssertionError("Unknown C141 operation");
        }
        assertLocals(db, cid, x);
        if (progress < 0) assertNull("Missing playable identity must not create a History row", history(cid, PRIMARY));
        else if ("unmapped".equals(phase)) {
            History imported = history(cid, PRIMARY);
            assertNotNull("Imported PC history row must exist", imported);
            assertEquals("Imported PC history never stores digest as episodeUrl", "", imported.getEpisodeUrl());
            assertEquals("History progress in ms", progress, imported.getPosition());
            assertEquals("Updated episode label", episode, imported.getVodRemarks());
        } else assertPlayback(history(cid, PRIMARY), cid, PRIMARY, progress, episode, x);
        if (hasTomb && "unmapped".equals(phase)) {
            History importedTomb = history(cid, TOMB);
            assertNotNull("Imported PC tomb history row must exist", importedTomb);
            assertEquals("Imported PC history never stores digest as episodeUrl", "", importedTomb.getEpisodeUrl());
            assertEquals("History progress in ms", 12000L, importedTomb.getPosition());
        } else if (hasTomb) assertPlayback(history(cid, TOMB), cid, TOMB, 12000, "Android resume", x);
        else assertNull("Exact tombstone or missing identity", history(cid, TOMB));
        assertEquals("No extra or guessed history in Room", (progress >= 0 ? 1 : 0) + (hasTomb ? 1 : 0),
                db.getHistoryDao().findAll().size());
        Config candidate = db.getConfigDao().find(PC_SOURCE, 0);
        if (pcCandidate) {
            assertNotNull("PC subscription materializes as a candidate in Room", candidate);
            assertNull("PC-only history must not be invented", history(candidate.getId(), UNMAPPED));
            assertTrue("PC candidate is empty-cache and inactive", "PC candidate".equals(candidate.getName())
                    && (candidate.getJson() == null || candidate.getJson().isEmpty())
                    && !PC_SOURCE.equals(Prefers.getString(ACTIVE_PREF)));
        } else assertNull("PC candidate not written yet", candidate);
        assertEquals("PC-only sync must not mark Android-v3 success", 0L, WebDavSettings.lastSuccess());
        report(instrumentation, "ROOM" + meta + " primaryMs=" + progress + " tombRow=" + hasTomb
                + " pcCandidate=" + pcCandidate + " vodFavorites=" + Keep.getVod().size()
                + " liveFavorites=" + Keep.getLive().size() + " localsPreserved=true v3LastSuccess=0");
    }

    private static void requireContext(Context context, String pkg) {
        assertTrue("App storage differs from the synthetic package/UID", context != null
                && pkg.equals(context.getPackageName()) && context.getApplicationInfo().uid == Process.myUid());
    }

    private static void seed(AppDatabase db, boolean x) throws Exception {
        if (!x) Config.create(2, "file:///c141-id-offset", "Y local id offset");
        Config shared = Config.create(0, SOURCE, "Android shared");
        shared.setTime(BASE);
        shared.setJson(localCache(x));
        shared.setHome(x ? "x-local-home" : "y-local-home");
        shared.setParse(x ? "x-local-parse" : "y-local-parse");
        shared.save();
        Config.create(0, PRIVATE_SOURCE, "Local-only subscription");
        Config live = Config.create(1, LIVE_SOURCE, "Local-only live source");
        SharedPreferences prefs = Prefers.getPrefers();
        assertTrue("Persist synthetic local preferences", prefs.edit().putString(ACTIVE_PREF, SOURCE)
                .putInt(LOCAL_CID_PREF, shared.getId()).putBoolean("incognito", false)
                .putInt(OSD_PREF, x ? 1 : 2).commit());
        ViewingRecordSyncStore.setEnabled(true);
        if (x) {
            putHistory(shared.getId(), PRIMARY, "C141 Primary", 11000, BASE, true);
            putHistory(shared.getId(), TOMB, "C141 To Delete", 12000, BASE, true);
            putKeep(shared.getId(), key(PRIMARY), "C141 Primary", 0);
            putKeep(live.getId(), LIVE_KEY, "C141 Local Live", 1);
        }
        WebDavSettings.save(new WebDavSettings.Options(ENDPOINT, "", "", "", true, false, false,
                EnumSet.noneOf(WebDavModule.class), true, true, true, true));
        assertNotNull("Room physical database", db.getOpenHelper().getWritableDatabase().getPath());
    }

    private static void assertOptions() {
        WebDavSettings.Options o = WebDavSettings.get();
        assertTrue("Use the persisted PC-only plaintext/anonymous/manual switches", ENDPOINT.equals(o.url)
                && o.anonymous && !o.encrypted && !o.automatic && o.modules.isEmpty()
                && o.pcSharing && o.pcHistory && o.pcSubscriptions && o.pcFavorites
                && o.username.isEmpty() && o.password.isEmpty() && o.passphrase.isEmpty()
                && ViewingRecordSyncStore.isEnabled());
    }

    private static String localCache(boolean x) {
        return x ? "{\"local_fixture\":\"x\"}" : "{\"local_fixture\":\"y\"}";
    }

    private static void assertLocals(AppDatabase db, int cid, boolean x) {
        Config active = db.getConfigDao().findById(cid);
        assertTrue("Preserve the active local configuration and private cache/preferences", SOURCE.equals(active.getUrl())
                && SOURCE.equals(Prefers.getString(ACTIVE_PREF)) && localCache(x).equals(active.getJson())
                && (x ? "x-local-home" : "y-local-home").equals(active.getHome())
                && (x ? "x-local-parse" : "y-local-parse").equals(active.getParse())
                && Prefers.getPrefers().getInt(OSD_PREF, -1) == (x ? 1 : 2));
        assertNotNull("Nonportable local subscription retained", db.getConfigDao().find(PRIVATE_SOURCE, 0));
        if (x) {
            Keep fav = Keep.find(cid, key(PRIMARY));
            assertTrue("Original Android VOD favorite retained", fav != null && fav.getType() == 0
                    && "C141 Primary".equals(fav.getVodName()));
            assertEquals("Original local-only live favorite retained", 1, Keep.getLive().size());
            assertTrue("Original live favorite identity", LIVE_KEY.equals(Keep.getLive().get(0).getKey()));
        }
    }

    private static String key(String vod) { return SITE + AppDatabase.SYMBOL + vod; }

    private static String playbackUrl(String vod) {
        return "https://c141-media.invalid/" + vod + "?token=C141_FAKE_ANDROID_TOKEN";
    }

    private static void putHistory(int cid, String vod, String title, long position, long at, boolean x) {
        History h = new History();
        h.setKey(key(vod));
        h.setCid(cid);
        h.setVodName(title);
        h.setVodFlag("line");
        h.setVodRemarks("Android resume");
        h.setEpisodeUrl(playbackUrl(vod));
        h.setPosition(position);
        h.setDuration(DURATION);
        h.setCreateTime(at);
        h.setPlayer(x ? 1 : 2);
        h.setSpeed(x ? 1.25f : 1.75f);
        h.setSpeedOverride(true);
        h.setScale(x ? 1 : 2);
        AppDatabase.get().getHistoryDao().insertOrUpdate(h);
    }

    private static void putKeep(int cid, String key, String name, int type) {
        Keep k = new Keep();
        k.setKey(key);
        k.setType(type);
        k.setSiteName(SITE);
        k.setVodName(name);
        k.setCreateTime(BASE);
        k.save(cid);
    }

    private static History history(int cid, String vod) { return History.find(cid, key(vod)); }

    private static void assertPlayback(History h, int cid, String vod, long position, String episode, boolean x) {
        assertNotNull("Bound local History row is missing", h);
        assertTrue("Never replace local episode URL/cid or playback preferences", h.getCid() == cid
                && key(vod).equals(h.getKey()) && playbackUrl(vod).equals(h.getEpisodeUrl())
                && h.getPlayer() == (x ? 1 : 2) && Float.compare(h.getSpeed(), x ? 1.25f : 1.75f) == 0
                && h.getScale() == (x ? 1 : 2) && h.getSpeedOverride());
        assertEquals("History progress in ms", position, h.getPosition());
        assertEquals("History duration in ms", DURATION, h.getDuration());
        assertEquals("Updated episode label", episode, h.getVodRemarks());
    }

    private static WebDavPcRunResult sync(Instrumentation instrumentation, String meta) throws Exception {
        WebDavSyncManager manager = WebDavSyncManager.get();
        CountDownLatch done = new CountDownLatch(1);
        AtomicReference<WebDavRunResult> result = new AtomicReference<>();
        manager.onForeground();
        try {
            manager.sync(run -> { result.set(run); done.countDown(); });
            assertTrue("Real WebDAV manager did not call back", done.await(75, TimeUnit.SECONDS));
            WebDavRunResult run = result.get();
            assertNotNull("Missing real manager callback", run);
            assertFalse("Android v3 branch must not run", run.androidSyncRan);
            assertNotNull("PC result missing from real manager callback", run.pc);
            WebDavPcRunResult pc = run.pc;
            String code = pc.diagnostic;
            report(instrumentation, "CALLBACK" + meta + " success=" + pc.success + " up=" + pc.uploaded
                    + " down=" + pc.downloaded + " deleted=" + pc.deleted + " skipped=" + pc.skipped
                    + " conflicts=" + pc.conflicts + " v3Ran=false code="
                    + (code != null && code.matches("[a-z0-9_]{1,80}") ? code : "none"));
            assertTrue("PC-only manager callback failed", pc.success && run.success);
            return pc;
        } finally {
            manager.onBackground();
        }
    }

    private static void report(Instrumentation instrumentation, String message) {
        Bundle status = new Bundle();
        status.putString("stream", "\nC141 " + message + "\n");
        instrumentation.sendStatus(0, status);
    }
}
