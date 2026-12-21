package com.fongmi.android.tv.webdav;

import org.junit.Test;
import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import static org.junit.Assert.*;

public class WebDavFileIOTest {
    @Test public void rejectsTraversalAndSymlinks() throws Exception {
        File root = Files.createTempDirectory("dav-file-path-").toFile();
        for (String path : new String[]{"../escape", "/absolute", "a/../escape", "a//b", "a\\b", ".", "a/./b"}) {
            assertThrows(IOException.class, () -> WebDavFileIO.resolve(root, path));
        }
        File outside = Files.createTempDirectory("dav-file-outside-").toFile();
        Files.createSymbolicLink(new File(root, "link").toPath(), outside.toPath());
        assertThrows(IOException.class, () -> WebDavFileIO.resolve(root, "link/token"));
    }

    @Test public void stagedSnapshotRemainsImmutableAndDetectsConcurrentWrite() throws Exception {
        File root = Files.createTempDirectory("dav-file-stage-").toFile();
        File live = new File(root, "live");
        Files.write(live.toPath(), new byte[]{0, 1, -1, 13});
        File stage = new File(root, "stage");
        String before = WebDavFileIO.stage(live, stage);
        Files.write(live.toPath(), new byte[]{2, 3, 4});
        assertArrayEquals(new byte[]{0, 1, -1, 13}, Files.readAllBytes(stage.toPath()));
        assertFalse(WebDavFileIO.matches(live, before));
        assertFalse(WebDavFileIO.replace(root, "live", stage, before, 1000));
        assertArrayEquals(new byte[]{2, 3, 4}, Files.readAllBytes(live.toPath()));
    }

    @Test public void replacesAndDeletesOnlyExpectedBytes() throws Exception {
        File root = Files.createTempDirectory("dav-file-apply-").toFile();
        File source = new File(root, "source");
        Files.write(source.toPath(), new byte[]{0, -1, 10});
        assertTrue(WebDavFileIO.replace(root, "nested/new", source, "", 1234000));
        File target = new File(root, "nested/new");
        assertArrayEquals(new byte[]{0, -1, 10}, Files.readAllBytes(target.toPath()));
        assertEquals(1234000, target.lastModified());
        String fingerprint = WebDavFileIO.fingerprint(target);
        assertFalse(WebDavFileIO.delete(root, "nested/new", "wrong"));
        assertTrue(WebDavFileIO.delete(root, "nested/new", fingerprint));
        assertFalse(target.exists());
    }
    @Test public void privateAtomicStageNeverAppearsInBackedUpDestination() throws Exception {
        File root = Files.createTempDirectory("dav-private-atomic-").toFile();
        File privateStage = new File(root,"no_backup/webdav-file-stage");
        File payload = new File(root,"payload"); Files.write(payload.toPath(),new byte[]{1,2,3});
        java.util.concurrent.atomic.AtomicBoolean observed = new java.util.concurrent.atomic.AtomicBoolean();
        assertTrue(WebDavFileIO.replace(root,"files/mpv/mpv.conf",payload,"",0,()->{
            assertEquals(0,new File(root,"files/mpv").list().length);
            assertEquals(1,privateStage.list().length); observed.set(true); return true;
        },privateStage));
        assertTrue(observed.get()); assertEquals(0,privateStage.list().length);
        assertArrayEquals(new byte[]{1,2,3},Files.readAllBytes(new File(root,"files/mpv/mpv.conf").toPath()));
    }
    @Test public void privateArtifactsExcludedWithoutFilteringOtherNoBackupContent() {
        for(String path:new String[]{"app/no_backup/webdav","app/no_backup/webdav/a","app/no_backup/webdav-file-stage/payload","app/no_backup/webdav-file-recovery/original","app/no_backup/webdav-settings.enc","app/files/mpv/.webdav-123.stage","sdcard/TV/.webdav-123.stage"})
            assertTrue(path,com.fongmi.android.tv.utils.LoginStateSync.isExcludedFromStrictSync(path));
        for(String path:new String[]{"app/no_backup/legacy/session","app/no_backup/webdavish/session","app/no_backup/webdav_old/session","app/files/webdav-profile","sdcard/TV/.webdav-123.txt","sdcard/TV/webdav-123.stage"})
            assertFalse(path,com.fongmi.android.tv.utils.LoginStateSync.isExcludedFromStrictSync(path));
        assertTrue(com.fongmi.android.tv.utils.SyncFiles.isExcludedFromStrictSync("TV/.webdav-123.stage"));
        assertFalse(com.fongmi.android.tv.utils.SyncFiles.isWebDavAtomicStage("TV/.webdav-123.txt"));
        assertFalse(com.fongmi.android.tv.utils.SyncFiles.isWebDavAtomicStage("TV/webdav-123.stage"));
    }
}
