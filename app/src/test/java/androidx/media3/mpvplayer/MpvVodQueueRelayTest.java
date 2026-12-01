package androidx.media3.mpvplayer;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;
import org.junit.Test;

public class MpvVodQueueRelayTest {
    @Test public void requiresExpectedNativeStartBeforeLoadedAndCommitsOnlyOnce() {
        var relay = new MpvVodQueueRelay(43);
        assertEquals(MpvVodQueueRelay.Signal.ARMED, relay.receive("43|1|ARMED|10|11|OK").signal());
        assertEquals(MpvVodQueueRelay.Signal.INVALID, relay.receive("43|2|LOADED|10|11|OK").signal());
        assertEquals(MpvVodQueueRelay.Signal.EOF, relay.receive("43|2|EOF|10|11|BASE_EOF").signal());
        assertEquals(MpvVodQueueRelay.Signal.STARTED, relay.receive("43|3|STARTED|10|11|OK").signal());
        assertEquals(MpvVodQueueRelay.Signal.LOADED, relay.receive("43|4|LOADED|10|11|OK").signal());
        assertEquals(MpvVodQueueRelay.Signal.REPLAY, relay.receive("43|4|LOADED|10|11|OK").signal());
        assertEquals(MpvVodQueueRelay.Signal.INVALID, relay.receive("43|5|TERMINATED|10|12|NEXT_EOF").signal());
        assertEquals(MpvVodQueueRelay.Signal.TERMINATED, relay.receive("43|5|TERMINATED|10|11|NEXT_ERROR").signal());
        assertEquals(MpvVodQueueRelay.Signal.REPLAY, relay.receive("43|5|TERMINATED|10|11|NEXT_ERROR").signal());
        assertFalse(relay.holdNativeCompletion());
    }

    @Test public void staleScopeForeignIdAndUnacknowledgedSequenceDoNotPromote() {
        var relay = new MpvVodQueueRelay(9);
        assertEquals(MpvVodQueueRelay.Signal.IGNORED, relay.receive("8|1|ARMED|1|2|OK").signal());
        assertEquals(MpvVodQueueRelay.Signal.INVALID, relay.receive("9|2|ARMED|1|2|OK").signal());
        assertEquals(MpvVodQueueRelay.Signal.ARMED, relay.receive("9|1|ARMED|1|2|OK").signal());
        assertTrue(relay.holdNativeCompletion());
        assertEquals(MpvVodQueueRelay.Signal.INVALID, relay.receive("9|2|STARTED|1|3|OK").signal());
        assertEquals(MpvVodQueueRelay.Signal.FAILED, relay.receive("9|2|FAILED|1|2|IO").signal());
        assertEquals(MpvVodQueueRelay.Signal.INVALID, relay.receive("9|3|LOADED|1|2|OK").signal());
    }

    @Test public void rejectionBeforeAppendAndUnknownPayloadFailClosed() {
        var relay = new MpvVodQueueRelay(9);
        assertEquals(MpvVodQueueRelay.Signal.IGNORED, relay.receive("9|1|ARMED|2|2|url://private").signal());
        assertEquals(MpvVodQueueRelay.Signal.DISCARDED, relay.receive("9|3|DISCARDED|0|0|BAD_URI").signal());
        assertFalse(relay.holdNativeCompletion());
    }
}
