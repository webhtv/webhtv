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
    public void manualInputOnlyReloadsForAValidSubtitle() {
        PlaySpec spec = PlaySpec.from(result(), "current", MediaMetadata.EMPTY);
        RecordingManager manager = new RecordingManager();
        ReflectionHelpers.setField(manager, "spec", spec);

        manager.setSub(null);
        manager.setSub(new Sub());
        manager.setSub(emptyAddress());
        assertEquals(0, manager.reloads);
        assertTrue(spec.getSubs().isEmpty());

        Sub valid = Sub.create("Manual", "https://fixture.test/manual.srt", "en", MimeTypes.APPLICATION_SUBRIP);
        manager.setSub(valid);
        assertEquals(1, manager.reloads);
        assertEquals(List.of(valid), spec.getSubs());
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
