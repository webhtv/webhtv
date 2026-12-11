package com.fongmi.android.tv.ui.helper;

import com.fongmi.android.tv.bean.Episode;
import com.fongmi.android.tv.bean.TmdbEpisode;

import org.junit.Test;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

public class TmdbEpisodeMatcherTest {

    @Test
    public void allowsMatchedSourceEpisodeTitle() {
        Episode episode = Episode.create("106. 六圣紫霄议封神", "http://example.test/106");
        TmdbEpisode tmdbEpisode = new TmdbEpisode(106, "六圣紫霄议封神", "", "", "", 0, 0);

        assertTrue(TmdbEpisodeMatcher.shouldApply(episode, tmdbEpisode, 106));
    }

    @Test
    public void allowsDifferentSourceEpisodeTitleForSameNumber() {
        Episode episode = Episode.create("106. 通天宫中通天抗压", "http://example.test/106");
        TmdbEpisode tmdbEpisode = new TmdbEpisode(106, "六圣紫霄议封神", "", "", "", 0, 0);

        assertTrue(TmdbEpisodeMatcher.shouldApply(episode, tmdbEpisode, 106));
    }

    @Test
    public void allowsNumberOnlySourceEpisodeName() {
        Episode episode = Episode.create("第106集", "http://example.test/106");
        TmdbEpisode tmdbEpisode = new TmdbEpisode(106, "六圣紫霄议封神", "", "", "", 0, 0);

        assertTrue(TmdbEpisodeMatcher.shouldApply(episode, tmdbEpisode, 106));
    }

    @Test
    public void allowsNumberOnlyReleaseNameWithSourceTags() {
        Episode episode = Episode.create("[1.08G] S01E03.2026.2160p.WEB-DL.H265.10bit", "http://example.test/3");
        TmdbEpisode tmdbEpisode = new TmdbEpisode(3, "雷修远看似在帮助小棒槌", "", "", "", 0, 0);

        assertTrue(TmdbEpisodeMatcher.shouldApply(episode, tmdbEpisode, 3));
    }

    @Test
    public void ignoresFileSizeWhenItMatchesEpisodeNumber() {
        Episode episode = Episode.create("[1.41G] S01E01.2026.2160p.WEB-DL.H265.10bit", "http://example.test/1");
        TmdbEpisode tmdbEpisode = new TmdbEpisode(1, "青丘脚下", "", "", "", 0, 0);

        assertEquals(1, episode.getNumber());
        assertTrue(TmdbEpisodeMatcher.shouldApply(episode, tmdbEpisode, 1));
    }

    @Test
    public void appliesStandardSeasonEpisodeReleaseNamesByNumber() {
        Episode episode21 = Episode.create("[1.14G] S01E21.2026.2160p.WEB-DL.H265.10bit", "http://example.test/21");
        Episode episode22 = Episode.create("[1.22G] S01E22.2026.2160p.WEB-DL.H265.10bit", "http://example.test/22");

        assertEquals(21, episode21.getNumber());
        assertEquals(22, episode22.getNumber());
        assertTrue(TmdbEpisodeMatcher.shouldApply(episode21, new TmdbEpisode(21, "妙青重伤众人为其招灵", "", "", "https://image.test/21.jpg", 0, 0), 21));
        assertTrue(TmdbEpisodeMatcher.shouldApply(episode22, new TmdbEpisode(22, "修远黎非入翠玄小屋", "", "", "https://image.test/22.jpg", 0, 0), 22));
    }

    @Test
    public void allowsUnderscoreSeparatedQualitySuffix() {
        Episode episode = Episode.create("85_4K.mp4", "http://example.test/85");
        TmdbEpisode tmdbEpisode = new TmdbEpisode(85, "Episode 85", "", "", "", 0, 0);

        assertEquals(85, episode.getNumber());
        assertTrue(TmdbEpisodeMatcher.shouldApply(episode, tmdbEpisode, 85));
    }

    @Test
    public void rejectsWhenSourceEpisodeNumberDoesNotMatchTmdbEpisodeNumber() {
        Episode episode = Episode.create("11. 啪啪鹿鸣上分！太子认出她", "http://example.test/11");
        TmdbEpisode tmdbEpisode = new TmdbEpisode(12, "诀爱！郦主烧信烧", "", "", "", 0, 0);

        assertEquals(11, episode.getNumber());
        assertFalse(TmdbEpisodeMatcher.shouldApply(episode, tmdbEpisode, 11));
    }

    @Test
    public void rejectsWhenTmdbEpisodeIsNull() {
        Episode episode = Episode.create("12. 诀爱！郦主烧信烧", "http://example.test/12");

        assertEquals(12, episode.getNumber());
        assertFalse(TmdbEpisodeMatcher.shouldApply(episode, null, 12));
    }

    @Test
    public void rejectsWhenSourceEpisodeHasNoNumber() {
        // 无法提取集号的文件名（如 "正片"、"00.mp4"、"trailer"）不应该匹配 TMDB 数据
        // 避免按位置错配（如 00.mp4 被匹配到 E18）
        Episode episode = Episode.create("正片", "http://example.test/1");
        TmdbEpisode tmdbEpisode = new TmdbEpisode(1, "青丘脚下", "", "", "", 0, 0);

        assertEquals(-1, episode.getNumber());
        assertFalse(TmdbEpisodeMatcher.shouldApply(episode, tmdbEpisode, 1));
    }

    @Test
    public void allowsOnlyExplicitlyMarkedCrossSeasonMapping() {
        Episode episode = Episode.create("11", "http://example.test/11");
        TmdbEpisode tmdbEpisode = new TmdbEpisode(1, "Season 2 Episode 1", "", "", "", 0, 0, 0, 2);

        assertFalse(TmdbEpisodeMatcher.shouldApply(episode, tmdbEpisode, 1));
        assertTrue(TmdbEpisodeMatcher.shouldApplyMapped(episode, tmdbEpisode, 2, 1));
        episode.setMappedTmdbEpisode(tmdbEpisode);
        assertTrue(TmdbEpisodeMatcher.shouldApply(episode, tmdbEpisode, 1));
        assertFalse(TmdbEpisodeMatcher.shouldApply(episode, new TmdbEpisode(1, "Other", "", "", "", 0, 0, 0, 2), 1));
    }

    @Test
    public void mappedEpisodeMustMatchExpectedTmdbSeason() {
        Episode episode = Episode.create("11", "http://example.test/11");
        TmdbEpisode seasonTwoEpisode = new TmdbEpisode(1, "Season 2 Episode 1", "", "", "", 0, 0, 0, 2);
        TmdbEpisode wrongSeasonEpisode = new TmdbEpisode(1, "Season 1 Episode 1", "", "", "", 0, 0, 0, 1);

        assertTrue(TmdbEpisodeMatcher.shouldApplyMapped(episode, seasonTwoEpisode, 2, 1));
        assertFalse(TmdbEpisodeMatcher.shouldApplyMapped(episode, wrongSeasonEpisode, 2, 1));
    }

    @Test
    public void rejectsScreenshotLowerPartBoundToUpperPartAcrossAutomaticPaths() {
        Episode source = Episode.create("[10.98G] 20261011 第1期下：目击狼人杀升级，小白安宇猜词再共脑", "https://example.test/lower");
        TmdbEpisode upper = new TmdbEpisode(1, "第1期上：看见蔚蓝生机", "2026-10-10", "", "", 0, 0);
        assertEquals(1, source.getNumber());
        assertFalse(TmdbEpisodeMatcher.shouldApply(source, upper));
        assertFalse(TmdbEpisodeMatcher.shouldApply(source, upper, 1));
        assertFalse(TmdbEpisodeMatcher.shouldApplyAutomatic(source, upper, 1));
        assertFalse(TmdbEpisodeMatcher.shouldApplyMapped(source, upper, 1, 1));
        assertFalse(TmdbEpisodeMatcher.shouldApply(source, 1, upper.getTitle()));
    }

    @Test
    public void preservesSamePartAndManualOverridesWithoutGuessingANewEpisodeNumber() {
        Episode source = Episode.create("[10.98G] 20261011 第1期下：源站简介", "https://example.test/lower");
        TmdbEpisode lower = new TmdbEpisode(1, "第1期下：不同的官方标题", "2026-10-11", "", "", 0, 0);
        assertTrue(TmdbEpisodeMatcher.shouldApplyAutomatic(source, lower, 1));
        assertTrue(TmdbEpisodeMatcher.shouldApply(source, 1, lower.getTitle()));
        TmdbEpisode actualLower = new TmdbEpisode(2, "第1期下：不同的官方标题", "2026-10-11", "", "", 0, 0);
        assertFalse(TmdbEpisodeMatcher.shouldApplyAutomatic(source, actualLower, 2));
        source.setManualTmdbEpisode(actualLower, false);
        assertTrue(TmdbEpisodeMatcher.shouldApply(source, actualLower));
        assertTrue(TmdbEpisodeMatcher.shouldApply(source, actualLower, 2));
        TmdbEpisode explicit = new TmdbEpisode(1, "第1期上：用户明确指定", "", "", "", 0, 0);
        source.setManualTmdbEpisode(explicit, false);
        assertTrue(TmdbEpisodeMatcher.shouldApply(source, explicit));
        assertFalse(TmdbEpisodeMatcher.shouldApplyAutomatic(source, explicit, 1));
    }

    @Test
    public void rejectsDifferentVarietyTracksAndUnknownSplitParts() {
        for (String[] labels : new String[][] {
                {"第1期下：源标题", "第1期：完整版"},
                {"第1期：源标题", "第1期上：官方标题"},
                {"第1期加更：源标题", "第1期正片：官方标题"},
                {"第1期纯享：源标题", "第1期加更：官方标题"},
                {"第1期下：源标题", "第2期下：官方标题"},
                {"第1期预告：源标题", "第1期：官方标题"}}) {
            Episode source = Episode.create(labels[0], "https://example.test/1");
            TmdbEpisode target = new TmdbEpisode(1, labels[1], "", "", "", 0, 0);
            assertFalse(labels[0] + " -> " + labels[1], TmdbEpisodeMatcher.shouldApplyAutomatic(source, target, 1));
            assertFalse(labels[0] + " -> " + labels[1], TmdbEpisodeMatcher.shouldApply(source, 1, labels[1]));
        }
    }

    @Test
    public void handlesAsciiColonTraditionalLabelsAndPlotWordsWithoutTrackConfusion() {
        Episode source = Episode.create("第１期（下）: 源站标题", "https://example.test/1");
        assertFalse(TmdbEpisodeMatcher.shouldApplyAutomatic(source,
                new TmdbEpisode(1, "第1期（上）：官方标题", "", "", "", 0, 0), 1));
        Episode extra = Episode.create("第一期加更：源标题", "https://example.test/extra");
        assertTrue(TmdbEpisodeMatcher.shouldApplyAutomatic(extra,
                new TmdbEpisode(1, "第1期加更: 官方标题", "", "", "", 0, 0), 1));
        Episode drama = Episode.create("第1集：一路向下", "https://example.test/drama");
        assertTrue(TmdbEpisodeMatcher.shouldApplyAutomatic(drama,
                new TmdbEpisode(1, "第1集：纯享生活", "", "", "", 0, 0), 1));
    }

    @Test
    public void resolvesLowerPartToUniqueSeasonCandidateInsteadOfSourceIssueNumber() {
        Episode source = Episode.create("[10.98G] 20261011 第1期下：目击狼人杀升级，小白安宇猜词再共脑", "https://example.test/lower");
        TmdbEpisode upper = variety(1, "第1期上：看见蔚蓝生机", "2026-10-10", 4);
        TmdbEpisode lower = variety(2, "第1期下：神秘的热带雨林", "2026-10-11", 4);
        assertEquals(lower, TmdbEpisodeMatcher.resolveAutomatic(source, java.util.List.of(upper, lower), 4, 1));
        assertEquals(1, source.getNumber());
        assertEquals("https://example.test/lower", source.getUrl());
        assertFalse(source.isTmdbEpisodeMapped());
        source.setMappedTmdbEpisode(lower);
        assertTrue(TmdbEpisodeMatcher.shouldApply(source, lower));
        assertTrue(TmdbEpisodeMatcher.shouldApply(source, lower, 2));
        assertFalse(TmdbEpisodeMatcher.shouldApply(source, upper, 1));
    }

    @Test
    public void resolvesKnownIssueAndPartWithoutDatesButNeverAcrossSeasons() {
        Episode source = Episode.create("第2期下：源标题", "source");
        TmdbEpisode previous = variety(4, "第2期下：上一季", "", 3);
        TmdbEpisode current = variety(4, "第2期下：当季标题", "", 4);
        assertEquals(current, TmdbEpisodeMatcher.resolveAutomatic(source, java.util.List.of(previous, current), 4, 2));
        assertEquals(null, TmdbEpisodeMatcher.resolveAutomatic(source, java.util.List.of(previous), 4, 2));
        Episode explicit = Episode.create("第3季 第2期下：源标题", "source");
        assertEquals(null, TmdbEpisodeMatcher.resolveAutomatic(explicit, java.util.List.of(current), 4, 2));
    }

    @Test
    public void resolvesDateOnlySourceWhenTheDateIdentifiesOneOrdinaryEpisode() {
        Episode source = Episode.create("20261011", "date-url");
        TmdbEpisode wrong = variety(1, "森林之旅", "2026-10-10", 4);
        TmdbEpisode correct = variety(2, "雨林探索", "2026-10-11", 4);
        assertEquals(correct, TmdbEpisodeMatcher.resolveAutomatic(source, java.util.List.of(wrong, correct), 4, source.getNumber()));
        source.setMappedTmdbEpisode(correct);
        assertTrue(TmdbEpisodeMatcher.shouldApply(source, correct));
        assertTrue(TmdbEpisodeMatcher.shouldApply(source, correct, 2));
        assertTrue(TmdbEpisodeMatcher.shouldApplyAutomatic(source, correct, 2));
        assertEquals("20261011", source.getName());
    }

    @Test
    public void rejectsAmbiguousCandidatesAndDateConflictsRatherThanPickingFirst() {
        Episode source = Episode.create("第1期下", "source");
        TmdbEpisode first = variety(2, "第1期下：A", "2026-10-11", 4);
        TmdbEpisode other = variety(3, "第1期下：B", "2026-10-12", 4);
        assertEquals(null, TmdbEpisodeMatcher.resolveAutomatic(source, java.util.List.of(first, other), 4, 1));
        assertEquals(null, TmdbEpisodeMatcher.resolveAutomatic(source, java.util.List.of(other, first), 4, 1));
        Episode dated = Episode.create("20261011 第1期下", "dated");
        assertEquals(first, TmdbEpisodeMatcher.resolveAutomatic(dated, java.util.List.of(other, first), 4, 1));
        assertEquals(null, TmdbEpisodeMatcher.resolveAutomatic(dated, java.util.List.of(other), 4, 1));
        Episode onlyDate = Episode.create("20261011", "date");
        assertEquals(null, TmdbEpisodeMatcher.resolveAutomatic(onlyDate, java.util.List.of(
                variety(7, "标题A", "2026-10-11", 4), variety(8, "标题B", "2026-10-11", 4)), 4, 7));
    }

    @Test
    public void dateAndIssueNeverOverrideVariantOrPartConflicts() {
        TmdbEpisode regular = variety(2, "第1期下：正片", "2026-10-11", 4);
        for (String label : new String[]{"20261011 第1期加更", "20261011 第1期纯享", "20261011 第1期上", "20261011 第2期下"}) {
            Episode source = Episode.create(label, "source");
            assertEquals(label, null, TmdbEpisodeMatcher.resolveAutomatic(source, java.util.List.of(regular), 4, 2));
        }
        Episode extra = Episode.create("20261012 第1期加更：源标题", "source");
        TmdbEpisode match = variety(30, "第1期加更：官方标题", "2026-10-12", 4);
        assertEquals(match, TmdbEpisodeMatcher.resolveAutomatic(extra, java.util.List.of(regular, match), 4, 1));
    }

    @Test
    public void dateResolvedIssueCanBindDifferentTmdbEpisodeNumberWithoutBeingRejectedOnDisplay() {
        Episode source = Episode.create("20261011 第1期", "source");
        TmdbEpisode target = variety(2, "第2集", "2026-10-11", 4);
        assertEquals(target, TmdbEpisodeMatcher.resolveAutomatic(source, java.util.List.of(target), 4, 1));
        source.setMappedTmdbEpisode(target);
        assertTrue(TmdbEpisodeMatcher.shouldApply(source, target));
        assertTrue(TmdbEpisodeMatcher.shouldApply(source, target, 2));
        assertTrue(TmdbEpisodeMatcher.shouldApplyAutomatic(source, target, 2));
    }

    @Test
    public void keepsOrdinaryEpisodeNumericRulesAndDoesNotInferFromPlaceholderLabels() {
        Episode drama = Episode.create("第1集", "source");
        TmdbEpisode one = variety(1, "青丘脚下", "", 1);
        TmdbEpisode two = variety(2, "别的标题", "", 1);
        assertEquals(one, TmdbEpisodeMatcher.resolveAutomatic(drama, java.util.List.of(two, one), 1, 1));
        assertEquals(null, TmdbEpisodeMatcher.resolveAutomatic(drama, java.util.List.of(two), 1, 1));
        Episode generated = Episode.create("20261011", "generated"); generated.setGeneratedLabel(true);
        assertEquals(null, TmdbEpisodeMatcher.resolveAutomatic(generated,
                java.util.List.of(variety(2, "普通标题", "2026-10-11", 4)), 4, generated.getNumber()));
    }

    private static TmdbEpisode variety(int number, String title, String date, int season) {
        return new TmdbEpisode(number, title, date, "synopsis", "image-" + number, 0, 0, 100 + number, season);
    }

    @Test
    public void rejectsWhenSourceNumberMismatchesTmdb() {
        // 新逻辑：文件名有明确集号时，必须与 TMDB 集号一致才匹配
        // 即使 mappedNumber 说它是第1集，但文件名是"第14集"，就不应该匹配到 TMDB 第1集
        Episode episode14 = Episode.create("第14集", "http://example.test/14");
        TmdbEpisode tmdbS2E1 = new TmdbEpisode(1, "Season 2 Episode 1", "", "", "", 0, 0);

        assertEquals(14, episode14.getNumber());
        // episode.getNumber() (14) != tmdbEpisode.getNumber() (1) → 拒绝匹配
        assertFalse(TmdbEpisodeMatcher.shouldApply(episode14, tmdbS2E1, 1));
    }
}
