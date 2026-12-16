package com.fongmi.android.tv.playback.vod;

import static com.fongmi.android.tv.playback.vod.VodPlaybackController.matchesHistoryEpisode;
import static com.fongmi.android.tv.playback.vod.VodPlaybackController.resolveExplicitEpisode;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;

import android.os.Parcel;

import com.fongmi.android.tv.App;
import com.fongmi.android.tv.bean.Episode;
import com.fongmi.android.tv.bean.Flag;
import com.fongmi.android.tv.bean.History;
import com.fongmi.android.tv.bean.Vod;
import com.github.catvod.utils.Trans;

import org.junit.After;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;

import java.util.List;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = 28, application = VodExplicitEpisodeTest.TestApp.class)
public class VodExplicitEpisodeTest {
    public static class TestApp extends App {
        @Override public void onCreate() { }
    }

    @After
    public void resetTranslation() {
        Trans.setTraditional(null);
    }

    @Test
    public void playIdDefaultsToEmptyAndParticipatesInContentComparison() {
        Vod missing = Vod.objectFrom("{}");
        assertEquals("", missing.getPlayId());
        assertEquals("", Vod.objectFrom("{\"vod_play_id\":null}").getPlayId());
        assertEquals("", Vod.objectFrom("{\"vod_play_id\":\"\"}").getPlayId());
        Vod selected = Vod.objectFrom("{\"vod_play_id\":\"part-a\"}");
        assertEquals("part-a", selected.getPlayId());
        assertFalse(missing.isSameContent(selected));
        missing.setPlayId("part-b");
        assertFalse(missing.isSameContent(selected));
        missing.setPlayId("part-a");
        assertTrue(missing.isSameContent(selected));
    }

    @Test
    public void playIdSurvivesParcelRoundTrip() {
        Vod vod = Vod.objectFrom("{\"vod_play_id\":\"episode-12\"}");
        Parcel parcel = Parcel.obtain();
        try {
            vod.writeToParcel(parcel, 0);
            parcel.setDataPosition(0);
            assertEquals("episode-12", Vod.CREATOR.createFromParcel(parcel).getPlayId());
        } finally {
            parcel.recycle();
        }
    }

    @Test
    public void nameLookupRanksExactAbovePartialAndRecognizesEpisodeNumbers() {
        Flag flag = line("main", "Finale extras$extras#Finale$end#第12集$twelve");
        assertSame(flag.getEpisodes().get(1), flag.findByName("Finale"));
        assertSame(flag.getEpisodes().get(2), flag.findByName("12"));
        assertSame(flag.getEpisodes().get(0), flag.findByName("extras"));
    }

    @Test
    public void onlyLegacyFindDefaultsToTheSoleEpisode() {
        Flag flag = line("main", "Pilot$start");
        assertNull(flag.findByName("Finale"));
        assertSame(flag.getEpisodes().get(0), flag.find("Finale", true));
        assertSame(flag.getEpisodes().get(0), flag.find("Finale", false));
    }

    @Test
    public void identicalUrlsPreferTheRequestedFlagEvenWhenListedLast() {
        Flag first = line("first", "Other$shared");
        Flag preferred = line("preferred", "Pilot$start#Finale$shared");
        var hit = resolveExplicitEpisode(List.of(first, preferred), new Flag("preferred"), "shared");
        assertNotNull(hit);
        assertSame(preferred, hit.flag());
        assertSame(preferred.getEpisodes().get(1), hit.episode());
    }

    @Test
    public void exactUrlOnFallbackFlagBeatsExactNameOnPreferredFlag() {
        Flag preferred = line("preferred", "Finale$other");
        Flag fallback = line("fallback", "Pilot$start#Ending$Finale");
        var hit = resolveExplicitEpisode(List.of(preferred, fallback), preferred, "Finale");
        assertNotNull(hit);
        assertSame(fallback, hit.flag());
        assertSame(fallback.getEpisodes().get(1), hit.episode());
    }

    @Test
    public void translatedNamesPreferTheRequestedFlagThenSearchOtherFlags() {
        Trans.setTraditional(true);
        Flag first = line("first", "電影$film#預告$trailer");
        Flag preferred = line("preferred", "電影$movie");
        List<Flag> flags = List.of(first, preferred);
        assertSame(preferred.getEpisodes().get(0), resolveExplicitEpisode(flags, preferred, "电影").episode());
        assertSame(first.getEpisodes().get(1), resolveExplicitEpisode(flags, preferred, "预告").episode());
    }

    @Test
    public void numbersPreferTheRequestedFlagAndMissingIdsNeverSelectEpisodeZero() {
        Flag first = line("first", "第2集$two#第3集$three");
        Flag preferred = line("preferred", "第2集$second");
        List<Flag> flags = List.of(first, preferred);
        assertSame(preferred.getEpisodes().get(0), resolveExplicitEpisode(flags, preferred, "2").episode());
        assertSame(first.getEpisodes().get(1), resolveExplicitEpisode(flags, preferred, "3").episode());
        assertNull(resolveExplicitEpisode(flags, preferred, "99"));
        assertNull(resolveExplicitEpisode(flags, preferred, ""));
        assertNull(resolveExplicitEpisode(flags, null, null));
    }

    @Test
    public void explicitProgressRequiresTheSameNonemptyUrlWhileLegacyProgressUsesName() {
        History history = new History();
        history.setVodRemarks("Pilot");
        history.setEpisodeUrl("original");
        Episode renamed = Episode.create("New title", "original");
        Episode changed = Episode.create("Pilot", "different");
        assertTrue(matchesHistoryEpisode(history, renamed, true));
        assertFalse(matchesHistoryEpisode(history, changed, true));
        assertTrue(matchesHistoryEpisode(history, changed, false));
        assertFalse(matchesHistoryEpisode(history, renamed, false));
        history.setEpisodeUrl("");
        assertFalse(matchesHistoryEpisode(history, Episode.create("Pilot", ""), true));
    }

    private static Flag line(String name, String episodes) {
        Flag flag = new Flag(name);
        flag.setEpisodes(episodes);
        return flag;
    }
}
