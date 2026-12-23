package com.fongmi.android.tv.utils;

import android.Manifest;
import android.app.Application;
import android.os.Build;

import com.fongmi.android.tv.App;
import com.fongmi.android.tv.R;
import com.fongmi.android.tv.db.AppDatabase;
import com.fongmi.android.tv.impl.Callback;
import com.fongmi.android.tv.setting.Setting;
import com.fongmi.android.tv.ui.adapter.RestoreAdapter;
import com.github.catvod.Init;
import com.github.catvod.utils.Path;
import com.github.catvod.utils.Prefers;

import org.junit.After;
import org.junit.Before;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.annotation.Config;
import org.robolectric.shadow.api.Shadow;
import org.robolectric.shadows.ShadowApplication;
import org.robolectric.shadows.ShadowEnvironment;
import org.robolectric.shadows.ShadowLooper;
import org.robolectric.shadows.ShadowToast;
import org.w3c.dom.Document;
import org.w3c.dom.Element;
import org.w3c.dom.NodeList;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.HashMap;
import java.util.Map;
import java.util.concurrent.atomic.AtomicBoolean;

import javax.xml.parsers.DocumentBuilderFactory;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = 33, application = LocalBackupTest.TestApp.class)
public class LocalBackupTest {

    private static final String ANDROID_NS = "http://schemas.android.com/apk/res/android";

    @Rule
    public TemporaryFolder temporary = new TemporaryFolder();

    public static class TestApp extends App {
        @Override
        public void onCreate() {
            Init.set(this);
        }
    }

    private File rootDir;

    @Before
    public void setUp() throws Exception {
        Prefers.getPrefers().edit().clear().commit();
        rootDir = temporary.newFolder("tv-root");
        Path.setRootOverride(rootDir);
        ShadowEnvironment.setIsExternalStorageLegacy(false);
        ShadowToast.reset();
        AppDatabase.get().getConfigDao().delete();
    }

    @After
    public void tearDown() {
        File tvDir = new File(rootDir, "TV");
        if (tvDir.exists()) tvDir.setWritable(true);
        AppDatabase.get().getConfigDao().delete();
        Path.setRootOverride(null);
    }

    @Test
    public void manifestDeclaresLegacyStoragePermissionsWithoutBlockingApi31Plus() throws Exception {
        File manifest = resolveSourceFile("src/main/AndroidManifest.xml");
        DocumentBuilderFactory factory = DocumentBuilderFactory.newInstance();
        factory.setNamespaceAware(true);
        Document doc = factory.newDocumentBuilder().parse(manifest);
        NodeList nodes = doc.getElementsByTagName("uses-permission");
        Map<String, String> maxSdkByPermission = new HashMap<>();
        for (int i = 0; i < nodes.getLength(); i++) {
            Element element = (Element) nodes.item(i);
            String name = element.getAttributeNS(ANDROID_NS, "name");
            String maxSdk = element.getAttributeNS(ANDROID_NS, "maxSdkVersion");
            maxSdkByPermission.put(name, maxSdk);
        }
        assertTrue(maxSdkByPermission.containsKey(Manifest.permission.READ_EXTERNAL_STORAGE));
        assertTrue(maxSdkByPermission.containsKey(Manifest.permission.WRITE_EXTERNAL_STORAGE));
        assertTrue(maxSdkByPermission.containsKey(Manifest.permission.MANAGE_EXTERNAL_STORAGE));
        assertEquals("READ_EXTERNAL_STORAGE should remain available on API 30+", "", maxSdkByPermission.get(Manifest.permission.READ_EXTERNAL_STORAGE));
        assertEquals("WRITE_EXTERNAL_STORAGE should remain available on API 30+", "", maxSdkByPermission.get(Manifest.permission.WRITE_EXTERNAL_STORAGE));
    }

    @Test
    public void hasFileAccessSupportsLegacyStorageWhenTargetSdkIs28OnApi30Plus() {
        Application app = RuntimeEnvironment.getApplication();
        app.getApplicationInfo().targetSdkVersion = 28;
        ShadowApplication shadowApp = Shadow.extract(app);
        shadowApp.denyPermissions(Manifest.permission.READ_EXTERNAL_STORAGE, Manifest.permission.WRITE_EXTERNAL_STORAGE);
        assertFalse(Setting.hasFileAccess());

        shadowApp.grantPermissions(Manifest.permission.READ_EXTERNAL_STORAGE, Manifest.permission.WRITE_EXTERNAL_STORAGE);
        ShadowEnvironment.setIsExternalStorageLegacy(false);
        assertTrue("Legacy targetSdk 28 with READ+WRITE should report writable access", Setting.hasFileAccess());

        ShadowEnvironment.setIsExternalStorageLegacy(true);
        assertTrue("Legacy storage with READ+WRITE on targetSdk 28 should report writable access", Setting.hasFileAccess());

        shadowApp.denyPermissions(Manifest.permission.WRITE_EXTERNAL_STORAGE);
        assertTrue("Legacy storage view with READ on targetSdk 28 remains usable even if Android hides WRITE", Setting.hasFileAccess());

        ShadowEnvironment.setIsExternalStorageLegacy(false);
        assertFalse("Missing both WRITE and legacy storage must not report writable access", Setting.hasFileAccess());

        assertTrue(Setting.hasFileAccess(Build.VERSION_CODES.S, 28, true, false, false, false));
        assertTrue(Setting.hasFileAccess(Build.VERSION_CODES.S, 28, false, true, true, true));
        assertTrue(Setting.hasFileAccess(Build.VERSION_CODES.S, 28, false, true, false, true));
        assertTrue(Setting.hasFileAccess(Build.VERSION_CODES.S, 28, false, true, true, false));
        assertFalse(Setting.hasFileAccess(Build.VERSION_CODES.S, 28, false, true, false, false));
        assertFalse(Setting.hasFileAccess(Build.VERSION_CODES.S, 28, false, false, true, true));
        assertFalse(Setting.hasFileAccess(Build.VERSION_CODES.S, 30, false, true, true, true));
        assertTrue(Setting.hasFileAccess(Build.VERSION_CODES.P, 28, false, true, true, false));
        assertFalse(Setting.hasFileAccess(Build.VERSION_CODES.P, 28, false, true, false, false));

        assertFalse(PermissionUtil.shouldRequestFileManager(Build.VERSION_CODES.P, true));
        assertFalse(PermissionUtil.shouldRequestFileManager(Build.VERSION_CODES.S, false));
        assertTrue(PermissionUtil.shouldRequestFileManager(Build.VERSION_CODES.S, true));
    }

    @Test
    public void databaseBackupSkipsAndReportsErrorWhenFileAccessIsDenied() {
        Application app = RuntimeEnvironment.getApplication();
        ShadowApplication shadowApp = Shadow.extract(app);
        shadowApp.denyPermissions(Manifest.permission.READ_EXTERNAL_STORAGE, Manifest.permission.WRITE_EXTERNAL_STORAGE);
        ShadowEnvironment.setIsExternalStorageLegacy(false);
        com.fongmi.android.tv.bean.Config.create(0, "https://example.com/vod.json", "Demo");

        AtomicBoolean succeeded = new AtomicBoolean(false);
        AtomicBoolean failed = new AtomicBoolean(false);
        AppDatabase.backup(new Callback() {
            @Override
            public void success() {
                succeeded.set(true);
            }

            @Override
            public void error() {
                failed.set(true);
            }
        }, null);
        ShadowLooper.idleMainLooper();

        assertFalse(succeeded.get());
        assertTrue(failed.get());
        File[] files = Path.tv().listFiles();
        assertEquals(0, files == null ? 0 : files.length);
    }

    @Test
    public void createBackupPublishesZipAndPreservesExistingTargetOnFailure() throws Exception {
        com.fongmi.android.tv.bean.Config.create(0, "https://example.com/vod.json", "Demo");
        File tvDir = Path.tv();
        File target = new File(tvDir, "bak-20261223-1705.zip");

        AppBackup.create(target);
        assertTrue(target.isFile());
        assertTrue(target.length() > 0);
        byte[] originalBytes = Files.readAllBytes(target.toPath());
        assertNoStagingFiles(tvDir);

        AppDatabase.get().getConfigDao().delete();
        try {
            AppBackup.create(target);
            fail("Expected backup creation to fail when config table is empty");
        } catch (IOException expected) {
            assertTrue(expected.getMessage() != null && !expected.getMessage().isEmpty());
        }
        assertTrue("Failed backup must not delete an existing target backup", target.isFile());
        assertArrayEquals("Failed backup must preserve existing backup contents", originalBytes, Files.readAllBytes(target.toPath()));
        assertNoStagingFiles(tvDir);

        com.fongmi.android.tv.bean.Config.create(0, "https://example.com/vod2.json", "Demo2");
        assertTrue(tvDir.setWritable(false));
        try {
            try {
                AppBackup.create(target);
                fail("Expected backup creation to fail in read-only directory");
            } catch (IOException expected) {
                assertNotNull(expected.getMessage());
            }
            assertTrue(target.isFile());
            assertArrayEquals(originalBytes, Files.readAllBytes(target.toPath()));
        } finally {
            tvDir.setWritable(true);
        }
    }

    @Test
    public void backupNeverReplacesOrRecursivelyDeletesADirectory() throws Exception {
        com.fongmi.android.tv.bean.Config.create(0, "https://example.com/vod.json", "Demo");
        File target = new File(Path.tv(), "bak-20261223-1705.zip");
        assertTrue(target.createNewFile());
        RestoreAdapter adapter = new RestoreAdapter(null);
        assertTrue(target.delete());
        assertTrue(target.mkdir());
        File other = new File(target, "keep");
        assertTrue(other.createNewFile());
        adapter.remove(target);
        assertTrue(other.isFile());
        org.junit.Assert.assertThrows(IOException.class, () -> AppBackup.create(target));
        assertTrue(other.isFile());
        assertNoStagingFiles(Path.tv());
    }

    @Test
    public void restoreAdapterDeletesWritableBackupAndNotifiesWhenDeleteFails() throws Exception {
        File tvDir = Path.tv();
        File first = new File(tvDir, "bak-20261223-1701.zip");
        File second = new File(tvDir, "bak-20261223-1702.zip");
        File tempFile = new File(tvDir, ".bak-20261223-1703.zip.tmp.1");
        Files.write(first.toPath(), "backup-1".getBytes(StandardCharsets.UTF_8));
        Files.write(second.toPath(), "backup-2".getBytes(StandardCharsets.UTF_8));
        Files.write(tempFile.toPath(), "staging".getBytes(StandardCharsets.UTF_8));

        RestoreAdapter adapter = new RestoreAdapter(new RestoreAdapter.OnClickListener() {
            @Override
            public void onItemClick(File item) {
            }

            @Override
            public void onDeleteClick(File item) {
            }
        });
        assertEquals(2, adapter.getItemCount());

        assertEquals(1, adapter.remove(first));
        assertFalse(first.exists());
        assertTrue(second.exists());

        assertTrue(tvDir.setWritable(false));
        try {
            ShadowToast.reset();
            int remaining = adapter.remove(second);
            ShadowLooper.idleMainLooper();
            assertEquals(1, remaining);
            assertTrue("Unwritable directory should keep backup on disk", second.exists());
            assertEquals(RuntimeEnvironment.getApplication().getString(R.string.backup_delete_fail), ShadowToast.getTextOfLatestToast());
        } finally {
            tvDir.setWritable(true);
        }
    }

    @Test
    public void settingEntriesGateBackupAndRestoreOnPermissionGrant() throws Exception {
        String[] entries = {"leanback/java/com/fongmi/android/tv/ui/activity/SettingActivity.java", "mobile/java/com/fongmi/android/tv/ui/fragment/SettingFragment.java"};
        for (String relative : entries) {
            String source = new String(Files.readAllBytes(resolveSourceFile("src/" + relative).toPath()), StandardCharsets.UTF_8);
            int backupStart = source.indexOf("private void onBackup(");
            int restoreStart = source.indexOf("private void onRestore(");
            int initStart = source.indexOf("private void initConfig(");
            String backupMethod = source.substring(backupStart, restoreStart);
            String restoreMethod = source.substring(restoreStart, initStart);
            assertTrue(relative + " onBackup must abort when permission denied", backupMethod.contains("if (!allGranted)") && backupMethod.contains("R.string.backup_permission_required"));
            assertTrue(relative + " onRestore must abort when permission denied", restoreMethod.contains("if (!allGranted)") && restoreMethod.contains("R.string.backup_permission_required"));
        }
    }

    private static void assertNoStagingFiles(File dir) {
        File[] files = dir.listFiles();
        if (files == null) return;
        for (File file : files) {
            assertFalse("Unexpected temporary file left behind: " + file.getName(), file.getName().contains(".tmp"));
        }
    }

    private static File resolveSourceFile(String relativeToApp) {
        File direct = new File(relativeToApp);
        if (direct.exists()) return direct;
        return new File("app", relativeToApp);
    }
}
