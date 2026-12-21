package com.fongmi.android.tv.bean;

import org.junit.Test;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Locale;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

public class FlagEpisodeTitleTest {

    @Test
    public void namedBlankAndMissingLabelsKeepTheirDistinctBehavior() {
        Locale previous = Locale.getDefault();
        Locale locale = Locale.forLanguageTag("ar");
        try {
            Locale.setDefault(locale);
            Flag flag = new Flag();
            flag.setEpisodes("  Pilot  $https://example.test/a$tail# $https://example.test/b"
                    + "#$https://example.test/c#https://example.test/d");
            assertEquals(List.of("Pilot", "", String.format(locale, "%02d", 3), String.format(locale, "%02d", 4)),
                    flag.getEpisodes().stream().map(Episode::getName).toList());
            assertEquals(List.of("https://example.test/a$tail", "https://example.test/b",
                            "https://example.test/c", "https://example.test/d"),
                    flag.getEpisodes().stream().map(Episode::getUrl).toList());
        } finally {
            Locale.setDefault(previous);
        }
    }

    @Test
    public void preservesOrderExactDuplicateFilteringAndBracketedSeparator() {
        Flag flag = new Flag();
        flag.setEpisodes("Intro$https://example.test/[a#b]#Intro$https://example.test/[a#b]"
                + "#Different$https://example.test/[a#b]#Final$https://example.test/z");
        assertEquals(List.of("Intro", "Different", "Final"),
                flag.getEpisodes().stream().map(Episode::getName).toList());
        assertEquals("https://example.test/[a#b]", flag.getEpisodes().get(0).getUrl());
    }

    @Test
    public void defaultNumberIsOnlyComputedOnTheUntitledBranch() throws Exception {
        Path file = Path.of("src/main/java/com/fongmi/android/tv/bean/Flag.java");
        String source = Files.readString(Files.isRegularFile(file) ? file : Path.of("app").resolve(file));
        int start = source.indexOf("public void setEpisodes(String url)");
        int next = source.indexOf("private String[] splitEpisodes", start);
        assertTrue(start >= 0 && next > start);
        String body = source.substring(start, next);
        int format = body.indexOf("String.format(Locale.getDefault(),");
        int explicit = body.indexOf("split.length > 1 && !split[0].isEmpty()");
        assertTrue("an explicit title must skip formatting the unused number",
                explicit >= 0 && format > explicit && body.substring(explicit, format).contains("? split[0].trim() :"));
    }
}
