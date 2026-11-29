package com.fongmi.android.tv.player.exo;

import static com.fongmi.android.tv.player.exo.HlsQueueAdmission.Decision.*;
import static org.junit.Assert.assertEquals;

import org.junit.Test;

public class HlsQueueAdmissionTest {
    private static String vod(String tags) {
        return "#EXTM3U\n#EXT-X-TARGETDURATION:6\n" + tags + "#EXTINF:6,\nsegment.ts\n#EXT-X-ENDLIST\n";
    }

    @Test public void permitsClearAndStandardWholeSegmentIdentityEncryption() {
        assertEquals(ACCEPTED, HlsQueueAdmission.check(vod(""), uri -> false));
        assertEquals(ACCEPTED, HlsQueueAdmission.check(vod("#EXT-X-KEY:METHOD=NONE\n"), uri -> false));
        assertEquals(ACCEPTED, HlsQueueAdmission.check(vod("#EXT-X-KEY:METHOD=AES-128,URI=\"key.bin\"\n"), "key.bin"::equals));
        String uri = "https://media.example/key?k=a,b";
        assertEquals(ACCEPTED, HlsQueueAdmission.check(vod("#EXT-X-KEY:KEYFORMAT=\"identity\",METHOD=AES-128,URI=\"" + uri
                + "\",KEYFORMATVERSIONS=\"1\",IV=0x01\n"), uri::equals));
    }

    @Test public void keepsLiveAndMultivariantPlaylistsOutsideTheQueue() {
        assertEquals(NOT_FINITE_VOD, HlsQueueAdmission.check("#EXTM3U\n#EXTINF:6,\nsegment.ts\n", uri -> true));
        assertEquals(UNSUPPORTED_LAYOUT, HlsQueueAdmission.check(vod("#EXT-X-STREAM-INF:BANDWIDTH=1000\nvariant.m3u8\n"), uri -> true));
        assertEquals(UNSUPPORTED_LAYOUT, HlsQueueAdmission.check(vod("#EXT-X-MEDIA:TYPE=AUDIO,GROUP-ID=\"a\"\n"), uri -> true));
    }

    @Test public void rejectsDrmAndNonIdentityMethods() {
        assertEquals(UNSUPPORTED_ENCRYPTION, HlsQueueAdmission.check(vod("#EXT-X-KEY:METHOD=SAMPLE-AES,URI=\"key.bin\"\n"), uri -> true));
        assertEquals(UNSUPPORTED_ENCRYPTION, HlsQueueAdmission.check(vod("#EXT-X-KEY:METHOD=AES-128,URI=\"key.bin\",KEYFORMAT=\"com.example.drm\"\n"), uri -> true));
    }

    @Test public void rejectsUnsafeTargetsAndAmbiguousAttributes() {
        assertEquals(UNSAFE_KEY_TARGET, HlsQueueAdmission.check(vod("#EXT-X-KEY:METHOD=AES-128,URI=\"http://127.0.0.1/key\"\n"), uri -> false));
        assertEquals(INVALID_KEY, HlsQueueAdmission.check(vod("#EXT-X-KEY:METHOD=AES-128,URI=\"key\",METHOD=NONE\n"), uri -> true));
        assertEquals(INVALID_KEY, HlsQueueAdmission.check(vod("#EXT-X-KEY:METHOD=AES-128,URI=\"{$key}\"\n"), uri -> true));
        assertEquals(INVALID_KEY, HlsQueueAdmission.check(vod("#EXT-X-KEY:METHOD=AES-128,URI=\"key\",IV=garbage\n"), uri -> true));
    }
    @Test public void extractsOnlyTheActualSingleVariantUri() {
        org.junit.Assert.assertEquals("sub/index.m3u8?token=a,b", HlsQueueAdmission.singleVariantUri(
                "#EXTM3U\r\n#EXT-X-VERSION:3\r\n#EXT-X-INDEPENDENT-SEGMENTS\r\n"
                        + "#EXT-X-STREAM-INF:BANDWIDTH=700000,CODECS=\"avc1.64001f,mp4a.40.2\",CLOSED-CAPTIONS=NONE\r\n"
                        + "sub/index.m3u8?token=a,b\r\n"));
    }

    @Test public void doesNotExtractAlternateNestedOrAmbiguousMasterLayouts() {
        String header = "#EXTM3U\n";
        String branch = "#EXT-X-STREAM-INF:BANDWIDTH=700000";
        for (String body : new String[]{
                branch + "\na.m3u8\n" + branch + "\na.m3u8\n",
                "#EXT-X-MEDIA:TYPE=AUDIO,GROUP-ID=\"alt\",URI=\"audio.m3u8\"\n" + branch + "\na.m3u8\n",
                branch + ",SUBTITLES=\"s\"\na.m3u8\n",
                branch + ",BANDWIDTH=12\na.m3u8\n",
                branch + "\n#EXT-X-ENDLIST\na.m3u8\n",
                branch + "\n{$variant}.m3u8\n",
                "#EXT-X-SESSION-KEY:METHOD=AES-128,URI=\"key\"\n" + branch + "\na.m3u8\n",
                branch + "\n"}) {
            org.junit.Assert.assertNull(HlsQueueAdmission.singleVariantUri(header + body));
        }
    }
}
