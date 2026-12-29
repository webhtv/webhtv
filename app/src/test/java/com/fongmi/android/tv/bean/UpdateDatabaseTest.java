package com.fongmi.android.tv.bean;

import com.fongmi.android.tv.BuildConfig;
import com.fongmi.android.tv.db.AppDatabase;

import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = 28, application = android.app.Application.class)
public class UpdateDatabaseTest {
    private Update newerPackage() {
        Update update = Update.empty(Update.CHANNEL_BETA);
        update.name = "v5.6.0-beta-209912290030";
        update.code = BuildConfig.VERSION_CODE + 1;
        update.githubUrl = "https://example.invalid/update.apk";
        return update;
    }

    @Test
    public void olderManifestWithoutSchemaCannotProveCompatibility() {
        assertFalse(newerPackage().hasUpdate());
    }

    @Test
    public void newerBuildMustNotDowngradeTheDatabaseOnEitherChannel() {
        Update update = newerPackage();
        update.databaseVersion = AppDatabase.VERSION - 1;
        assertFalse(update.hasUpdate());
        update.channel = Update.CHANNEL_STABLE;
        assertFalse(update.hasUpdate());
    }

    @Test
    public void compatibleBuildCanStillUpdate() {
        Update update = newerPackage();
        update.databaseVersion = AppDatabase.VERSION;
        assertTrue(update.hasUpdate());
        update.databaseVersion++;
        assertTrue(update.hasUpdate());
    }
}
