package com.fongmi.android.tv.ui.helper;

import org.junit.Test;

import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.junit.Assert.*;

public class TmdbEpisodeManualMatchTest {
    private static TmdbEpisodeManualMatch.Anchor anchor(int index, String name, int season, int episode, boolean spread) {
        return new TmdbEpisodeManualMatch.Anchor(index, name, season, episode, spread);
    }

    private static TmdbEpisodeManualMatch.Target target(int season, int episode) {
        return new TmdbEpisodeManualMatch.Target(season, episode);
    }

    @Test public void spreadLeavesEarlierCardsUntouched() {
        var groups = TmdbEpisodeManualMatch.groups(List.of("one", "two", "three", "four", "five"));
        var result = TmdbEpisodeManualMatch.resolve(groups, List.of(anchor(2, "three", 1, 6, true)), Map.of(1, 12));
        assertFalse(result.containsKey(0));
        assertFalse(result.containsKey(1));
        assertEquals(target(1, 6), result.get(2));
        assertEquals(target(1, 8), result.get(4));
    }

    @Test public void nextAnchorTakesOverAndSingleStopsSpread() {
        var groups = TmdbEpisodeManualMatch.groups(List.of("a", "b", "c", "d", "e"));
        var result = TmdbEpisodeManualMatch.resolve(groups, List.of(anchor(0, "a", 1, 2, true), anchor(2, "c", 2, 4, false)), Map.of(1, 8, 2, 8));
        assertEquals(target(1, 3), result.get(1));
        assertEquals(target(2, 4), result.get(2));
        assertFalse(result.containsKey(3));
    }

    @Test public void spreadCrossesSeasonBoundaryInSourceOrder() {
        var groups = TmdbEpisodeManualMatch.groups(List.of("a", "b", "c", "d"));
        var result = TmdbEpisodeManualMatch.resolve(groups, List.of(anchor(0, "a", 1, 3, true)), Map.of(1, 4, 2, 3));
        assertEquals(target(1, 4), result.get(1));
        assertEquals(target(2, 1), result.get(2));
        assertEquals(target(2, 2), result.get(3));
    }

    @Test public void missingCountStopsWithoutInventingEpisodeNumbers() {
        var groups = TmdbEpisodeManualMatch.groups(List.of("a", "b", "c"));
        assertEquals(Map.of(0, target(1, 3)), TmdbEpisodeManualMatch.resolve(groups, List.of(anchor(0, "a", 1, 3, true)), Map.of()));
        assertEquals(Map.of(0, target(1, 3)), TmdbEpisodeManualMatch.resolve(groups, List.of(anchor(0, "a", 1, 3, true)), Map.of(1, 0, 2, 3)));
    }

    @Test public void specialSeasonZeroAdvancesToNextKnownSeason() {
        var groups = TmdbEpisodeManualMatch.groups(List.of("special", "regular"));
        var result = TmdbEpisodeManualMatch.resolve(groups, List.of(anchor(0, "special", 0, 1, true)), Map.of(0, 1, 1, 2));
        assertEquals(target(1, 1), result.get(1));
    }

    @Test public void groupVersionsShareOneTargetAndAdvanceOnlyOnce() {
        var first = new TmdbEpisodeManualMatch.Group(List.of(new TmdbEpisodeManualMatch.Source(0, "first"), new TmdbEpisodeManualMatch.Source(1, "first")));
        var second = new TmdbEpisodeManualMatch.Group(List.of(new TmdbEpisodeManualMatch.Source(2, "second")));
        var result = TmdbEpisodeManualMatch.resolve(List.of(first, second), List.of(anchor(1, "first", 2, 5, true)), Map.of(2, 8));
        assertEquals(target(2, 5), result.get(0));
        assertEquals(target(2, 5), result.get(1));
        assertEquals(target(2, 6), result.get(2));
    }

    @Test public void duplicateTargetsCoexistWithoutDroppingCards() {
        var groups = TmdbEpisodeManualMatch.groups(List.of("a", "b", "c"));
        var result = TmdbEpisodeManualMatch.resolve(groups, List.of(anchor(0, "a", 1, 1, false), anchor(2, "c", 1, 1, false)), Map.of(1, 3));
        assertEquals(2, result.size());
        assertEquals(Set.of(0, 2), TmdbEpisodeManualMatch.duplicateIndexes(result));
    }

    @Test public void reorderedSourceRelocatesByUniqueName() {
        var groups = TmdbEpisodeManualMatch.groups(List.of("b", "c", "a"));
        var moved = TmdbEpisodeManualMatch.relocate(groups, List.of(anchor(0, "a", 1, 2, true)));
        assertEquals(2, moved.anchors().get(0).sourceIndex());
        assertTrue(moved.droppedIndexes().isEmpty());
    }

    @Test public void vanishedAndAmbiguousSourcesAreReportedNotGuessed() {
        var groups = TmdbEpisodeManualMatch.groups(List.of("x", "same", "same"));
        var moved = TmdbEpisodeManualMatch.relocate(groups, List.of(anchor(0, "gone", 1, 1, true), anchor(6, "same", 1, 2, true)));
        assertTrue(moved.anchors().isEmpty());
        assertEquals(Set.of(0, 6), moved.droppedIndexes());
    }

    @Test public void staleIndexCannotBindDifferentName() {
        var groups = TmdbEpisodeManualMatch.groups(List.of("new", "a"));
        var result = TmdbEpisodeManualMatch.resolve(groups, List.of(anchor(0, "a", 1, 4, false)), Map.of(1, 5));
        assertEquals(Map.of(1, target(1, 4)), result);
    }

    @Test public void laterAnchorForSameGroupWins() {
        var groups = TmdbEpisodeManualMatch.groups(List.of("a", "b"));
        var result = TmdbEpisodeManualMatch.resolve(groups, List.of(anchor(0, "a", 1, 1, true), anchor(0, "a", 2, 5, false)), Map.of(1, 5, 2, 8));
        assertEquals(Map.of(0, target(2, 5)), result);
    }

    @Test public void invalidTargetIsRejectedWhenCountIsKnown() {
        var groups = TmdbEpisodeManualMatch.groups(List.of("a"));
        assertTrue(TmdbEpisodeManualMatch.resolve(groups, List.of(anchor(0, "a", 1, 5, false)), Map.of(1, 3)).isEmpty());
        assertTrue(TmdbEpisodeManualMatch.resolve(groups, List.of(anchor(0, "a", -1, 1, false)), Map.of()).isEmpty());
    }

    @Test public void noNumericSourceNameStillHasAnExplicitManualTarget() {
        var groups = TmdbEpisodeManualMatch.groups(List.of("正片", "幕后"));
        assertEquals(target(2, 7), TmdbEpisodeManualMatch.resolve(groups, List.of(anchor(0, "正片", 2, 7, false)), Map.of(2, 10)).get(0));
    }

    @Test public void varietyClassificationOnlyUsesGenres() {
        assertTrue(TmdbEpisodeManualMatch.isVariety(List.of("Reality")));
        assertTrue(TmdbEpisodeManualMatch.isVariety(List.of("真人秀")));
        assertTrue(TmdbEpisodeManualMatch.isVariety(List.of("脫口秀")));
        assertFalse(TmdbEpisodeManualMatch.isVariety(List.of("Drama", "第十期")));
    }
}
