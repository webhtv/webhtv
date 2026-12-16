package com.fongmi.android.tv.ui.activity;

import org.junit.Test;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

public class TmdbDetailSameTitleDisambiguationWiringTest {

    private static final Path SOURCE =
            Paths.get("src/main/java/com/fongmi/android/tv/ui/activity/TmdbDetailActivity.java");

    @Test
    public void preVodExactTieDefersLiveActionVsAnimationAndTvConflicts() throws Exception {
        String source = Files.readString(SOURCE, StandardCharsets.UTF_8);
        String body = methodBody(source, "private boolean shouldAcceptFirstExactTmdbCandidate(");

        assertFalse(body.isEmpty());
        assertTrue(body.contains("TmdbMatchPolicy.shouldDeferPreVodExactTie(best.item, second.item)"));
    }

    @Test
    public void strictAndSmartDisambiguationWireAnimationAndEpisodeScoring() throws Exception {
        String source = Files.readString(SOURCE, StandardCharsets.UTF_8);

        String strict = methodBody(source, "private TmdbBundle chooseTmdbBundle(");
        assertTrue(strict.contains("TmdbMatchPolicy.detectSourceKind(keyword, sourceVod)"));
        assertTrue(strict.contains("TmdbMatchPolicy.extractSourceEpisodeEvidence(keyword, sourceVod)"));
        assertTrue(strict.contains("TmdbMatchPolicy.animationKindScore("));
        assertTrue(strict.contains("TmdbMatchPolicy.episodeCountScore("));

        String smart = methodBody(source, "private TmdbBundle chooseSmartTmdbBundle(");
        assertTrue(smart.contains("TmdbMatchPolicy.hasAnimationVsLiveActionConflict(candidateItems, details)"));
        assertTrue(smart.contains("TmdbMatchPolicy.shouldSuppressFreshness(hasAnimationConflict, sourceYear)"));
        assertTrue(smart.contains("TmdbMatchPolicy.animationKindScore("));
        assertTrue(smart.contains("TmdbMatchPolicy.episodeCountScore("));
        assertTrue(smart.contains("!hasAnimationConflict && isUniqueNewest(best, scored, sourceYear)"));
        assertTrue(smart.contains("TmdbMatchPolicy.activeBroadcastYearBonus("));

        String complete = methodBody(source, "private void completeTmdbLoad(");
        assertTrue(complete.contains("TmdbMatchPolicy.isAutoMatchIncompatible("));

        Path uiAdapterPath = Paths.get("src/main/java/com/fongmi/android/tv/ui/helper/TmdbUIAdapter.java");
        String uiAdapter = Files.readString(uiAdapterPath, StandardCharsets.UTF_8);
        assertTrue(uiAdapter.contains("TmdbMatchPolicy.isAutoMatchIncompatible("));
    }

    private static String methodBody(String source, String signature) {
        int start = source.indexOf(signature);
        if (start < 0) return "";
        int brace = source.indexOf('{', start);
        int depth = 0;
        for (int i = brace; i < source.length(); i++) {
            char c = source.charAt(i);
            if (c == '{') depth++;
            if (c == '}' && --depth == 0) return source.substring(start, i + 1);
        }
        return "";
    }
}
