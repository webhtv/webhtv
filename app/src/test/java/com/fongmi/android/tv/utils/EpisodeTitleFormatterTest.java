package com.fongmi.android.tv.utils;

import org.junit.Test;

import static org.junit.Assert.assertEquals;

public class EpisodeTitleFormatterTest {

    @Test
    public void extractFileSizeSupportsCloudDriveNames() {
        assertEquals("[5.37G]", EpisodeTitleFormatter.extractFileSize("[5.37G] 01.mkv"));
        assertEquals("【850MB】", EpisodeTitleFormatter.extractFileSize("【850MB】第02集"));
        assertEquals("(1.2TB)", EpisodeTitleFormatter.extractFileSize("(1.2 TB) Episode 03"));
        assertEquals("696.68M", EpisodeTitleFormatter.extractFileSize("第04集 696.68M.mp4"));
        assertEquals("[44.01G]", EpisodeTitleFormatter.extractFileSize("[我不是药神 2018 Dying to survive][原盘国语简体字幕花絮][44.01G].iso"));
    }

    @Test
    public void removeFileSizesCleansProviderPrefixAndFilenameSuffix() {
        assertEquals(
                "[我不是药神 2018 Dying to survive][原盘国语简体字幕花絮].iso",
                EpisodeTitleFormatter.removeFileSizes("[44.01GB] [我不是药神 2018 Dying to survive][原盘国语简体字幕花絮][44.01G].iso"));
        assertEquals(
                "Movie Name - Part.mkv",
                EpisodeTitleFormatter.removeFileSizes("Movie Name - [5G] Part.mkv"));
    }

    @Test
    public void extractFileSizeIgnoresCommonResolutionTokens() {
        assertEquals("", EpisodeTitleFormatter.extractFileSize("4K 1080P 第01集"));
        assertEquals("", EpisodeTitleFormatter.extractFileSize("2160p HDR 第02集"));
    }

    @Test
    public void withSourceFileSizePrefixesScrapedTitleWhenEnabled() {
        String title = EpisodeTitleFormatter.formatTmdbTitle(1, "相遇");
        assertEquals("[5.37G] 1. 相遇", EpisodeTitleFormatter.withSourceFileSize("[5.37G] 01.mkv", title, true));
    }

    @Test
    public void formatTmdbTitleKeepsFileSizeOutOfCleanTitle() {
        String title = EpisodeTitleFormatter.formatTmdbTitle("274", "[905.83MB] 274.mkv", "夸克原画");
        assertEquals("274. 夸克原画", title);
        assertEquals("[905.83MB] 274. 夸克原画", EpisodeTitleFormatter.withSourceFileSize("[905.83MB] 274.mkv", title, true));
    }

    @Test
    public void formatTmdbTitleUsesTmdbTitleWhenLabelIsMissing() {
        assertEquals("相遇", EpisodeTitleFormatter.formatTmdbTitle(null, "[5.37G] 01.mkv", "相遇"));
    }

    @Test
    public void withSourceFileSizeRespectsSwitchAndAvoidsDuplicates() {
        assertEquals("1. 相遇", EpisodeTitleFormatter.withSourceFileSize("[5.37G] 01.mkv", "1. 相遇", false));
        assertEquals("[5.37G] 1. 相遇", EpisodeTitleFormatter.withSourceFileSize("[5.37G] 01.mkv", "[5.37G] 1. 相遇", true));
    }

    @Test
    public void missingTmdbTitleKeepsSourceFilenameInsteadOfEpisodeNumber() {
        String sourceName = "[5.37G] 第1期下 旅行综艺.1080p.mkv";
        for (String title : new String[]{null, "", "   "}) {
            assertEquals(sourceName, EpisodeTitleFormatter.formatTmdbTitle("1", sourceName, title));
            assertEquals(sourceName, EpisodeTitleFormatter.formatTmdbTitle("1", sourceName, title, true));
            assertEquals(sourceName, EpisodeTitleFormatter.formatTmdbTitle("1", sourceName, title, false));
        }
    }

    @Test
    public void absentFilenameDoesNotInventOneFromEpisodeNumber() {
        assertEquals("", EpisodeTitleFormatter.formatTmdbTitle("1", null, ""));
        assertEquals("", EpisodeTitleFormatter.formatTmdbTitle("1", "", "", true));
        assertEquals("", EpisodeTitleFormatter.formatTmdbTitle("1", "", "", false));
    }

    @Test
    public void sourceFilenameFallbackDoesNotDuplicateFileSize() {
        String sourceName = "[5.37G] 第1期下 旅行综艺.1080p.mkv";
        String title = EpisodeTitleFormatter.formatTmdbTitle("1", sourceName, "", true);
        assertEquals(sourceName, EpisodeTitleFormatter.withSourceFileSize(sourceName, title, true));
    }

    @Test
    public void matchedTitleStillRespectsScrapedNameSwitch() {
        String sourceName = "[5.37G] 第1期下 旅行综艺.1080p.mkv";
        assertEquals("第1期下：启程", EpisodeTitleFormatter.formatTmdbTitle("2", sourceName, "第1期下：启程", true));
        assertEquals(sourceName, EpisodeTitleFormatter.formatTmdbTitle("2", sourceName, "第1期下：启程", false));
    }

    @Test
    public void varietyIssueDateAndVariantTitlesDoNotGainTmdbOrdinalPrefixes() {
        for (String title : new String[]{"第1期下：神秘的热带雨林", "第一期（上）：启程", "第1期加更：幕后故事",
                "20261011：旅行日记", "2026-10-11", "纯享版：歌曲", "第三期純享版：歌曲"}) {
            assertEquals(title, EpisodeTitleFormatter.formatTmdbTitle(2, title));
            assertEquals(title, EpisodeTitleFormatter.formatTmdbTitle("2", "source", title, true));
        }
    }

    @Test
    public void sourceVarietyEvidenceSuppressesOrdinalWhenOfficialTitleHasNoIssueLabel() {
        assertEquals("神秘的热带雨林", EpisodeTitleFormatter.formatTmdbTitle("2",
                "[10.98G] 20261011 第1期下：源文件名", "神秘的热带雨林", true));
        assertEquals("旅行日记", EpisodeTitleFormatter.formatTmdbTitle("8", "20261011", "旅行日记", true));
    }

    @Test
    public void ordinaryEpisodeNumbersAndUnmatchedFilenamesStayUnchanged() {
        assertEquals("2. 青丘脚下", EpisodeTitleFormatter.formatTmdbTitle(2, "青丘脚下"));
        assertEquals("2. 纯享受生活", EpisodeTitleFormatter.formatTmdbTitle("2", "第2集", "纯享受生活", true));
        assertEquals("2. 剧情", EpisodeTitleFormatter.formatTmdbTitle("2", "S01E02.2026-10-11.mkv", "剧情", true));
        String raw = "[10.98G] 20261011 第1期下：源文件名";
        assertEquals(raw, EpisodeTitleFormatter.formatTmdbTitle("2", raw, "", true));
        assertEquals(raw, EpisodeTitleFormatter.formatTmdbTitle("2", raw, "第1期下：官方名", false));
    }

    @Test
    public void buildPlaybackTitleAppendsCurrentEpisode() {
        assertEquals("三体 第2集", EpisodeTitleFormatter.buildPlaybackTitle("三体", "第2集"));
        assertEquals("第2集", EpisodeTitleFormatter.buildPlaybackTitle("", "第2集"));
        assertEquals("三体", EpisodeTitleFormatter.buildPlaybackTitle("三体", ""));
        assertEquals("三体", EpisodeTitleFormatter.buildPlaybackTitle("三体", "三体"));
    }
}
