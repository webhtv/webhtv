package com.fongmi.android.tv.webdav;

import android.system.ErrnoException;
import android.system.Os;
import android.system.OsConstants;
import android.system.StructStat;

import androidx.sqlite.db.SupportSQLiteDatabase;

import com.fongmi.android.tv.App;
import com.fongmi.android.tv.bean.Keep;
import com.fongmi.android.tv.db.AppDatabase;
import com.github.catvod.Init;
import com.google.gson.JsonObject;
import org.junit.After;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;
import org.robolectric.annotation.Implementation;
import org.robolectric.annotation.Implements;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.File;
import java.io.IOException;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.EnumSet;
import java.util.Map;
import java.util.UUID;

import static com.fongmi.android.tv.webdav.WebDavPcFavoriteRemovals.read;
import static org.junit.Assert.*;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = 28, application = WebDavPcIntentTest.TestApp.class, shadows = WebDavPcIntentTest.HostFileStat.class)
public class WebDavPcIntentTest {
    public static class TestApp extends App {
        @Override public void onCreate() { Init.set(this); }
    }

    @Implements(Os.class)
    public static class HostFileStat {
        @Implementation protected static StructStat stat(String path) throws ErrnoException {
            try {
                Map<String, Object> stat = Files.readAttributes(Path.of(path), "unix:dev,ino,mode,size");
                return new StructStat((long) stat.get("dev"), (long) stat.get("ino"), (int) stat.get("mode"),
                        1, 0, 0, 0, (long) stat.get("size"), 0, 0, 0, 0, 0);
            } catch (IOException e) { throw new ErrnoException("stat", OsConstants.ENOENT, e); }
        }
    }

    private static final String SOURCE = "fixture-source";
    private static final String SITE = "site";
    private static final String VOD = "item";
    private static final String KEY = "dm9k:c2l0ZQ==:aXRlbQ==";

    @Test public void instanceDeletePublishesBoundIntentAfterSuccessfulCommit() throws Exception {
        options(true, true, false, false, "https://dav.example.test/", "fixture", "pc-epoch");
        Keep row = favorite(config(SOURCE, "https://source.example.test/"), VOD);
        String generation = new WebDavDataAndroidStore().generation();
        assertFalse(generation.isEmpty());
        long before = System.currentTimeMillis();
        assertSame(row, row.delete());
        long after = System.currentTimeMillis();
        assertNull(Keep.find(row.getCid(), row.getKey()));

        Map<String, WebDavPcFavoriteRemovals.Removal> removals = read();
        assertEquals(1, removals.size());
        WebDavPcFavoriteRemovals.Removal event = removals.get(KEY);
        assertNotNull(event);
        assertEquals(generation, event.generation());
        assertEquals(SOURCE, event.sourceId());
        assertEquals(row.getKey(), event.localKey());
        assertEquals(row.getCreateTime(), event.createTime());
        assertTrue(event.deletedAt() >= before && event.deletedAt() <= after);
        assertThrows(UnsupportedOperationException.class, removals::clear);

        row.delete();
        new WebDavDataAndroidStore().transaction(() -> assertEquals(removals, read()));
        reopenDatabase(false);
        assertEquals(removals, read());
    }

    @Test public void missingOriginalTimestampStillDeletesLocallyWithoutEvidence() throws Exception {
        enable();
        int cid = config(SOURCE, "https://source.example.test/");
        Keep row = favorite(cid, VOD);
        row.setCreateTime(0L);
        row.save();
        assertSame(row, row.delete());
        assertNull(Keep.find(cid, row.getKey()));
        assertTrue(read().isEmpty());
    }

    @Test public void disabledModesAndColdCacheUseOriginalDeleteWithoutTouchingJournal() throws Exception {
        int cid = config(SOURCE, "https://source.example.test/");
        for (int variant = 0; variant < 5; variant++) {
            if (variant == 0) {
                Field cached = WebDavSettings.class.getDeclaredField("cached");
                cached.setAccessible(true);
                cached.set(null, null);
            } else {
                options(variant != 1, variant != 2, variant == 3, variant == 4,
                        "https://dav.example.test/", "fixture", "pc-epoch-" + variant);
            }
            Keep row = favorite(cid, VOD);
            assertSame(row, row.delete());
            assertNull(Keep.find(cid, row.getKey()));
            assertTrue(read().isEmpty());
            assertFalse(journal().exists());
        }
    }

    @Test public void optionAndPrivacyEpochsPreventSharingOldDeletes() throws Exception {
        enable();
        favorite(config(SOURCE, "https://source.example.test/"), VOD).delete();
        assertTrue(read().containsKey(KEY));
        com.fongmi.android.tv.setting.Setting.putIncognito(true);
        assertTrue(read().isEmpty());
        options(true, true, false, false, "https://dav.example.test/", "fixture", "post-privacy");
        assertTrue(read().isEmpty());
        options(true, true, false, false, "https://newdav.example.test/", "different-fixture", "post-switch");
        assertTrue(read().isEmpty());
    }

    @Test public void legacyRestoreAndDatabaseReplacementInvalidateIntents() throws Exception {
        enable();
        int cid = config(SOURCE, "https://source.example.test/");
        favorite(cid, VOD).delete();
        String old = read().get(KEY).generation();
        WebDavDataGeneration.duringLegacyRestore(Keep::deleteAll);
        assertNotEquals(old, new WebDavDataAndroidStore().generation());
        assertTrue(read().isEmpty());

        favorite(cid, VOD).delete();
        old = read().get(KEY).generation();
        reopenDatabase(true);
        assertNotEquals(old, new WebDavDataAndroidStore().generation());
        assertTrue(read().isEmpty());
    }

    @Test public void ambiguousOrReplacedSourceCannotAuthorizeADeletion() throws Exception {
        enable();
        int cid = config(SOURCE, "https://source.example.test/");
        int duplicate = config("different-source", "https://source.example.test");
        Keep row = favorite(cid, VOD);
        row.delete();
        assertNull(Keep.find(cid, row.getKey()));
        assertTrue(read().isEmpty());
        sql().execSQL("DELETE FROM Config WHERE id = ?", new Object[]{duplicate});

        favorite(cid, VOD).delete();
        assertTrue(read().containsKey(KEY));
        sql().execSQL("UPDATE Config SET syncIdentity = ? WHERE id = ?", new Object[]{"new-source", cid});
        assertTrue(read().isEmpty());
        sql().execSQL("UPDATE Config SET syncIdentity = ? WHERE id = ?", new Object[]{SOURCE, cid});
        assertTrue(read().isEmpty());
    }

    @Test public void staleFailedBulkAndRekeyDeletesCannotProduceIntents() throws Exception {
        enable();
        int cid = config(SOURCE, "https://source.example.test/");
        Keep stale = favorite(cid, VOD);
        Keep replacement = favorite(cid, VOD);
        replacement.setCreateTime(stale.getCreateTime() + 1);
        replacement.save();
        stale.delete();
        assertEquals(replacement.getCreateTime(), Keep.find(cid, stale.getKey()).getCreateTime());
        assertTrue(read().isEmpty());

        sql().execSQL("CREATE TRIGGER cancel_intent_test BEFORE DELETE ON Keep BEGIN SELECT RAISE(IGNORE); END");
        replacement.delete();
        assertNotNull(Keep.find(cid, replacement.getKey()));
        assertTrue(read().isEmpty());
        sql().execSQL("DROP TRIGGER cancel_intent_test");

        Keep.delete(cid);
        assertNull(Keep.find(cid, replacement.getKey()));
        Keep row = favorite(cid, VOD);
        row.deleteForRekey();
        assertNull(Keep.find(cid, row.getKey()));
        Keep.deleteAll();
        assertTrue(read().isEmpty());
        assertFalse(journal().exists());
    }

    @Test public void newerLocalFavoriteRetiresPendingIntentEvenIfLaterBulkRemoved() throws Exception {
        enable();
        int cid = config(SOURCE, "https://source.example.test/");
        favorite(cid, VOD).delete();
        long deletedAt = read().get(KEY).deletedAt();
        int otherCid = config("other-fixture", "https://second.example.test/");
        Keep added = favorite(otherCid, VOD);
        added.setCreateTime(deletedAt + 1);
        added.save();
        assertTrue(read().isEmpty());
        Keep.deleteAll();
        assertTrue(read().isEmpty());
    }

    @Test public void unavailablePrivateJournalDoesNotInterruptLocalDelete() throws Exception {
        enable();
        assertTrue(journal().mkdir());
        assertTrue(new File(journal(), "blocks-atomic-replace").createNewFile());
        Keep row = favorite(config(SOURCE, "https://source.example.test/"), VOD);
        assertSame(row, row.delete());
        assertNull(Keep.find(row.getCid(), row.getKey()));
        assertTrue(read().isEmpty());
    }

    @Test public void journalCapsSizeAndKeepsMostRecentEvents() throws Exception {
        enable();
        int cid = config(SOURCE, "https://source.example.test/");
        for (int i = 0; i < 130; i++) favorite(cid, VOD + i).delete();
        Map<String, WebDavPcFavoriteRemovals.Removal> events = read();
        assertEquals(128, events.size());
        assertFalse(events.containsKey(WebDavPcSyncCodec.favoriteKey("vod", SITE, VOD + 1)));
        assertTrue(events.containsKey(WebDavPcSyncCodec.favoriteKey("vod", SITE, VOD + 129)));
        assertTrue(journal().length() > 0 && journal().length() <= 256 * 1024);
    }

    private static File journal() {
        return new File(App.get().getNoBackupFilesDir(), "webdav-pc-favorite-removals-v1.bin");
    }

    private static SupportSQLiteDatabase sql() {
        return AppDatabase.get().getOpenHelper().getWritableDatabase();
    }

    private static void reopenDatabase(boolean replace) throws Exception {
        resetDatabase();
        if (replace) {
            File path = App.get().getDatabasePath(AppDatabase.NAME);
            Files.move(path.toPath(), new File(path.getParentFile(), "previous-tv").toPath());
        }
    }

    @After public void closeDatabase() throws Exception { resetDatabase(); }

    private static void resetDatabase() throws Exception {
        Field instance = AppDatabase.class.getDeclaredField("instance");
        instance.setAccessible(true);
        AppDatabase database = (AppDatabase) instance.get(null);
        if (database != null) database.close();
        instance.set(null, null);
    }

    private static void enable() throws Exception {
        options(true, true, false, false, "https://dav.example.test/", "fixture", "pc-epoch");
    }

    private static int config(String source, String url) {
        WebDavDataAndroidStore store = new WebDavDataAndroidStore();
        JsonObject config = new JsonObject();
        config.addProperty("type", 0);
        config.addProperty("time", 0L);
        config.addProperty("url", url);
        config.addProperty("syncIdentity", source);
        config.addProperty("home", SITE);
        store.put("Config", config, null);
        return store.rows("Config").stream().filter(row -> url.equals(row.get("url").getAsString()))
                .findFirst().orElseThrow().get("id").getAsInt();
    }

    private static Keep favorite(int cid, String vod) {
        Keep row = new Keep();
        row.setCid(cid);
        row.setKey(SITE + AppDatabase.SYMBOL + vod + AppDatabase.SYMBOL + cid);
        row.setVodName("Fixture");
        row.setCreateTime(System.currentTimeMillis() - 1000);
        row.save();
        return row;
    }

    private static void options(boolean sharing, boolean favorites, boolean encrypted, boolean incognito,
                                String url, String account, String epoch) throws Exception {
        com.fongmi.android.tv.setting.Setting.putIncognito(incognito);
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        try (DataOutputStream output = new DataOutputStream(bytes)) {
            output.writeInt(3);
            output.writeUTF(UUID.randomUUID().toString());
            output.writeUTF(UUID.randomUUID().toString());
            output.writeBoolean(true);
            output.writeBoolean(incognito);
            output.writeLong(0);
            WebDavSettings.writeOptions(output, new WebDavSettings.Options(url, account, "", "", false,
                    false, encrypted, EnumSet.of(WebDavModule.KEEP)));
            output.writeBoolean(sharing);
            output.writeBoolean(false);
            output.writeBoolean(false);
            output.writeBoolean(favorites);
            output.writeUTF(epoch);
        }
        Method restore = WebDavSettings.class.getDeclaredMethod("restore", DataInputStream.class);
        restore.setAccessible(true);
        restore.invoke(null, new DataInputStream(new ByteArrayInputStream(bytes.toByteArray())));
    }
}
