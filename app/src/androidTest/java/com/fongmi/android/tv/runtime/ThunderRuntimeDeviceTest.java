package com.fongmi.android.tv.runtime;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertThrows;
import static org.junit.Assert.assertTrue;

import android.content.Context;
import android.net.Uri;

import androidx.test.platform.app.InstrumentationRegistry;
import androidx.test.runner.AndroidJUnit4;

import com.fongmi.android.tv.bean.Episode;
import com.fongmi.android.tv.bean.Result;
import com.fongmi.android.tv.bean.Vod;
import com.fongmi.android.tv.player.Source;
import com.fongmi.android.tv.player.extractor.Thunder;
import com.fongmi.android.tv.utils.TorrentUrl;
import com.github.catvod.Init;
import com.github.catvod.utils.Path;
import com.xunlei.downloadlib.XLTaskHelper;
import com.xunlei.downloadlib.parameter.BtSubTaskDetail;
import com.xunlei.downloadlib.parameter.GetTaskId;
import com.xunlei.downloadlib.parameter.TorrentFileInfo;
import com.xunlei.downloadlib.parameter.TorrentInfo;
import com.xunlei.downloadlib.parameter.XLTaskInfo;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CancellationException;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

/**
 * Device-level smoke checks against the bundled unmodified Thunder SDK.
 * Uses only a locally generated trackerless 2-file bencoded torrent (>30 MiB metadata sizes
 * to satisfy the legacy SDK media filter) and makes no swarm/network playback claims.
 */
@RunWith(AndroidJUnit4.class)
public final class ThunderRuntimeDeviceTest {

    private static final long FIRST_SIZE = 40_000_000L;
    private static final long SECOND_SIZE = 50_000_000L;
    private static final String TORRENT_BENCODE =
            "d4:infod5:filesl"
                    + "d6:lengthi40000000e4:pathl13:episode01.mkvee"
                    + "d6:lengthi50000000e4:pathl8:Season 113:episode02.mp4ee"
                    + "e4:name12:fixture-pack12:piece lengthi134217728e6:pieces20:01234567890123456789ee";

    private final List<File> cleanupDirs = new ArrayList<>();
    private final List<GetTaskId> cleanupTasks = new ArrayList<>();
    private File fixtureDir;
    private File fixtureTorrent;

    @Before
    public void setUp() throws Exception {
        Context context = InstrumentationRegistry.getInstrumentation().getTargetContext();
        Init.set(context);
        fixtureDir = new File(context.getCacheDir().getCanonicalFile(), "thunder-device-fixture-" + UUID.randomUUID());
        assertTrue(fixtureDir.mkdirs());
        cleanupDirs.add(fixtureDir);
        fixtureTorrent = writeTorrent(new File(fixtureDir, "fixture.torrent"));
    }

    @After
    public void tearDown() {
        for (GetTaskId task : cleanupTasks) {
            try {
                if (task != null && task.getTaskId() > 0) XLTaskHelper.get().deleteTask(task);
            } catch (Throwable ignored) {
            }
        }
        cleanupTasks.clear();
        for (File dir : cleanupDirs) {
            Path.clear(dir);
        }
        cleanupDirs.clear();
    }

    @Test
    public void bundledSdkReadsTwoFileMetadataIndexesSubpathsAndParserPreservesIdentity() throws Exception {
        TorrentInfo info = XLTaskHelper.get().getTorrentInfo(fixtureTorrent);
        assertNotNull("Native getTorrentInfo returned null", info);
        assertTrue("Expected multi-file torrent", info.mIsMultiFiles);
        assertEquals("fixture-pack", info.mMultiFileBaseFolder);
        assertEquals(2, info.mFileCount);
        assertNotNull(info.mSubFileInfo);
        assertEquals(2, info.mSubFileInfo.length);

        List<TorrentFileInfo> medias = info.getMedias();
        assertEquals("Both >30MiB legacy media files must pass bundled filter", 2, medias.size());

        TorrentFileInfo first = findByIndex(medias, 0);
        assertEquals("episode01.mkv", first.getFileName());
        assertTrue("Root file should have empty mSubPath", first.mSubPath == null || first.mSubPath.isEmpty());
        assertEquals(FIRST_SIZE, first.getFileSize());

        TorrentFileInfo second = findByIndex(medias, 1);
        assertEquals("episode02.mp4", second.getFileName());
        assertEquals("Season 1", second.mSubPath);
        assertEquals(SECOND_SIZE, second.getFileSize());

        String fileUrl = "file://" + fixtureTorrent.getAbsolutePath();
        List<Episode> episodes = Thunder.Parser.get(fileUrl).call();
        assertEquals(2, episodes.size());
        TorrentUrl item0 = TorrentUrl.from(episodes.get(0).getUrl());
        TorrentUrl item1 = TorrentUrl.from(episodes.get(1).getUrl());
        assertEquals(fileUrl, item0.id());
        assertEquals(0, item0.index());
        assertEquals("episode01.mkv", item0.name());
        assertEquals(fileUrl, item1.id());
        assertEquals(1, item1.index());
        assertEquals("Season 1/episode02.mp4", item1.name());

        Vod vod = new Vod();
        vod.setPlayFrom("line");
        vod.setPlayUrl("Pack$" + fileUrl);
        new Source().parse(vod.setFlags());
        assertEquals(1, vod.getFlags().get(0).getEpisodes().size());
        assertEquals(fileUrl, vod.getFlags().get(0).getEpisodes().get(0).getUrl());
    }

    @Test
    public void nativeTorrentTaskLocalUrlStatusAndIsolatedCleanupPreserveOtherOwnedTask() throws Exception {
        File root = Path.thunder().getCanonicalFile();
        File dirA = createPrivateTaskDir(root);
        File dirB = createPrivateTaskDir(root);
        File torrentA = writeTorrent(new File(dirA, "source.torrent"));
        File torrentB = writeTorrent(new File(dirB, "source.torrent"));

        XLTaskHelper sdk = XLTaskHelper.get();
        GetTaskId taskA = sdk.addTorrentTask(torrentA, dirA, 1);
        cleanupTasks.add(taskA);
        assertNotNull(taskA);
        assertTrue("Native addTorrentTask(index=1) did not allocate task id", taskA.getTaskId() > 0);
        taskA.mFileName = ".status-" + UUID.randomUUID();

        GetTaskId taskB = sdk.addTorrentTask(torrentB, dirB, 0);
        cleanupTasks.add(taskB);
        assertNotNull(taskB);
        assertTrue("Native addTorrentTask(index=0) did not allocate task id", taskB.getTaskId() > 0);
        assertNotEquals(taskA.getTaskId(), taskB.getTaskId());

        XLTaskInfo parentInfo = sdk.getTaskInfo(taskA);
        assertNotNull(parentInfo);
        assertFixtureStatus(parentInfo);

        BtSubTaskDetail subDetail = sdk.getBtSubTaskInfo(taskA, 1);
        assertNotNull(subDetail);
        assertNotNull(subDetail.mTaskInfo);
        assertFixtureStatus(subDetail.mTaskInfo);

        File selectedMedia = TorrentUrl.resolve(dirA, "Season 1/episode02.mp4");
        String localUrl = sdk.getLocalUrl(selectedMedia);
        assertNotNull("Native getLocalUrl returned null", localUrl);
        assertTrue("Expected local HTTP stream URL, got: " + localUrl,
                localUrl.startsWith("http://127.0.0.1") || localUrl.startsWith("http://localhost"));

        // Native tasks can independently reject this artificial torrent; cleanup must preserve ownership.
        sdk.deleteTask(taskB);
        cleanupTasks.remove(taskB);
        assertTrue("Owned torrentA must survive sibling deleteTask", torrentA.isFile());
        BtSubTaskDetail afterCleanup = sdk.getBtSubTaskInfo(taskA, 1);
        assertNotNull(afterCleanup);
        assertNotNull(afterCleanup.mTaskInfo);
        assertEquals(localUrl, sdk.getLocalUrl(selectedMedia));

        // Exercise packaged Thunder Java lifecycle with tight bounded wait/cancel (no swarm expected).
        Thunder thunder = new Thunder();
        Thunder.Request request = thunder.begin();
        String selectedId = new TorrentUrl("file://" + fixtureTorrent.getAbsolutePath(), "Season 1/episode02.mp4", 1).url();
        Result result = new Result();
        result.setUrl(selectedId);
        ExecutorService pool = Executors.newSingleThreadExecutor();
        try {
            Future<String> future = pool.submit(() -> thunder.resolve(request, result, selectedId));
            try {
                String resolved = future.get(1500, TimeUnit.MILLISECONDS);
                assertTrue("Resolved local URL should be loopback HTTP", resolved.startsWith("http://"));
                assertEquals(2, result.getResolvedEpisodes().size());
                thunder.publish(request, true);
            } catch (TimeoutException stillWaitingWithoutSwarm) {
                thunder.cancel(request);
                ExecutionException cancelled = assertThrows(ExecutionException.class,
                        () -> future.get(3, TimeUnit.SECONDS));
                assertTrue("Expected cancellation after cancel(), got: " + cancelled.getCause(),
                        cancelled.getCause() instanceof CancellationException);
            } catch (ExecutionException nativeFailure) {
                Throwable cause = nativeFailure.getCause();
                assertTrue("Expected explicit Thunder terminal exception, got: " + cause,
                        cause instanceof com.fongmi.android.tv.exception.ExtractException);
                GetTaskId failedTask = pendingTask(request);
                assertNotNull("Native task must be owned as pending before status polling", failedTask);
                assertTrue(failedTask.getTaskId() > 0);
                cleanupTasks.add(failedTask);
                XLTaskInfo terminal = sdk.getTaskInfo(failedTask);
                assertEquals(3, terminal.mTaskStatus);
                assertEquals("版權限制", cause.getMessage());
                assertEquals(terminal.getErrorMsg(), cause.getMessage());
                assertTrue("Unexpected terminal native error code: " + terminal.mErrorCode,
                        Set.of(9304, 111154, 114001, 114004, 114005, 114006, 114007, 114011).contains(terminal.mErrorCode));
                System.out.println("T1_THUNDER_NATIVE_FIXTURE_REJECTION status=" + terminal.mTaskStatus
                        + " mErrorCode=" + terminal.mErrorCode + " message=" + cause.getMessage());
                assertNotNull(result.getTorrentFile());
                assertTrue(result.getTorrentFile().isFile());
                cleanupDirs.add(result.getTorrentFile().getParentFile());
                File failedOutput = failedTask.getSavePath();
                thunder.fail(request);
                cleanupTasks.remove(failedTask);
                assertFalse("Failed pending output directory must be cleaned", failedOutput.exists());
                assertTrue("Independent taskA source must survive pending failure", torrentA.isFile());
                BtSubTaskDetail preserved = sdk.getBtSubTaskInfo(taskA, 1);
                assertNotNull(preserved);
                assertNotNull(preserved.mTaskInfo);
                assertEquals(localUrl, sdk.getLocalUrl(selectedMedia));
            }
        } finally {
            thunder.stop();
            pool.shutdownNow();
        }

        // Stopping Thunder must not have released taskA owned outside Thunder.
        assertTrue(torrentA.isFile());
        BtSubTaskDetail afterThunderStop = sdk.getBtSubTaskInfo(taskA, 1);
        assertNotNull(afterThunderStop);
        assertNotNull(afterThunderStop.mTaskInfo);
        assertEquals(localUrl, sdk.getLocalUrl(selectedMedia));
    }

    @Test
    public void malformedAndTraversalSelectionsAreRejectedBeforeNativeTaskCreation() throws Exception {
        File root = Path.thunder().getCanonicalFile();
        File taskDir = createPrivateTaskDir(root);
        File torrent = writeTorrent(new File(taskDir, "source.torrent"));
        Thunder thunder = new Thunder();

        assertFalse("Thunder must not steal ftp scheme from JianPian",
                thunder.match(Uri.parse("ftp://example.test/video.mp4")));

        String legacyPrefix = "magnet://" + torrent.getAbsolutePath() + "?name=";
        for (String bad : List.of("..%2Foutside.mkv", "Season%201%2F..%2F..%2Fescape.mkv",
                "%2Fetc%2Fpasswd", "..%5Cescape.mkv", "", "missing.mkv")) {
            assertThrows("Expected rejection for " + bad,
                    IllegalArgumentException.class,
                    () -> thunder.fetch(legacyPrefix + bad + "&index=0"));
        }
        assertThrows(IllegalArgumentException.class,
                () -> thunder.fetch(legacyPrefix + "episode01.mkv&index=-1"));
        assertThrows(IllegalArgumentException.class,
                () -> thunder.fetch(legacyPrefix + "episode01.mkv&index=0&index=1"));
        assertThrows(IllegalArgumentException.class,
                () -> thunder.fetch("magnet:?dn=missing-infohash"));
        assertThrows(IllegalArgumentException.class,
                () -> thunder.fetch("magnet://" + fixtureTorrent.getAbsolutePath() + "?name=episode01.mkv&index=0"));
        thunder.stop();
    }

    private File createPrivateTaskDir(File thunderRoot) throws IOException {
        File dir = new File(thunderRoot, "device-smoke-" + UUID.randomUUID());
        assertTrue(dir.mkdirs());
        cleanupDirs.add(dir);
        return dir;
    }

    private static GetTaskId pendingTask(Thunder.Request request) throws ReflectiveOperationException {
        java.lang.reflect.Field field = request.getClass().getDeclaredField("pending");
        field.setAccessible(true);
        return (GetTaskId) field.get(request);
    }

    private static void assertFixtureStatus(XLTaskInfo info) {
        if (info.mTaskStatus == 3) {
            assertTrue("Unexpected native terminal code: " + info.mErrorCode,
                    Set.of(9304, 111154, 114001, 114004, 114005, 114006, 114007, 114011).contains(info.mErrorCode));
            assertEquals("版權限制", info.getErrorMsg());
        } else {
            assertTrue("Unexpected native task status: " + info.mTaskStatus,
                    info.mTaskStatus >= 0 && info.mTaskStatus <= 2);
        }
    }

    private static File writeTorrent(File target) throws IOException {
        try (FileOutputStream out = new FileOutputStream(target)) {
            out.write(TORRENT_BENCODE.getBytes(StandardCharsets.US_ASCII));
        }
        return target;
    }

    private static TorrentFileInfo findByIndex(List<TorrentFileInfo> files, int index) {
        for (TorrentFileInfo item : files) {
            if (item.getFileIndex() == index) return item;
        }
        throw new AssertionError("Missing torrent file index " + index);
    }
}
