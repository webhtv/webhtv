package com.fongmi.android.tv.bean;

import android.app.Application;

import com.google.gson.Gson;

import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;

import java.util.List;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = 28, application = Application.class)
public class FlagMergeEpisodesTest {
    @Test
    public void normalMergeRetainsSelectedObjectAndPosition() {
        checkMerge(false);
    }

    @Test
    public void reverseMergeRetainsSelectedObjectAndRecomputesPosition() {
        checkMerge(true);
    }

    private void checkMerge(boolean reverse) {
        var first = episode("first", "url1");
        var selected = episode("current", "url2");
        var third = episode("third", "url3");
        var sameName = episode("current", "url4");
        var flag = new Flag();
        flag.getEpisodes().addAll(List.of(first, selected));
        flag.toggle(true, selected);
        flag.mergeEpisodes(List.of(episode("current", "url2"), third, sameName, episode("third", "url3")), reverse);
        assertEquals(reverse ? List.of(sameName, third, first, selected) : List.of(first, selected, third, sameName), flag.getEpisodes());
        assertEquals(reverse ? 3 : 1, flag.getPosition());
        assertSame(selected, flag.getEpisodes().get(flag.getPosition()));
        assertTrue(selected.isSelected());
        assertFalse(first.isSelected());
        assertFalse(third.isSelected());
        assertFalse(sameName.isSelected());
    }

    @Test
    public void duplicateOnlyMergeDoesNotReplaceSelectedObject() {
        var selected = episode("current", "url");
        var flag = new Flag();
        flag.getEpisodes().add(selected);
        flag.toggle(true, selected);
        flag.mergeEpisodes(List.of(episode("current", "url")), true);
        assertEquals(1, flag.getEpisodes().size());
        assertSame(selected, flag.getEpisodes().get(0));
        assertEquals(0, flag.getPosition());
        assertTrue(selected.isSelected());
    }

    @Test
    public void absentOrInvalidPositionDoesNotFabricateSelection() {
        for (int position : new int[]{-1, -2, 2, 9}) {
            var first = episode("first", "url1");
            var second = episode("second", "url2");
            var flag = new Flag();
            flag.getEpisodes().add(first);
            flag.setPosition(position);
            flag.mergeEpisodes(List.of(second), true);
            assertEquals(position, flag.getPosition());
            assertFalse(first.isSelected());
            assertFalse(second.isSelected());
        }
    }

    @Test
    public void mergeRetainsSelectedSecondEqualObjectByIdentity() {
        for (boolean reverse : new boolean[]{false, true}) {
            var first = episode("equal", "url");
            var selected = episode("equal", "url");
            var added = episode("new", "url2");
            var flag = new Flag();
            flag.getEpisodes().addAll(List.of(first, selected));
            flag.toggle(true, selected);
            flag.mergeEpisodes(List.of(added), reverse);
            assertEquals(reverse ? 2 : 1, flag.getPosition());
            assertSame(selected, flag.getEpisodes().get(flag.getPosition()));
            assertTrue(selected.isSelected());
            assertFalse(first.isSelected());
        }
    }

    @Test
    public void invalidPositionReachedByGrowthRemainsUnselected() {
        for (boolean reverse : new boolean[]{false, true}) {
            var first = episode("first", "url1");
            var added = episode("added", "url2");
            var flag = new Flag();
            flag.getEpisodes().add(first);
            flag.setPosition(1);
            flag.mergeEpisodes(List.of(added), reverse);
            assertEquals(-1, flag.getPosition());
            assertFalse(first.isSelected());
            assertFalse(added.isSelected());
        }
    }

    @Test
    public void emptyMergeKeepsPositionAndSelection() {
        var current = episode("current", "url");
        var flag = new Flag();
        flag.getEpisodes().add(current);
        flag.toggle(true, current);
        flag.mergeEpisodes(List.of(), true);
        assertSame(current, flag.getEpisodes().get(0));
        assertEquals(0, flag.getPosition());
        assertTrue(current.isSelected());
    }

    @Test
    public void rawPlaybackDetailsNormalizeLegacyAndStructuredFlags() {
        var legacy = new Vod();
        legacy.setPlayFrom("line");
        legacy.setPlayUrl("first$https://example.test/1#second$https://example.test/2");
        legacy.setFlags();
        assertEquals(1, legacy.getFlags().size());
        assertEquals("line", legacy.getFlags().get(0).getFlag());
        assertEquals(2, legacy.getFlags().get(0).getEpisodes().size());
        assertEquals("https://example.test/2", legacy.getFlags().get(0).getEpisodes().get(1).getUrl());

        var rawFlag = new com.google.gson.JsonObject();
        rawFlag.addProperty("flag", "structured");
        rawFlag.addProperty("urls", "first$https://example.test/1#second$https://example.test/2");
        var structured = new Vod();
        structured.setFlags(List.of(new Gson().fromJson(rawFlag, Flag.class)));
        structured.setFlags();
        assertEquals("structured", structured.getFlags().get(0).getFlag());
        assertEquals(2, structured.getFlags().get(0).getEpisodes().size());
        assertEquals("https://example.test/1", structured.getFlags().get(0).getEpisodes().get(0).getUrl());
        assertTrue(new Vod().setFlags().getFlags().isEmpty());
    }

    private Episode episode(String name, String url) {
        var json = new com.google.gson.JsonObject();
        json.addProperty("name", name);
        json.addProperty("url", url);
        return new Gson().fromJson(json, Episode.class);
    }
}
