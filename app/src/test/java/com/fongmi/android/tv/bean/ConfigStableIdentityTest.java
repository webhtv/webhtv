package com.fongmi.android.tv.bean;

import com.google.gson.Gson;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import androidx.sqlite.db.SupportSQLiteDatabase;
import androidx.sqlite.db.SupportSQLiteOpenHelper;
import androidx.sqlite.db.framework.FrameworkSQLiteOpenHelperFactory;
import com.fongmi.android.tv.db.Migrations;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashSet;
import java.util.Set;
import static org.junit.Assert.*;

@RunWith(RobolectricTestRunner.class)
public class ConfigStableIdentityTest {
    private final Gson gson = new Gson();

    @Test public void newConfigsHaveDistinctStableIdsAndExactAliasesAccumulate() {
        Config first = Config.create(0).url("https://one.example/path");
        Config second = Config.create(0).url("https://two.example/path");
        String stableId = first.getSyncIdentity();
        assertFalse(stableId.isEmpty());
        assertNotEquals(stableId, second.getSyncIdentity());
        first.setUrl("https://one.example/other");
        first.setUrl("https://one.example/path");
        assertEquals(Arrays.asList("https://one.example/path", "https://one.example/other"), first.getSyncAddressAliases());
        assertFalse(first.getSyncAddressAliases().contains("https://one.example"));
        first.addSyncAddressAliases(Arrays.asList("https://shared.example/a", "https://one.example/path"));
        assertEquals(Arrays.asList("https://one.example/path", "https://one.example/other", "https://shared.example/a"), first.getSyncAddressAliases());
        assertEquals(stableId, first.getSyncIdentity());
    }

    @Test public void migrationAssignsEachLegacyRowUuidAndEmptyAliases() {
        android.content.Context context = RuntimeEnvironment.getApplication();
        String name = "config-identity-" + System.nanoTime() + ".db";
        SupportSQLiteOpenHelper.Configuration configuration = SupportSQLiteOpenHelper.Configuration.builder(context)
                .name(name)
                .callback(new SupportSQLiteOpenHelper.Callback(37) {
                    @Override public void onCreate(SupportSQLiteDatabase db) {
                        db.execSQL("CREATE TABLE Config (`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, `type` INTEGER NOT NULL, `time` INTEGER NOT NULL, `url` TEXT, `json` TEXT, `name` TEXT, `logo` TEXT, `home` TEXT, `parse` TEXT)");
                        db.execSQL("CREATE UNIQUE INDEX IF NOT EXISTS `index_Config_url_type` ON `Config` (`url`, `type`)");
                        db.execSQL("INSERT INTO Config (`type`,`time`,`url`) VALUES (0,1,'https://old.example/a'),(0,2,'https://old.example/b')");
                    }
                    @Override public void onUpgrade(SupportSQLiteDatabase db, int oldVersion, int newVersion) { }
                }).build();
        SupportSQLiteOpenHelper helper = new FrameworkSQLiteOpenHelperFactory().create(configuration);
        SupportSQLiteDatabase database = helper.getWritableDatabase();
        Migrations.MIGRATION_37_38.migrate(database);
        Set<String> ids = new HashSet<>();
        android.database.Cursor cursor = database.query("SELECT syncIdentity, syncAddressAliasesJson FROM Config ORDER BY id");
        try {
            while (cursor.moveToNext()) {
                String id = cursor.getString(0);
                ids.add(id);
                assertTrue(id.matches("[0-9a-f]{8}-[0-9a-f]{4}-4[0-9a-f]{3}-a[0-9a-f]{3}-[0-9a-f]{12}"));
                assertEquals("[]", cursor.getString(1));
            }
        } finally { cursor.close(); helper.close(); }
        assertEquals(2, ids.size());
        assertTrue(context.getDatabasePath(name).delete());
    }

    @Test public void identityAndAliasesSurviveSerializationAndLegacyPayloadGetsIdentity() {
        Config config = Config.create(2).url("https://wall.example/a");
        String stableId = config.getSyncIdentity();
        config.setUrl("https://wall.example/b");
        Config restored = gson.fromJson(gson.toJson(config), Config.class);
        assertEquals(stableId, restored.getSyncIdentity());
        assertEquals(config.getSyncAddressAliases(), restored.getSyncAddressAliases());

        Config legacy = gson.fromJson("{\"type\":0,\"url\":\"https://legacy.example\"}", Config.class);
        assertFalse(legacy.getSyncIdentity().isEmpty());
        assertNotEquals(legacy.getSyncIdentity(), gson.fromJson("{\"type\":0,\"url\":\"https://legacy.example\"}", Config.class).getSyncIdentity());
    }
}
