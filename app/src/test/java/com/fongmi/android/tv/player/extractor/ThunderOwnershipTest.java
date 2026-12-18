package com.fongmi.android.tv.player.extractor;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertThrows;
import static org.junit.Assert.assertTrue;

import com.fongmi.android.tv.App;
import com.fongmi.android.tv.bean.Result;
import com.fongmi.android.tv.bean.Vod;
import com.fongmi.android.tv.player.Source;
import com.fongmi.android.tv.setting.PlayerSetting;
import com.github.catvod.utils.Auth;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.CancellationException;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.Future;
import com.fongmi.android.tv.exception.ExtractException;
import com.fongmi.android.tv.utils.TorrentUrl;
import org.robolectric.util.ReflectionHelpers;
import okhttp3.mockwebserver.MockWebServer;
import okhttp3.mockwebserver.MockResponse;
import com.github.catvod.Init;
import com.github.catvod.utils.Path;
import com.xunlei.downloadlib.XLTaskHelper;
import com.xunlei.downloadlib.parameter.GetTaskId;
import com.xunlei.downloadlib.parameter.BtSubTaskDetail;
import com.xunlei.downloadlib.parameter.TorrentInfo;
import com.xunlei.downloadlib.parameter.TorrentFileInfo;
import com.xunlei.downloadlib.parameter.XLTaskInfo;

import java.io.File;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

import org.junit.Before;
import org.junit.After;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;
import org.robolectric.annotation.Implementation;
import org.robolectric.annotation.Implements;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = 28, application = ThunderOwnershipTest.TestApp.class, shadows = ThunderOwnershipTest.Sdk.class)
public class ThunderOwnershipTest {
    public static class TestApp extends App {
        @Override public void onCreate() { Init.set(this); }
    }

    @Before public void reset() {
        Sdk.tasks.clear();
        Sdk.deleted.clear();
        Sdk.releases = 0;
        Sdk.failLocal = false;
        Sdk.polled = new CountDownLatch(1);
        Sdk.waiting = false;
        Sdk.parsed = 0;
        Sdk.onParse = new CountDownLatch(0);
        Sdk.blockMetadata = false;
        Sdk.metaStopped.set(0);
        Sdk.badSource = false;
        Sdk.decoded = "UNSET";
        Sdk.downloadCalls = 0;
        Sdk.localCalls = 0;
        Sdk.nestedOutput = false;
    }

    private final Thunder owner = new Thunder();
    private final Source source = new Source();

    @After public void stopOwners() {
        owner.stop();
        source.stop();
    }

    private static final String MAGNET = "magnet:?xt=urn:btih:0123456789abcdef0123456789abcdef01234567";
    private static final String TORRENT = "d4:infod5:filesld6:lengthi100000000e4:pathl11:episode.mkvee"
            + "d6:lengthi200000000e4:pathl8:Season 112:part 2+&.mkveee4:name7:fixture12:piece lengthi134217728e"
            + "6:pieces60:abcdefghijklmnopqrstabcdefghijklmnopqrstabcdefghijklmnopqrstee";

    private static File torrent() throws Exception {
        File file = new File(Path.thunder("fixtures"), "source.torrent");
        Files.writeString(file.toPath(), TORRENT);
        return file;
    }

    @Test public void detailKeepsRawAndSelectedEpisodesWithoutStartingMetadata() throws Exception {
        Vod item = new Vod();
        item.setPlayFrom("line");
        String selected = "magnet://" + torrent() + "?name=episode.mkv&index=0";
        item.setPlayUrl("First$" + MAGNET + "#Second$" + selected + "#Last$file://" + torrent());
        new Source().parse(item.setFlags());
        assertEquals(0, Sdk.parsed);
        assertEquals(List.of(MAGNET, selected, "file://" + torrent()), item.getFlags().get(0)
                .getEpisodes().stream().map(episode -> episode.getUrl()).toList());
    }

    @Test public void rawMagnetFinishesMetadataBeforeStartingPlayback() throws Exception {
        Result result = Result.fromJson("{\"parse\":1,\"jx\":1,\"playUrl\":\"https://parser.test/\"}");
        result.setUrl(MAGNET);
        assertEquals("http://127.0.0.1/episode.mkv", source.fetch(result, PlayerSetting.EXO));
        assertFalse(result.needParse());
        assertEquals("", result.getPlayUrl());
        assertEquals(1, Sdk.parsed);
    }

    @Test public void localTorrentIsReadFromPrivateCopy() throws Exception {
        File file = torrent();
        assertEquals("http://127.0.0.1/episode.mkv", owner.fetch("file://" + file));
        assertEquals(TORRENT, Files.readString(file.toPath()));
        assertFalse(Sdk.tasks.get(0).getSavePath().equals(file.getParentFile()));
    }

    @Test public void downloadScopesCredentialsToSameOriginRedirects() throws Exception {
        try (MockWebServer origin = new MockWebServer(); MockWebServer cdn = new MockWebServer()) {
            cdn.enqueue(new MockResponse().setBody(TORRENT));
            origin.enqueue(new MockResponse().setResponseCode(302).setHeader("Location", "/signed"));
            origin.enqueue(new MockResponse().setResponseCode(307).setHeader("Location", cdn.url("/data")));
            Result result = new Result();
            result.setUrl(origin.url("/film.torrent?catalog=1").toString());
            result.setAuth(Auth.Context.forPlayback(origin.url("/index"), "Basic fixture", null));
            result.setHeader(Map.of("Cookie", "private=fixture", "X-Api-Key", "fixture"));
            String resolved = source.fetch(result, PlayerSetting.EXO);
            assertEquals("http://127.0.0.1/episode.mkv", resolved);
            assertEquals("Basic fixture", origin.takeRequest().getHeader("Authorization"));
            var redirect = origin.takeRequest();
            assertEquals("Basic fixture", redirect.getHeader("Authorization"));
            assertEquals("private=fixture", redirect.getHeader("Cookie"));
            var other = cdn.takeRequest();
            assertEquals(null, other.getHeader("Authorization"));
            assertEquals(null, other.getHeader("Cookie"));
            assertEquals(null, other.getHeader("X-Api-Key"));
            assertTrue(result.getHeader().isEmpty());
        }
    }

    @Test public void absentSelectedFileFailsInsteadOfFallingBackToFirstFile() throws Exception {
        String url = "magnet://" + torrent() + "?name=missing.mkv&index=0";
        assertThrows(IllegalArgumentException.class, () -> owner.fetch(url));
        assertTrue(Sdk.tasks.isEmpty());
    }

    @Test public void selectedHistoryPreservesSourceIdWithoutReopeningFirstFile() throws Exception {
        String id = "magnet://file?id=" + android.net.Uri.encode(MAGNET) + "&name=episode.mkv&index=0";
        assertEquals("http://127.0.0.1/episode.mkv", owner.fetch(id));
        assertEquals(1, Sdk.parsed);
    }

    @Test public void failedPlainResultCannotTakeOwnershipFromThunder() throws Exception {
        Source source = new Source();
        Result play = new Result();
        play.setUrl("ed2k://current.mp4");
        source.fetch(play, PlayerSetting.EXO);
        source.fetch(Result.empty(), PlayerSetting.EXO);
        assertTrue(Sdk.deleted.isEmpty());
        Result next = new Result();
        next.setUrl("https://example.test/movie.mp4");
        source.fetch(next, PlayerSetting.EXO);
        assertEquals(1, Sdk.deleted.size());
    }

    @Test public void stopFencesLateSubtaskCompletion() throws Exception {
        Thunder thunder = new Thunder();
        String url = "magnet://" + torrent() + "?name=episode.mkv&index=0";
        Sdk.waiting = true;
        try (var pool = Executors.newSingleThreadExecutor()) {
            var pending = pool.submit(() -> thunder.fetch(url));
            assertTrue(Sdk.polled.await(3, TimeUnit.SECONDS));
            thunder.stop();
            Sdk.waiting = false;
            ExecutionException error = assertThrows(ExecutionException.class, () -> pending.get(3, TimeUnit.SECONDS));
            assertTrue(error.getCause() instanceof CancellationException);
            assertEquals(1, Sdk.deleted.size());
        }
    }

    @Test
    public void failedPendingDownloadDoesNotReleaseCurrentPlayback() throws Exception {
        Thunder thunder = new Thunder();
        assertEquals("http://127.0.0.1/current.mp4", thunder.fetch("ed2k://current.mp4"));
        GetTaskId playing = Sdk.tasks.get(0);
        Sdk.failLocal = true;

        assertThrows(IllegalStateException.class, () -> thunder.fetch("ed2k://broken.mp4"));

        assertFalse(Sdk.deleted.contains(playing));
        assertEquals(0, Sdk.releases);
        assertTrue(Sdk.deleted.contains(Sdk.tasks.get(1)));
        thunder.stop();
        assertTrue(Sdk.deleted.contains(playing));
    }

    @Test
    public void stopDeletesOnlyOwnedTasksWithoutGlobalRuntimeRelease() throws Exception {
        Thunder thunder = new Thunder();
        thunder.fetch("ed2k://current.mp4");

        thunder.stop();

        assertEquals(1, Sdk.deleted.size());
        assertEquals(0, Sdk.releases);
    }

    @Test
    public void selectedTorrentPathTraversalIsRejectedBeforeNativeTaskCreation() throws Exception {
        File directory = Path.thunder("traversal");
        File torrent = new File(directory, "source.torrent");
        Files.write(torrent.toPath(), new byte[] { 1 });
        String url = "magnet://" + torrent.getAbsolutePath() + "?name=..%2Foutside.mkv&index=0";

        assertThrows(IllegalArgumentException.class, () -> owner.fetch(url));

        assertTrue(Sdk.tasks.isEmpty());
    }

    @Test public void metadataSlotsAreBoundedAndExitDoesNotReleaseAnotherOwner() throws Exception {
        Sdk.blockMetadata = true;
        Sdk.onParse = new CountDownLatch(18);
        Thunder other = new Thunder();
        try (var pool = Executors.newFixedThreadPool(19)) {
            List<Future<List<com.fongmi.android.tv.bean.Episode>>> work = new ArrayList<>();
            try {
                for (int i = 0; i < 19; i++) work.add(pool.submit(Thunder.Parser.get(MAGNET + "&dn=" + i)));
                assertTrue(Sdk.onParse.await(5, TimeUnit.SECONDS));
                assertEquals(18, Sdk.parsed);
                assertEquals("http://127.0.0.1/active.mp4", other.fetch("ed2k://active.mp4"));
                new Thunder().exit();
                assertEquals(0, Sdk.releases);
            } finally {
                Sdk.blockMetadata = false;
            }
            for (var item : work) assertEquals(2, item.get(4, TimeUnit.SECONDS).size());
            assertEquals(19, Sdk.metaStopped.get());
            assertEquals(0, Sdk.releases);
        } finally {
            other.stop();
        }
        assertEquals(1, Sdk.releases);
    }

    @Test public void newPlaybackStartedAfterExitIsNotReleasedWhenOldOwnerDrops() throws Exception {
        Thunder first = new Thunder();
        Thunder second = new Thunder();
        try {
            assertEquals("http://127.0.0.1/first.mp4", first.fetch("ed2k://first.mp4"));
            new Thunder().exit();
            assertEquals(0, Sdk.releases);
            assertEquals("http://127.0.0.1/second.mp4", second.fetch("ed2k://second.mp4"));
            first.stop();
            assertEquals(0, Sdk.releases);
            second.stop();
            assertEquals(0, Sdk.releases);
        } finally {
            first.stop();
            second.stop();
        }
    }

    @Test public void metadataTimeoutStopsOnlyMetadata() throws Exception {
        Thunder thunder = new Thunder();
        thunder.fetch("ed2k://current.mp4");
        Thunder.Request attempt = thunder.begin();
        Result result = new Result();
        result.setUrl(MAGNET);
        Sdk.blockMetadata = true;
        Sdk.onParse = new CountDownLatch(1);
        try (var pool = Executors.newSingleThreadExecutor()) {
            Future<String> future = pool.submit(() -> thunder.resolve(attempt, result, MAGNET));
            assertTrue(Sdk.onParse.await(3, TimeUnit.SECONDS));
            ReflectionHelpers.setField(attempt, "deadline", System.nanoTime() - 1);
            ExecutionException error = assertThrows(ExecutionException.class, () -> future.get(3, TimeUnit.SECONDS));
            assertTrue(error.getCause() instanceof ExtractException);
            assertEquals(1, Sdk.metaStopped.get());
            assertTrue(Sdk.deleted.isEmpty());
        } finally {
            thunder.stop();
        }
    }

    @Test public void failedRequestFencesRemainingWorkerWithoutRetiringCurrentPlayback() throws Exception {
        Result result = new Result();
        result.setUrl("ed2k://current.mp4");
        source.fetch(result, PlayerSetting.EXO);
        Thunder.Request attempt = source.begin();
        source.fail(attempt);
        assertThrows(CancellationException.class, attempt::check);
        assertFalse(attempt.canceled());
        assertTrue(Sdk.deleted.isEmpty());
    }

    @Test public void malformedRawMagnetAndNestedSelectionAreRejectedBeforeMetadata() {
        assertThrows(IllegalArgumentException.class, () -> owner.fetch("magnet:?dn=empty"));
        assertThrows(IllegalArgumentException.class, () -> owner.fetch("magnet://file?id=magnet%3A%2F%2Ffile%3F&name=x&index=0"));
        assertEquals(0, Sdk.parsed);
    }

    @Test public void failedMetadataResolutionDoesNotLeakDirectoriesOrDisturbActiveTasks() throws Exception {
        Result playing = new Result();
        playing.setUrl(MAGNET);
        assertEquals("http://127.0.0.1/episode.mkv", source.fetch(playing, PlayerSetting.EXO));
        File cachedTorrent = playing.getTorrentFile();
        assertTrue(cachedTorrent != null && cachedTorrent.isFile());
        File activeTaskDir = Sdk.tasks.get(0).getSavePath();
        assertTrue(activeTaskDir.isDirectory());
        Set<String> baseline = thunderDirNames();

        assertThrows(IllegalArgumentException.class, () -> owner.fetch("magnet:?dn=empty"));
        assertThrows(IllegalArgumentException.class, () -> owner.fetch("magnet:?dn=still-empty"));
        assertThrows(IllegalArgumentException.class, () -> owner.fetch(new TorrentUrl(MAGNET, "missing.mkv", 0).url()));
        Sdk.badSource = true;
        try {
            assertThrows(IllegalArgumentException.class, () -> owner.fetch(MAGNET));
        } finally {
            Sdk.badSource = false;
        }
        assertThrows(java.io.IOException.class, () -> owner.fetch("file:///nonexistent-thunder/missing.torrent"));
        Result badFtp = new Result();
        badFtp.setUrl("thunder://QUFmdHA6Ly9leGFtcGxlLnRlc3QvZmlsbS5tcDRaWg==");
        var req = owner.begin();
        assertThrows(IllegalArgumentException.class, () -> owner.resolve(req, badFtp, new TorrentUrl("orig", "film.mp4", 0).url()));
        owner.cancel(req);

        assertEquals(baseline, thunderDirNames());
        assertTrue(cachedTorrent.isFile());
        assertTrue(activeTaskDir.isDirectory());
        assertTrue(Sdk.deleted.isEmpty());
    }

    @Test public void decodedThunderFtpDoesNotLeaveUnusedMetadataDirectory() throws Exception {
        Set<String> before = thunderDirNames();
        String encoded = "thunder://QUFmdHA6Ly9leGFtcGxlLnRlc3QvZmlsbS5tcDRaWg==";
        assertEquals("http://127.0.0.1/film.mp4", owner.fetch(encoded));
        owner.stop();
        assertEquals(before, thunderDirNames());
    }

    private static Set<String> thunderDirNames() {
        String[] names = Path.thunder().list();
        return names == null ? Set.of() : new HashSet<>(Arrays.asList(names));
    }

    @Test public void decodedThunderFtpUsesSdkWithoutStealingDirectFtp() throws Exception {
        String encoded = "thunder://QUFmdHA6Ly9leGFtcGxlLnRlc3QvZmlsbS5tcDRaWg==";
        assertFalse(owner.match(android.net.Uri.parse("ftp://example.test/film.mp4")));
        assertEquals("http://127.0.0.1/film.mp4", owner.fetch(encoded));
        assertEquals("ftp://example.test/film.mp4", Sdk.tasks.get(0).getRealUrl());
        assertEquals(1, Sdk.parsed);
    }

    @Test public void decodedThunderFtpRejectsObsoleteTorrentFileSelection() {
        String encoded = "thunder://QUFmdHA6Ly9leGFtcGxlLnRlc3QvZmlsbS5tcDRaWg==";
        Result result = new Result();
        result.setUrl(encoded);
        var request = owner.begin();
        String selected = new TorrentUrl("original-id", "film.mp4", 0).url();
        assertThrows(IllegalArgumentException.class, () -> owner.resolve(request, result, selected));
        assertTrue(Sdk.tasks.isEmpty());
    }

    @Test public void decodedHttpAndHttpsStayDirectWithoutSdkTasksOrContextLoss() throws Exception {
        Set<String> before = thunderDirNames();
        for (String url : List.of("http://media.test/film.mp4", "https://media.test/film.mp4")) {
            Sdk.decoded = url;
            Result result = new Result();
            result.setParse(1);
            result.setPlayUrl("https://parse.test/");
            result.setUrl("thunder://direct-fixture");
            result.setHeader(Map.of("Authorization", "Basic fixture", "Cookie", "id=fixture"));
            result.setAuth(Auth.Context.forPlayback(okhttp3.HttpUrl.get(url), "Basic fixture", null));
            var auth = result.getAuth();
            assertEquals(url, source.fetch(result, PlayerSetting.EXO));
            assertEquals(Integer.valueOf(1), result.getParse());
            assertEquals("https://parse.test/", result.getPlayUrl());
            assertEquals("Basic fixture", result.getHeader().get("Authorization"));
            assertEquals(auth, result.getAuth());
            assertFalse(result.isThunderStream());
        }
        assertEquals(0, Sdk.downloadCalls);
        assertEquals(0, Sdk.localCalls);
        assertTrue(Sdk.tasks.isEmpty());
        assertEquals(before, thunderDirNames());
    }

    @Test public void decodedHttpSelectedIdentityIsUnavailableNotDirectFallback() {
        Sdk.decoded = "https://media.test/film.mp4";
        Result result = new Result();
        result.setUrl("thunder://direct-fixture");
        var request = owner.begin();
        assertThrows(IllegalArgumentException.class, () -> owner.resolve(request, result, new TorrentUrl("id", "film.mp4", 0).url()));
        assertEquals(0, Sdk.downloadCalls);
    }

    @Test public void decodedNullAndBlankUrlProduceUnavailableError() {
        for (String value : Arrays.asList(null, "", "  ")) {
            Sdk.decoded = value;
            assertThrows(IllegalArgumentException.class, () -> owner.fetch("thunder://direct-fixture"));
        }
        assertEquals(0, Sdk.downloadCalls);
    }

    @Test public void stoppingNestedPlaybackRemovesOnlyItsPrivateDirectory() throws Exception {
        Sdk.nestedOutput = true;
        Result active = new Result();
        active.setUrl(MAGNET);
        source.fetch(active, PlayerSetting.EXO);
        File otherDirectory = Sdk.tasks.get(0).getSavePath();
        File metadata = active.getTorrentFile();
        owner.fetch(MAGNET);
        File stopped = Sdk.tasks.get(1).getSavePath();
        assertTrue(new File(stopped, "Season 1/part.mkv").isFile());
        owner.stop();
        assertFalse(stopped.exists());
        assertTrue(otherDirectory.isDirectory());
        assertTrue(metadata.isFile());
    }

    @Test public void ordinaryColonFilenameIsConfinedButDrivePathsRejected() throws Exception {
        File root = Path.thunder("colon-test");
        assertEquals(new File(root, "Season 1/Episode: 02.mkv").getCanonicalFile(), TorrentUrl.resolve(root, "Season 1/Episode: 02.mkv"));
        assertThrows(IllegalArgumentException.class, () -> TorrentUrl.resolve(root, "C:/outside.mkv"));
        assertThrows(IllegalArgumentException.class, () -> TorrentUrl.resolve(root, "C:" + (char) 92 + "outside.mkv"));
        assertThrows(IllegalArgumentException.class, () -> TorrentUrl.resolve(root, "C:/outside\nfile.mkv"));
        assertThrows(IllegalArgumentException.class, () -> TorrentUrl.resolve(root, "C:relative.mkv"));
    }

    @Test public void mismatchedSelectionCannotSilentlyChooseAFileAtTheSameIndex() {
        Result result = new Result();
        result.setUrl(MAGNET + "&legacy=1");
        String selection = new TorrentUrl("id", "part 2+&.mkv", 1).url();
        var request = owner.begin();
        assertThrows(IllegalArgumentException.class, () -> owner.resolve(request, result, selection));
        assertTrue(Sdk.tasks.isEmpty());
    }

    @Test public void exitingPlaybackCancelsActiveMagnetLookupBeforeNativeRelease() throws Exception {
        Thunder thunder = new Thunder();
        Sdk.blockMetadata = true;
        Sdk.onParse = new CountDownLatch(1);
        try (var pool = Executors.newSingleThreadExecutor()) {
            Future<String> late = pool.submit(() -> thunder.fetch(MAGNET));
            assertTrue(Sdk.onParse.await(3, TimeUnit.SECONDS));
            thunder.exit();
            ExecutionException error = assertThrows(ExecutionException.class, () -> late.get(3, TimeUnit.SECONDS));
            assertTrue(error.getCause() instanceof CancellationException);
            assertEquals(1, Sdk.metaStopped.get());
            assertEquals(1, Sdk.releases);
            assertTrue(Sdk.tasks.isEmpty());
        }
    }

    @Test public void malformedAndSymlinkedSelectionsNeverReachSdk() throws Exception {
        String base = "magnet://" + torrent() + "?name=";
        for (String name : List.of("%2Fabsolute.mkv", "..%5Coutside.mkv", "a%2F..%2Fc.mkv", "", "a%00.mkv", "x&name=y"))
            assertThrows(IllegalArgumentException.class, () -> owner.fetch(base + name + "&index=0"));
        File link = new File(torrent().getParent(), "alias.torrent");
        Files.createSymbolicLink(link.toPath(), torrent().toPath());
        assertThrows(IllegalArgumentException.class, () -> owner.fetch("magnet://" + link + "?name=episode.mkv&index=0"));
        assertThrows(IllegalArgumentException.class, () -> owner.fetch(base + "episode.mkv&index=-1"));
        assertThrows(IllegalArgumentException.class, () -> owner.fetch(base + "episode.mkv&index=0&index=1"));
        assertTrue(Sdk.tasks.isEmpty());
    }

    @Test public void malformedUnselectedMetadataAlsoPreventsBtCreation() {
        Sdk.badSource = true;
        assertThrows(IllegalArgumentException.class, () -> owner.fetch(MAGNET));
        assertTrue(Sdk.tasks.isEmpty());
    }

    @Test public void restoresLegacySelectionWithSubpathFromOlderSdk() throws Exception {
        String legacy = "magnet:///cache/thunder/b0dcd93b0b8658385960521f64b8e678/files.torrent?name=part%202%2B%26.mkv&index=1";
        String restored = TorrentUrl.restore(legacy, MAGNET);
        assertEquals(null, TorrentUrl.restore(legacy, "magnet:?xt=urn:btih:def"));
        assertEquals("http://127.0.0.1/part 2+&.mkv", owner.fetch(restored));
    }

    @Implements(XLTaskHelper.class)
    public static class Sdk {
        static final List<GetTaskId> tasks = new ArrayList<>();
        static final List<GetTaskId> deleted = new ArrayList<>();
        static int releases;
        static boolean failLocal;
        static CountDownLatch polled;
        static volatile boolean waiting;
        static int parsed;
        static volatile boolean blockMetadata;
        static CountDownLatch onParse;
        static AtomicInteger metaStopped = new AtomicInteger();
        static boolean badSource;
        static String decoded;
        static int downloadCalls;
        static int localCalls;
        static boolean nestedOutput;

        @Implementation public GetTaskId parse(String url, File folder) throws Exception {
            synchronized (Sdk.class) { parsed++; }
            onParse.countDown();
            GetTaskId task = new GetTaskId(folder, "source.torrent", url);
            if (url.equals("thunder://direct-fixture")) {
                task.mRealUrl = decoded;
                task.mFileName = "film.mp4";
                return task;
            }
            if (url.equals("thunder://QUFmdHA6Ly9leGFtcGxlLnRlc3QvZmlsbS5tcDRaWg==")) {
                task.mRealUrl = "ftp://example.test/film.mp4";
                task.mFileName = "film.mp4";
                return task;
            }
            task.mTaskId = 123;
            Files.writeString(task.getSaveFile().toPath(), TORRENT);
            return task;
        }

        @Implementation public GetTaskId addThunderTask(String url, File folder) {
            downloadCalls++;
            GetTaskId task = new GetTaskId(folder, url.substring(url.lastIndexOf('/') + 1), url);
            if (!(url.startsWith("ed2k://") || url.startsWith("ftp://"))) return task;
            task.mTaskId = tasks.size() + 1;
            tasks.add(task);
            return task;
        }
        @Implementation public GetTaskId addTorrentTask(File torrent, File folder, int index) {
            if (nestedOutput) {
                File media = new File(folder, "Season 1/part.mkv");
                try {
                    Files.createDirectories(media.getParentFile().toPath());
                    Files.writeString(media.toPath(), "private output");
                } catch (java.io.IOException error) { throw new AssertionError(error); }
            }
            return addThunderTask("ed2k://episode.mkv", folder);
        }
        @Implementation public TorrentInfo getTorrentInfo(File torrent) {
            try { assertEquals(TORRENT, Files.readString(torrent.toPath())); }
            catch (java.io.IOException e) { throw new AssertionError(e); }
            TorrentInfo info = new TorrentInfo(torrent);
            TorrentFileInfo file = new TorrentFileInfo();
            file.mFileName = "episode.mkv";
            file.mFileIndex = 0;
            file.mFileSize = 100_000_000;
            TorrentFileInfo other = new TorrentFileInfo();
            other.mFileName = "part 2+&.mkv";
            other.mSubPath = badSource ? "../outside" : "Season 1";
            other.mFileIndex = 1;
            other.mFileSize = 200_000_000;
            info.mSubFileInfo = new TorrentFileInfo[] { file, other };
            info.mFileCount = 2;
            info.mIsMultiFiles = true;
            return info;
        }
        @Implementation public XLTaskInfo getTaskInfo(GetTaskId task) {
            XLTaskInfo info = new XLTaskInfo();
            info.mTaskStatus = task.mTaskId == 123 && !blockMetadata ? 2 : 1;
            return info;
        }
        @Implementation public BtSubTaskDetail getBtSubTaskInfo(GetTaskId task, int index) {
            BtSubTaskDetail detail = new BtSubTaskDetail();
            detail.mTaskInfo = getTaskInfo(task);
            if (waiting) detail.mTaskInfo.mTaskStatus = 0;
            polled.countDown();
            return detail;
        }
        @Implementation public String getLocalUrl(File file) {
            localCalls++;
            if (failLocal) throw new IllegalStateException("fixture failure");
            return "http://127.0.0.1/" + file.getName();
        }
        @Implementation public void deleteTask(GetTaskId task) { deleted.add(task); }
        @Implementation public void stopTask(GetTaskId task) { metaStopped.incrementAndGet(); }
        @Implementation public void release() { releases++; }
    }
}
