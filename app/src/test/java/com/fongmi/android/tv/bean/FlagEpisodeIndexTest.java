package com.fongmi.android.tv.bean;

import org.junit.Test;

import java.nio.file.Files;
import java.nio.file.Path;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;

public class FlagEpisodeIndexTest {
    private static final String SHARED = "https://example.test/shared";

    @Test
    public void longInputAppendsOnlyNewPairsWithoutReplacingExistingObjects() {
        Flag flag = new Flag();
        Episode first = Episode.create("Intro", "stored metadata", SHARED);
        Episode oldDuplicate = Episode.create("Intro", "existing duplicate", SHARED);
        flag.getEpisodes().add(first);
        flag.getEpisodes().add(oldDuplicate);
        String input = " Intro $" + SHARED + "#Other$" + SHARED
                + "#Intro$https://example.test/other#Other$" + SHARED + manyEpisodes();

        flag.setEpisodes(input);
        assertEquals(134, flag.getEpisodes().size());
        assertSame(first, flag.getEpisodes().get(0));
        assertSame(oldDuplicate, flag.getEpisodes().get(1));
        assertEquals("Other", flag.getEpisodes().get(2).getName());
        assertEquals(SHARED, flag.getEpisodes().get(2).getUrl());
        assertEquals("Intro", flag.getEpisodes().get(3).getName());
        assertEquals("https://example.test/other", flag.getEpisodes().get(3).getUrl());
        assertEquals("Episode 130", flag.getEpisodes().get(133).getName());

        flag.setEpisodes(input);
        assertEquals(134, flag.getEpisodes().size());
    }

    @Test
    public void aLaterBatchUsesExistingEpisodesAfterTheyHaveChanged() {
        Flag flag = new Flag();
        String input = "Intro$" + SHARED + manyEpisodes();
        flag.setEpisodes(input);
        Episode previous = flag.getEpisodes().get(0);
        previous.setName("Renamed");

        flag.setEpisodes(input);
        assertEquals(132, flag.getEpisodes().size());
        assertSame(previous, flag.getEpisodes().get(0));
        assertEquals("Renamed", previous.getName());
        assertEquals("Intro", flag.getEpisodes().get(131).getName());
        assertEquals(SHARED, flag.getEpisodes().get(131).getUrl());
    }

    @Test
    public void longBatchesUseAnIndexWhileShortOnesKeepTheOriginalCheck() throws Exception {
        Path file = Path.of("src/main/java/com/fongmi/android/tv/bean/Flag.java");
        String source = Files.readString(Files.isRegularFile(file) ? file : Path.of("app").resolve(file));
        int start = source.indexOf("public void setEpisodes(String url)");
        int end = source.indexOf("private String[] splitEpisodes", start);
        assertTrue(start >= 0 && end > start);
        String body = source.substring(start, end);
        int index = body.indexOf("urls.length >= EPISODE_INDEX_MIN ? new HashSet<>(items) : null");
        int loop = body.indexOf("for (int i = 0;");
        assertTrue("only long batches build a new local index before the loop", index >= 0 && index < loop);
        assertTrue("short lists still use the list's comparison", body.contains("seen == null ? !items.contains(episode) : seen.add(episode)"));
    }

    private static String manyEpisodes() {
        StringBuilder out = new StringBuilder();
        for (int i = 1; i <= 130; i++) {
            out.append("#Episode ").append(i).append("$https://example.test/episode/").append(i);
        }
        return out.toString();
    }
}
