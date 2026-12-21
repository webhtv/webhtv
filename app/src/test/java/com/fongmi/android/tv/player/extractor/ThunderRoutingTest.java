package com.fongmi.android.tv.player.extractor;

import static org.junit.Assert.assertTrue;

import android.net.Uri;

import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = 28)
public class ThunderRoutingTest {

    @Test
    public void remoteAndLocalTorrentFilesAreRoutedToThunder() {
        Thunder thunder = new Thunder();

        assertTrue(thunder.match(Uri.parse("https://cdn.example.test/film.torrent?token=1")));
        assertTrue(thunder.match(Uri.parse("file:///tmp/film.torrent")));
    }
}
