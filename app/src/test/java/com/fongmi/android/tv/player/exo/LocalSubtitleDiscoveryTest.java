package com.fongmi.android.tv.player.exo;

import android.net.Uri;

import androidx.media3.common.C;
import androidx.media3.common.MediaItem;
import androidx.media3.common.MediaMetadata;
import androidx.media3.common.MimeTypes;

import com.fongmi.android.tv.bean.Result;
import com.fongmi.android.tv.bean.Sub;
import com.fongmi.android.tv.player.Source;
import com.fongmi.android.tv.player.engine.PlaySpec;
import com.fongmi.android.tv.setting.PlayerSetting;

import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;

import java.io.File;
import java.nio.file.Files;
import java.util.List;
import java.util.Locale;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = 28, application = ExternalSubtitleInputTest.TestApp.class)
public class LocalSubtitleDiscoveryTest {
    @Rule public final TemporaryFolder folder = new TemporaryFolder();

    @Test
    public void exoDiscoversSameNameSidecarAfterResolution() throws Exception {
        File movie = folder.newFile("Film.mkv");
        File subtitle = folder.newFile("Film.ass");
        folder.newFile("Other.srt");

        List<MediaItem.SubtitleConfiguration> tracks = exoTracks(spec(resolve(movie.getAbsolutePath(), PlayerSetting.EXO)));

        assertEquals(1, tracks.size());
        MediaItem.SubtitleConfiguration track = tracks.get(0);
        assertEquals(Uri.fromFile(subtitle), track.uri);
        assertEquals(MimeTypes.TEXT_SSA, track.mimeType);
        assertEquals("webhtv-ass-external:0", track.id);
        assertEquals(0, track.selectionFlags);
    }

    @Test
    public void matchesOnlySameNameAndLanguageTagsWithStableExactFirstOrder() throws Exception {
        File movie = folder.newFile("Clíp #2.mkv");
        File english = folder.newFile("Clíp #2.en-US.VTT");
        File traditional = folder.newFile("Clíp #2.zh-hant.TTML");
        File srt = folder.newFile("Clíp #2.srt");
        File ass = folder.newFile("CLÍP #2.ASS");
        for (String name : List.of("Clíp #20.ass", "Clíp #2-extra.srt", "Clíp #2.commentary.srt", "Clíp #2.zz.srt",
                "Clíp #2.en.extra.srt", "Clíp #2.xml", "Clíp #2.srt.exe")) folder.newFile(name);
        folder.newFolder("Clíp #2.ssa");
        Files.createSymbolicLink(new File(folder.getRoot(), "Clíp #2.de.srt").toPath(), srt.toPath());

        List<MediaItem.SubtitleConfiguration> tracks = exoTracks(spec(resolve(Uri.fromFile(movie).toString(), PlayerSetting.EXO)));

        assertEquals(List.of(Uri.fromFile(ass), Uri.fromFile(srt), Uri.fromFile(english), Uri.fromFile(traditional)),
                tracks.stream().map(track -> track.uri).toList());
        assertEquals("en-US", tracks.get(2).language);
        assertEquals(MimeTypes.TEXT_VTT, tracks.get(2).mimeType);
        assertEquals("zh-Hant", tracks.get(3).language);
        assertEquals(MimeTypes.APPLICATION_TTML, tracks.get(3).mimeType);
        assertTrue(tracks.stream().allMatch(track -> track.selectionFlags == 0));
    }

    @Test
    public void usesResolvedLocalVideoRatherThanStrmDirectory() throws Exception {
        File movie = folder.newFile("Episode.mkv");
        File subtitle = folder.newFile("Episode.en.srt");
        File links = folder.newFolder("links");
        File strm = new File(links, "Link.strm");
        Files.createFile(new File(links, "Link.srt").toPath());

        String path = movie.getAbsolutePath();
        for (String line : List.of(path, path + " ", "\t " + path)) {
            Files.writeString(strm.toPath(), line + "\n");
            List<MediaItem.SubtitleConfiguration> tracks = exoTracks(spec(resolve(strm.getAbsolutePath(), PlayerSetting.EXO)));
            assertEquals(line, 1, tracks.size());
            assertEquals(Uri.fromFile(subtitle), tracks.get(0).uri);
        }
    }

    @Test
    public void implicitPlayerSettingDoesNotEnableLocalDiscovery() throws Exception {
        File movie = folder.newFile("Inline.mkv");
        folder.newFile("Inline.srt");
        int previous = PlayerSetting.getPlayer();
        PlayerSetting.putPlayer(PlayerSetting.EXO);
        try {
            Result result = new Result();
            result.setUrl(movie.getAbsolutePath());
            result.setUrl(Source.get().fetch(result));
            assertEquals(movie.getAbsolutePath(), result.getRealUrl());
            assertTrue(exoTracks(spec(result)).isEmpty());
        } finally {
            PlayerSetting.putPlayer(previous);
        }
    }

    @Test
    public void providerSubtitlesWinAndKeepTheirDefaultAndForcedFlags() throws Exception {
        File movie = folder.newFile("Show.mkv");
        folder.newFile("Show.en.srt");
        Result result = new Result();
        result.setUrl(movie.getAbsolutePath());
        Sub forced = Sub.from("https://fixture.test/forced.srt");
        forced.setFlag(C.SELECTION_FLAG_FORCED);
        result.setSubs(List.of(Sub.create("Provided", "https://fixture.test/api/track", "de", MimeTypes.TEXT_SSA),
                forced));
        result.setUrl(Source.get().fetch(result, PlayerSetting.EXO));

        PlaySpec spec = spec(result);
        List<MediaItem.SubtitleConfiguration> tracks = exoTracks(spec);
        assertEquals(ExoUtil.getMediaItem(spec, 0).localConfiguration.subtitleConfigurations, tracks);
        assertEquals(2, tracks.size());
        assertEquals(MimeTypes.TEXT_SSA, tracks.get(0).mimeType);
        assertEquals("webhtv-ass-external:0", tracks.get(0).id);
        assertEquals(C.SELECTION_FLAG_DEFAULT, tracks.get(0).selectionFlags);
        assertEquals(C.SELECTION_FLAG_FORCED, tracks.get(1).selectionFlags);
    }

    @Test
    public void sharedSpecsStayNeutralAndExoRetryAndNextItemUseTheirOwnMatches() throws Exception {
        File first = folder.newFile("Show.01.mkv");
        File second = folder.newFile("Show.02.mkv");
        File firstSub = folder.newFile("Show.01.srt");
        File secondSub = folder.newFile("Show.02.eng.srt");
        Result resolved = resolve(first.getAbsolutePath(), PlayerSetting.EXO);
        PlaySpec current = spec(resolved);
        PlaySpec next = spec(resolve(second.getAbsolutePath(), PlayerSetting.EXO));

        assertTrue(resolved.getSubs().isEmpty());
        assertTrue(current.getSubs().isEmpty());
        assertTrue(ExoUtil.getMediaItem(current, 0).localConfiguration.subtitleConfigurations.isEmpty());
        assertTrue(ExoUtil.getMediaItem(next, 0).localConfiguration.subtitleConfigurations.isEmpty());
        assertEquals(Uri.fromFile(firstSub), exoTracks(current.copyWithFormat(MimeTypes.VIDEO_MATROSKA)).get(0).uri);
        assertEquals(Uri.fromFile(secondSub), exoTracks(next).get(0).uri);
        assertEquals("eng", exoTracks(next).get(0).language);
        assertEquals(Uri.fromFile(firstSub), exoTracks(current).get(0).uri);
    }

    @Test
    public void explicitTrackAddedLaterSupersedesDiscovery() throws Exception {
        File movie = folder.newFile("Show.mkv");
        folder.newFile("Show.srt");
        PlaySpec spec = spec(resolve(movie.getAbsolutePath(), PlayerSetting.EXO));
        Sub manual = Sub.from("https://fixture.test/manual.srt");
        manual.setFlag(C.SELECTION_FLAG_FORCED);

        assertEquals(1, exoTracks(spec).size());
        spec.setSub(manual);
        assertEquals(1, exoTracks(spec).size());
        assertEquals(Uri.parse(manual.getUrl()), exoTracks(spec).get(0).uri);
        assertEquals(C.SELECTION_FLAG_DEFAULT | C.SELECTION_FLAG_FORCED, exoTracks(spec).get(0).selectionFlags);
    }

    @Test
    public void locatorChangesAndOtherEnginesCannotUseStaleDiscovery() throws Exception {
        File movie = folder.newFile("Show.mkv");
        folder.newFile("Show.srt");
        Result result = resolve(movie.getAbsolutePath(), PlayerSetting.EXO);
        PlaySpec spec = spec(result);
        String other = folder.newFile("Unrelated.mkv").getAbsolutePath();

        spec.setUrl(other);
        assertTrue(exoTracks(spec).isEmpty());
        result.setUrl(other);
        assertTrue(exoTracks(spec(result)).isEmpty());
        for (int engine : new int[]{PlayerSetting.MPV, PlayerSetting.IJK})
            assertTrue(exoTracks(spec(resolve(movie.getAbsolutePath(), engine))).isEmpty());
    }

    @Test
    public void ignoresNonlocalLocationsMissingVideoAndUnrelatedDirectories() throws Exception {
        File movie = folder.newFile("Only.mkv");
        folder.newFile("Else.srt");
        Files.createFile(new File(folder.newFolder("Nested"), "Only.srt").toPath());
        folder.newFile("Missing.srt");
        for (String url : List.of(movie.getAbsolutePath(), new File(folder.getRoot(), "Missing.mkv").getAbsolutePath(),
                new File(folder.getRoot(), "absent/Only.mkv").getAbsolutePath(), "https://fixture.test/Only.mkv",
                "content://com.example/Only.mkv", "file://example.test" + movie.getAbsolutePath()))
            assertTrue(url, LocalSubtitleScanner.scan(url).isEmpty());
    }

    @Test
    public void excessiveMatchesDoNotCreateAPartialSetOfTracks() throws Exception {
        File movie = folder.newFile("Many.mkv");
        for (String lang : List.of(Locale.getISOLanguages()).stream().limit(33).toList())
            folder.newFile("Many." + lang + ".srt");

        assertTrue(LocalSubtitleScanner.scan(movie.getAbsolutePath()).isEmpty());
    }

    private static Result resolve(String url, int playerType) throws Exception {
        Result result = new Result();
        result.setUrl(url);
        result.setUrl(Source.get().fetch(result, playerType));
        return result;
    }

    private static PlaySpec spec(Result result) {
        return PlaySpec.from(result, "local", MediaMetadata.EMPTY);
    }

    private static List<MediaItem.SubtitleConfiguration> exoTracks(PlaySpec spec) {
        return ExoUtil.getExoMediaItem(spec, 0).localConfiguration.subtitleConfigurations;
    }
}
