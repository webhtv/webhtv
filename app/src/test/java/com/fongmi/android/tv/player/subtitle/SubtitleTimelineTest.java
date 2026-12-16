package com.fongmi.android.tv.player.subtitle;

import com.fongmi.android.tv.player.subtitle.SubtitleTimeline.Cue;
import com.fongmi.android.tv.player.subtitle.SubtitleTimeline.Row;

import org.junit.Test;

import java.util.List;

import static com.fongmi.android.tv.player.subtitle.SubtitleTimeline.currentIndex;
import static com.fongmi.android.tv.player.subtitle.SubtitleTimeline.filter;
import static com.fongmi.android.tv.player.subtitle.SubtitleTimeline.merge;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertThrows;
import static org.junit.Assert.assertTrue;

public class SubtitleTimelineTest {

    @Test
    public void pairsOnlyEqualStartsInStableOrderWithoutChangingInputs() {
        Cue first = new Cue(100, 500, "A");
        Cue second = new Cue(100, 300, "B");
        Cue last = new Cue(400, 600, "C");
        Cue translated = new Cue(100, 200, "甲");
        Cue other = new Cue(101, 300, "乙");

        List<Row> rows = merge(List.of(last, first, second), List.of(other, translated));

        assertEquals(List.of(new Row(first, translated), new Row(second, null),
                new Row(null, other), new Row(last, null)), rows);
        assertEquals(101, rows.get(2).startMs());
        assertThrows(IllegalArgumentException.class, () -> new Row(null, null));
    }

    @Test
    public void usesEitherTrackWithExclusiveEndsAndRestoresPreviousOverlap() {
        Cue title = new Cue(100, 200, "Title");
        Cue translation = new Cue(100, 800, "标题");
        Cue dialogue = new Cue(300, 400, "Dialogue");
        List<Row> rows = merge(List.of(title, dialogue), List.of(translation, new Cue(900, 1000, "完")));

        assertEquals(-1, currentIndex(List.of(), 100));
        assertEquals(-1, currentIndex(rows, 99));
        assertEquals(0, currentIndex(rows, 100));
        assertTrue(rows.get(0).active(200));
        assertEquals(1, currentIndex(rows, 300));
        assertEquals(0, currentIndex(rows, 400));
        assertFalse(rows.get(0).active(800));
        assertEquals(-1, currentIndex(rows, 850));
        assertEquals(2, currentIndex(rows, 900));
        assertEquals(-1, currentIndex(rows, 1000));
    }

    @Test
    public void filterMatchesEitherColumnWithoutLosingTheOtherOrClosingGaps() {
        List<Row> rows = merge(List.of(new Cue(0, 100, "Hi\nthere")),
                List.of(new Cue(0, 200, "Bonjour"), new Cue(500, 700, "HI")));

        assertEquals(rows, filter(rows, " hi "));
        assertEquals(rows, filter(rows, "  "));
        assertEquals(List.of(rows.get(0)), filter(rows, "THERE"));
        assertEquals(List.of(rows.get(0)), filter(rows, "bONj"));
        assertTrue(filter(rows, "missing").isEmpty());
        assertEquals(-1, currentIndex(filter(rows, "bonjour"), 500));
    }
}
