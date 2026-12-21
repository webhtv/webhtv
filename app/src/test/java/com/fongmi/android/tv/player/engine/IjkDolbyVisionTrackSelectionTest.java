package com.fongmi.android.tv.player.engine;

import android.app.Application;

import androidx.media3.common.MimeTypes;

import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;

import java.util.List;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = 28, manifest = Config.NONE, application = Application.class)
public class IjkDolbyVisionTrackSelectionTest {

    @Test
    public void switchesFromLowerResDolbyVisionProfile7ElToHigherResHevcBaseLayer() {
        List<IjkSimplePlayer.VideoTrackCandidate> tracks = List.of(
                new IjkSimplePlayer.VideoTrackCandidate(
                        0, MimeTypes.VIDEO_DOLBY_VISION, "dvhe.07.06", 1920, 1080),
                new IjkSimplePlayer.VideoTrackCandidate(
                        1, MimeTypes.VIDEO_H265, "hevc", 3840, 2160));
        assertEquals(1, IjkSimplePlayer.selectPreferredBaseLayerStream(tracks, 0));
        assertEquals(1, IjkSimplePlayer.selectPreferredBaseLayerStream(tracks, -1));
        assertEquals(1, IjkSimplePlayer.selectPreferredBaseLayerStream(tracks, 1));

        List<IjkSimplePlayer.VideoTrackCandidate> dvh1 = List.of(
                new IjkSimplePlayer.VideoTrackCandidate(
                        4, MimeTypes.VIDEO_DOLBY_VISION, "dvh1.07.06", 1920, 1080),
                new IjkSimplePlayer.VideoTrackCandidate(
                        5, MimeTypes.VIDEO_H265, "hevc", 3840, 2160));
        assertEquals(5, IjkSimplePlayer.selectPreferredBaseLayerStream(dvh1, 4));
    }

    @Test
    public void neverAutoSwitchesBetweenOrdinaryHevcTracksByResolution() {
        List<IjkSimplePlayer.VideoTrackCandidate> tracks = List.of(
                new IjkSimplePlayer.VideoTrackCandidate(
                        2, MimeTypes.VIDEO_H265, "hevc", 1920, 1080),
                new IjkSimplePlayer.VideoTrackCandidate(
                        0, MimeTypes.VIDEO_H265, "hevc", 3840, 2160));
        assertEquals(2, IjkSimplePlayer.selectPreferredBaseLayerStream(tracks, 2));
        assertEquals(0, IjkSimplePlayer.selectPreferredBaseLayerStream(tracks, 0));
        assertEquals(-1, IjkSimplePlayer.selectPreferredBaseLayerStream(tracks, -1));
    }

    @Test
    public void ordinaryProfile5AndProfile8TracksAreNotTreatedAsEnhancementLayers() {
        List<IjkSimplePlayer.VideoTrackCandidate> profile5 = List.of(
                new IjkSimplePlayer.VideoTrackCandidate(
                        0, MimeTypes.VIDEO_DOLBY_VISION, "dvhe.05.06", 1920, 1080),
                new IjkSimplePlayer.VideoTrackCandidate(
                        1, MimeTypes.VIDEO_H265, "hevc", 3840, 2160));
        assertEquals(0, IjkSimplePlayer.selectPreferredBaseLayerStream(profile5, 0));
        assertEquals(-1, IjkSimplePlayer.selectPreferredBaseLayerStream(profile5, -1));

        List<IjkSimplePlayer.VideoTrackCandidate> profile8 = List.of(
                new IjkSimplePlayer.VideoTrackCandidate(
                        0, MimeTypes.VIDEO_DOLBY_VISION, "dvhe.08.06", 1920, 1080),
                new IjkSimplePlayer.VideoTrackCandidate(
                        1, MimeTypes.VIDEO_H265, "hevc", 3840, 2160));
        assertEquals(0, IjkSimplePlayer.selectPreferredBaseLayerStream(profile8, 0));
        assertEquals(-1, IjkSimplePlayer.selectPreferredBaseLayerStream(profile8, -1));

        List<IjkSimplePlayer.VideoTrackCandidate> profile8Dvh1 = List.of(
                new IjkSimplePlayer.VideoTrackCandidate(
                        0, MimeTypes.VIDEO_DOLBY_VISION, "dvh1.08.06", 1920, 1080),
                new IjkSimplePlayer.VideoTrackCandidate(
                        1, MimeTypes.VIDEO_H265, "hevc", 3840, 2160));
        assertEquals(0, IjkSimplePlayer.selectPreferredBaseLayerStream(profile8Dvh1, 0));
    }

    @Test
    public void keepsProfile7SelectionWhenResolutionDoesNotProveEnhancementLayer() {
        List<IjkSimplePlayer.VideoTrackCandidate> equalRes = List.of(
                new IjkSimplePlayer.VideoTrackCandidate(
                        0, MimeTypes.VIDEO_DOLBY_VISION, "dvhe.07.06", 3840, 2160),
                new IjkSimplePlayer.VideoTrackCandidate(
                        1, MimeTypes.VIDEO_H265, "hevc", 3840, 2160));
        assertEquals(0, IjkSimplePlayer.selectPreferredBaseLayerStream(equalRes, 0));

        List<IjkSimplePlayer.VideoTrackCandidate> largerDv = List.of(
                new IjkSimplePlayer.VideoTrackCandidate(
                        0, MimeTypes.VIDEO_DOLBY_VISION, "dvhe.07.06", 3840, 2160),
                new IjkSimplePlayer.VideoTrackCandidate(
                        1, MimeTypes.VIDEO_H265, "hevc", 1920, 1080));
        assertEquals(0, IjkSimplePlayer.selectPreferredBaseLayerStream(largerDv, 0));
        assertEquals(-1, IjkSimplePlayer.selectPreferredBaseLayerStream(largerDv, -1));
    }

    @Test
    public void leavesSingleAndEqualResolutionHevcTracksUntouched() {
        List<IjkSimplePlayer.VideoTrackCandidate> single = List.of(
                new IjkSimplePlayer.VideoTrackCandidate(
                        0, MimeTypes.VIDEO_H265, "hevc", 3840, 2160));
        assertEquals(0, IjkSimplePlayer.selectPreferredBaseLayerStream(single, 0));

        List<IjkSimplePlayer.VideoTrackCandidate> equalRes = List.of(
                new IjkSimplePlayer.VideoTrackCandidate(
                        0, MimeTypes.VIDEO_H265, "hevc", 3840, 2160),
                new IjkSimplePlayer.VideoTrackCandidate(
                        1, MimeTypes.VIDEO_H265, "hevc", 3840, 2160));
        assertEquals(1, IjkSimplePlayer.selectPreferredBaseLayerStream(equalRes, 1));
    }

    @Test
    public void exposesExplicitDolbyVisionProfile7EvidenceOnly() {
        assertTrue(new IjkSimplePlayer.VideoTrackCandidate(
                0, MimeTypes.VIDEO_DOLBY_VISION, "dvhe.07.06", 1920, 1080)
                .isDolbyVisionProfile7());
        assertTrue(new IjkSimplePlayer.VideoTrackCandidate(
                0, MimeTypes.VIDEO_DOLBY_VISION, "DVH1.07", 1920, 1080)
                .isDolbyVisionProfile7());
        assertFalse(new IjkSimplePlayer.VideoTrackCandidate(
                0, MimeTypes.VIDEO_DOLBY_VISION, "dvhe.08.06", 1920, 1080)
                .isDolbyVisionProfile7());
        assertFalse(new IjkSimplePlayer.VideoTrackCandidate(
                0, MimeTypes.VIDEO_DOLBY_VISION, "dvhe.05.06", 1920, 1080)
                .isDolbyVisionProfile7());
        assertFalse(new IjkSimplePlayer.VideoTrackCandidate(
                0, MimeTypes.VIDEO_H265, "hevc", 1920, 1080)
                .isDolbyVisionProfile7());
        assertFalse(new IjkSimplePlayer.VideoTrackCandidate(
                0, MimeTypes.VIDEO_DOLBY_VISION, "dolby", 1920, 1080)
                .isDolbyVisionProfile7());
    }
}
