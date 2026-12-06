package com.fongmi.android.tv.player.exo;

import androidx.media3.common.C;
import androidx.media3.common.MediaItem;
import androidx.media3.common.MediaMetadata;
import androidx.media3.common.MimeTypes;

import com.fongmi.android.tv.App;
import com.fongmi.android.tv.bean.Result;
import com.fongmi.android.tv.bean.Sub;
import com.fongmi.android.tv.player.PlayerManager;
import com.fongmi.android.tv.player.engine.PlaySpec;
import com.github.catvod.Init;

import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;
import org.robolectric.util.ReflectionHelpers;

import java.util.Arrays;
import java.util.List;
import java.util.Map;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = 28, application = ExternalSubtitleInputTest.TestApp.class)
public class ExternalSubtitleInputTest {
    private static final String VIDEO_URL = "https://fixture.test/video.mp4";

    @Test
    public void mixedProviderSubtitlesPreserveValidMediaConfigurations() {
        Sub ass = Sub.create("ASS", "https://fixture.test/a.ass", "zh", MimeTypes.TEXT_SSA);
        ass.setFlag(C.SELECTION_FLAG_FORCED);
        Sub srt = Sub.create("SRT", "https://fixture.test/b.srt", "en", MimeTypes.APPLICATION_SUBRIP);
        Result result = result(null, new Sub(), ass, emptyAddress(), srt);
        PlaySpec spec = PlaySpec.from(result, "current", MediaMetadata.EMPTY);

        List<MediaItem.SubtitleConfiguration> configs = ExoUtil.getMediaItem(spec, 0)
                .localConfiguration.subtitleConfigurations;

        assertEquals(List.of(ass, srt), spec.getSubs());
        assertEquals(5, result.getSubs().size());
        assertEquals(2, configs.size());
        assertEquals("webhtv-ass-external:0", configs.get(0).id);
        assertEquals(ass.getUrl(), configs.get(0).uri.toString());
        assertEquals(MimeTypes.TEXT_SSA, configs.get(0).mimeType);
        assertEquals("zh", configs.get(0).language);
        assertEquals(C.SELECTION_FLAG_FORCED, configs.get(0).selectionFlags);
        assertEquals(srt.getUrl(), configs.get(1).uri.toString());
        assertEquals(MimeTypes.APPLICATION_SUBRIP, configs.get(1).mimeType);
        assertEquals("en", configs.get(1).language);
        assertEquals(C.SELECTION_FLAG_DEFAULT, configs.get(1).selectionFlags);
    }

    @Test
    public void parsedAndCopiedSpecsDoNotAdvertiseInvalidSubtitles() {
        PlaySpec parsed = PlaySpec.fromParse(result(null, new Sub(), emptyAddress()), "next", MediaMetadata.EMPTY);
        parsed.setUrl(VIDEO_URL);
        parsed.setHeaders(Map.of());
        PlaySpec next = parsed.copyWithFormat(MimeTypes.VIDEO_MP4);

        assertTrue(parsed.getSubs().isEmpty());
        assertTrue(next.getSubs().isEmpty());
        assertTrue(ExoUtil.getMediaItem(next, 0).localConfiguration.subtitleConfigurations.isEmpty());
    }

    @Test
    public void invalidManualInputDoesNotReachTrackResetOrReload() {
        PlaySpec spec = PlaySpec.from(result(), "current", MediaMetadata.EMPTY);
        RecordingManager manager = new RecordingManager();
        ReflectionHelpers.setField(manager, "spec", spec);

        manager.setSub(null);
        manager.setSub(new Sub());
        manager.setSub(emptyAddress());
        assertEquals(0, manager.reloads);
        assertTrue(spec.getSubs().isEmpty());
    }

    @Test
    public void manualSelectionRetainsForcedFlagsAndDemotesPreviousDefault() {
        Sub previous = Sub.create("Previous", "https://fixture.test/previous.srt", "en", "");
        previous.setFlag(C.SELECTION_FLAG_DEFAULT | C.SELECTION_FLAG_FORCED);
        Sub selected = Sub.create("Selected", "https://fixture.test/selected.ass", "zh", "");
        selected.setFlag(C.SELECTION_FLAG_FORCED);
        PlaySpec spec = PlaySpec.from(result(previous, selected), "current", MediaMetadata.EMPTY);

        spec.setSub(selected);
        spec.setSub(new Sub());

        assertEquals(List.of(selected, previous), spec.getSubs());
        assertEquals(C.SELECTION_FLAG_DEFAULT | C.SELECTION_FLAG_FORCED, selected.getFlag());
        assertEquals(C.SELECTION_FLAG_FORCED, previous.getFlag());
        List<MediaItem.SubtitleConfiguration> configs = ExoUtil.getMediaItem(spec, 0)
                .localConfiguration.subtitleConfigurations;
        assertEquals("webhtv-ass-external:0", configs.get(0).id);
        assertEquals(C.SELECTION_FLAG_DEFAULT | C.SELECTION_FLAG_FORCED, configs.get(0).selectionFlags);
        assertEquals(C.SELECTION_FLAG_FORCED, configs.get(1).selectionFlags);
    }

    @Test
    public void missingMimeRecognizesOnlyKnownExtensionsFromUriPath() {
        String[] suffixes = {"ass", "SSA", "srt", "VTT", "ttml", "XML", "dfxp"};
        String[] expected = {MimeTypes.TEXT_SSA, MimeTypes.TEXT_SSA, MimeTypes.APPLICATION_SUBRIP,
                MimeTypes.TEXT_VTT, MimeTypes.APPLICATION_TTML, MimeTypes.APPLICATION_TTML,
                MimeTypes.APPLICATION_TTML};
        for (int i = 0; i < suffixes.length; i++) {
            String url = "https://fixture.test/subtitle." + suffixes[i] + "?download=wrong.bin#part";
            Sub sub = Sub.create("Subtitle", url, "zh", i % 2 == 0 ? null : "");
            sub.setFlag(C.SELECTION_FLAG_FORCED);
            MediaItem.SubtitleConfiguration config = configs(sub).get(0);

            assertEquals(suffixes[i], expected[i], config.mimeType);
            assertEquals(url, config.uri.toString());
            assertEquals("Subtitle", config.label);
            assertEquals("zh", config.language);
            assertEquals(C.SELECTION_FLAG_FORCED, config.selectionFlags);
            assertEquals("", sub.getFormat());
            if (i < 2) assertEquals("webhtv-ass-external:0", config.id);
            else assertNull(config.id);
        }
    }

    @Test
    public void inferredAssKeepsEffectiveOrderAndNumericIds() {
        Sub srt = Sub.create("SRT", "https://fixture.test/first.srt", "en", "");
        Sub ass = Sub.create("ASS", "https://fixture.test/second.ass", "zh", "");
        Sub ssa = Sub.create("SSA", "https://fixture.test/third.SSA", "ja", "");
        List<MediaItem.SubtitleConfiguration> configs = configs(null, srt, new Sub(), ass, ssa);

        assertEquals(3, configs.size());
        assertEquals(MimeTypes.APPLICATION_SUBRIP, configs.get(0).mimeType);
        assertNull(configs.get(0).id);
        assertEquals("webhtv-ass-external:1", configs.get(1).id);
        assertEquals("webhtv-ass-external:2", configs.get(2).id);
        assertEquals(C.SELECTION_FLAG_DEFAULT, configs.get(1).selectionFlags);
        assertEquals("ja", configs.get(2).language);
    }

    @Test
    public void explicitMimeWinsOverConflictingOrMissingExtension() {
        Sub srt = Sub.create("SRT", "https://fixture.test/subtitle.ass", "en", MimeTypes.APPLICATION_SUBRIP);
        Sub ass = Sub.create("ASS", "https://fixture.test/subtitle.srt", "zh", MimeTypes.TEXT_SSA);
        Sub explicit = Sub.create("Custom", "https://fixture.test/subtitle", "", "application/x-custom");
        List<MediaItem.SubtitleConfiguration> configs = configs(srt, ass, explicit);

        assertEquals(MimeTypes.APPLICATION_SUBRIP, configs.get(0).mimeType);
        assertNull(configs.get(0).id);
        assertEquals(MimeTypes.TEXT_SSA, configs.get(1).mimeType);
        assertEquals("webhtv-ass-external:1", configs.get(1).id);
        assertEquals("application/x-custom", configs.get(2).mimeType);
    }

    @Test
    public void unknownPathsAndQueryHintsDoNotGuessSubtitleMime() {
        String[] urls = {"https://fixture.test/subtitle", "https://fixture.test/file.bin#subtitle.ass",
                "https://fixture.test/download?filename=subtitle.srt", "https://fixture.test",
                "https://fixture.test/subtitle.ass/", "https://fixture.test/subtitle.srt.exe"};
        for (String url : urls) {
            MediaItem.SubtitleConfiguration config = configs(Sub.create("Unknown", url, "", "")).get(0);
            assertEquals(url, "", config.mimeType);
            assertNull(config.id);
        }
    }

    private static List<MediaItem.SubtitleConfiguration> configs(Sub... subs) {
        return ExoUtil.getMediaItem(PlaySpec.from(result(subs), "current", MediaMetadata.EMPTY), 0)
                .localConfiguration.subtitleConfigurations;
    }

    private static Sub emptyAddress() {
        return Sub.create("Empty", "", "", MimeTypes.APPLICATION_SUBRIP);
    }

    private static Result result(Sub... subs) {
        Result result = new Result();
        result.setUrl(VIDEO_URL);
        result.setSubs(Arrays.asList(subs));
        return result;
    }

    public static class TestApp extends App {
        @Override public void onCreate() { Init.set(this); }
    }

    private static class RecordingManager extends PlayerManager {
        private int reloads;

        private RecordingManager() { super(null); }

        @Override public void setMediaItem() { reloads++; }
    }
}
