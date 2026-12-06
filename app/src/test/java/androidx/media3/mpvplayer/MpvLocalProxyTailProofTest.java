package androidx.media3.mpvplayer;

import org.junit.Test;
import static org.junit.Assert.*;

public class MpvLocalProxyTailProofTest {
    @Test public void eofRequiresTheCurrentRangeToConnectToTheActualNativeEnd() {
        var proof = new MpvLocalProxyTailProof();
        proof.update(3, "http://127.0.0.1:5000/proxy/owned", "{\"eof-cached\":true,\"seekable-ranges\":[{\"start\":60,\"end\":99.96},{\"start\":0,\"end\":20}]}", 1000);
        assertFalse("an EOF range after a hole does not protect current playback", proof.covers(3, "http://127.0.0.1:5000/proxy/owned", 1001, 10_000, 100_000, false));
        assertTrue("the actual terminal packet range, not a UI tolerance, is authoritative", proof.covers(3, "http://127.0.0.1:5000/proxy/owned", 1001, 70_000, 100_000, false));
        proof.update(3, "http://127.0.0.1:5000/proxy/owned", "{\"eof-cached\":true,\"seekable-ranges\":[{\"start\":10,\"end\":70},{\"start\":69,\"end\":99.96}]}", 1002);
        assertTrue(proof.covers(3, "http://127.0.0.1:5000/proxy/owned", 1003, 20_000, 100_000, false));
    }

    @Test public void currentForwardEofPacketsDoNotNeedANewSeekKeyframeBeforeTheDisplayClock() {
        var proof = new MpvLocalProxyTailProof();
        String uri = "http://127.0.0.1:5000/proxy/owned";
        String node = "{\"eof\":true,\"eof-cached\":true,\"underrun\":false,\"reader-pts\":5.933333333333334,\"cache-end\":75.46666666666667,\"cache-duration\":69.53333333333333,\"seekable-ranges\":[{\"start\":7.966666666666667,\"end\":75.67383219954648}]}";
        proof.update(3, uri, node, 1000);
        assertTrue("already-decoded display frames precede the next reusable seek keyframe", proof.covers(3, uri, 1100, 5_700, 75_697, false));
        proof.update(3, uri, node.replace("\"eof\":true", "\"eof\":false"), 1100);
        assertFalse("cached EOF in another range is not the current input reader reaching EOF", proof.covers(3, uri, 1101, 5_700, 75_697, false));
        proof.update(3, uri, node.replace("69.53333333333333", "1.0"), 1200);
        assertFalse("a truncated forward packet queue is not complete", proof.covers(3, uri, 1201, 5_700, 75_697, false));
        proof.update(3, uri, node.replace("\"underrun\":false", "\"underrun\":true"), 1300);
        assertFalse(proof.covers(3, uri, 1301, 5_700, 75_697, false));
    }

    @Test public void consumedTerminalPacketsRetainOnlyAPreviouslyProvedUnseekingTail() {
        var proof = new MpvLocalProxyTailProof();
        String uri = "http://127.0.0.1:5000/proxy/current";
        String full = "{\"eof\":true,\"eof-cached\":true,\"underrun\":false,\"reader-pts\":75.51129251700681,\"cache-end\":75.67383219954648,\"cache-duration\":0.16253968253967344,\"seekable-ranges\":[{\"start\":75.58095238095238,\"end\":75.67383219954648}]}";
        String drained = "{\"eof\":true,\"eof-cached\":false,\"underrun\":false,\"cache-duration\":0,\"seekable-ranges\":[]}";
        proof.update(3, uri, drained, 1000);
        assertFalse("empty data never invents tail coverage", proof.covers(3, uri, 1001, 75_278, 75_697, false));
        proof.update(3, uri, full, 1200);
        assertTrue(proof.covers(3, uri, 1201, 75_018, 75_697, false));
        proof.update(3, uri, drained, 1450);
        assertTrue("current input EOF with no underrun consumed already-proved tail packets", proof.covers(3, uri, 1451, 75_278, 75_697, false));
        assertFalse("a backwards position cannot reuse consumption evidence", proof.covers(3, uri, 1451, 74_000, 75_697, false));
        assertFalse(proof.covers(4, uri, 1451, 75_278, 75_697, false));
        assertFalse(proof.covers(3, uri + "other", 1451, 75_278, 75_697, false));
        assertFalse(proof.covers(3, uri, 1451, 75_278, 80_000, false));
        assertFalse(proof.covers(3, uri, 1451, 75_278, 75_697, true));
        assertFalse(proof.covers(3, uri, 6202, 75_278, 75_697, false));
        proof.update(3, uri, full, 7000); assertTrue(proof.covers(3, uri, 7001, 75_018, 75_697, false));
        proof.update(3, uri, drained.replace("\"underrun\":false", "\"underrun\":true"), 7100);
        assertFalse(proof.covers(3, uri, 7101, 75_278, 75_697, false));
        proof.update(3, uri, full, 8000); assertTrue(proof.covers(3, uri, 8001, 75_018, 75_697, false));
        proof.clear(); proof.update(3, uri, drained, 8100);
        assertFalse("seek reset removes the previous coverage certificate", proof.covers(3, uri, 8101, 75_278, 75_697, false));
    }

    @Test public void adjacentNativeSnapshotsCannotEraseAnAlreadyCertifiedTailBeforeItDrains() {
        var proof = new MpvLocalProxyTailProof();
        String uri = "http://127.0.0.1:5000/proxy/current";
        String full = "{\"eof\":true,\"eof-cached\":true,\"underrun\":false,\"reader-pts\":75.03333333333333,\"cache-end\":75.46666666666667,\"cache-duration\":0.4333333333333371,\"seekable-ranges\":[{\"start\":75.23265306122448,\"end\":75.67383219954648}]}";
        String later = "{\"eof\":true,\"eof-cached\":true,\"underrun\":false,\"reader-pts\":75.26666666666667,\"cache-end\":75.46666666666667,\"cache-duration\":0.20000000000000284,\"seekable-ranges\":[{\"start\":75.48807256235827,\"end\":75.67383219954648}]}";
        String drained = "{\"eof\":true,\"eof-cached\":false,\"underrun\":false,\"cache-duration\":0,\"seekable-ranges\":[]}";
        proof.update(3, uri, full, 1000);
        assertTrue(proof.covers(3, uri, 1001, 74_700, 75_697, false));
        proof.update(3, uri, later, 1250);
        // Native property delivery need not interleave with a Java media read or one-second UI tick.
        proof.update(3, uri, drained, 1500);
        assertTrue(proof.covers(3, uri, 1501, 75_567, 75_697, false));
        assertFalse(proof.covers(3, uri, 6002, 75_567, 75_697, false));
    }

    @Test public void finalAudioPacketsNeedNoRemainingSeekKeyframeAfterVerifiedEof() {
        var proof = new MpvLocalProxyTailProof();
        String uri = "http://127.0.0.1:5000/proxy/current";
        String full = "{\"eof\":true,\"eof-cached\":true,\"underrun\":false,\"reader-pts\":74.65215419501133,\"cache-end\":75.67383219954648,\"cache-duration\":1.021678004535147,\"seekable-ranges\":[{\"start\":74.72181405895691,\"end\":75.67383219954648}]}";
        String tail = "{\"eof\":true,\"eof-cached\":false,\"underrun\":false,\"reader-pts\":75.65061224489796,\"cache-end\":75.67383219954648,\"cache-duration\":0.023219954648524777,\"seekable-ranges\":[]}";
        String drained = "{\"eof\":true,\"eof-cached\":false,\"underrun\":false,\"cache-duration\":0,\"seekable-ranges\":[]}";
        proof.update(3, uri, full, 1000);
        assertTrue(proof.covers(3, uri, 1001, 74_100, 75_697, false));
        proof.update(3, uri, tail, 2418);
        assertTrue("23ms of final audio can remain after the final seek keyframe is consumed", proof.covers(3, uri, 2419, 74_267, 75_697, false));
        proof.update(3, uri, drained, 2689);
        assertTrue(proof.covers(3, uri, 2690, 75_233, 75_697, false));
        assertFalse(proof.covers(3, uri, 6002, 75_233, 75_697, false));
        proof.clear(); proof.update(3, uri, tail, 7000);
        assertFalse("a tail without previous full proof remains ineligible", proof.covers(3, uri, 7001, 74_267, 75_697, false));
        proof.update(3, uri, full, 8000); assertTrue(proof.covers(3, uri, 8001, 74_100, 75_697, false));
        proof.update(3, uri, tail.replace("75.65061224489796", "2.0"), 8100);
        assertFalse("reader position reset invalidates the proof", proof.covers(3, uri, 8101, 74_267, 75_697, false));
    }

    @Test public void displayClockBetweenReadEndAndLastSeekRangeKeepsProvedTail() {
        var proof = new MpvLocalProxyTailProof();
        String uri = "http://127.0.0.1:5000/proxy/current";
        String earlier = "{\"eof\":true,\"eof-cached\":true,\"underrun\":false,\"reader-pts\":114.76666666666667,\"cache-end\":115.03333333333333,\"cache-duration\":0.2666666666666657,\"seekable-ranges\":[{\"start\":114.9619954648526,\"end\":115.24063492063492}]}";
        String later = "{\"eof\":true,\"eof-cached\":true,\"underrun\":false,\"reader-pts\":115,\"cache-end\":115.03333333333333,\"cache-duration\":0.03333333333333144,\"seekable-ranges\":[{\"start\":115.21741496598639,\"end\":115.24063492063492}]}";
        proof.update(1, uri, earlier, 1000);
        assertTrue(proof.covers(1, uri, 1000, 114_500, 115_264, false));
        proof.update(1, uri, later, 1250);
        assertTrue("current display passes demux read end before the next seek point",
                proof.covers(1, uri, 1518, 115_133, 115_264, false));
        assertFalse("gap acceptance cannot renew the full proof's lifetime",
                proof.covers(1, uri, 6001, 115_133, 115_264, false));
        assertFalse(proof.covers(1, uri, 1519, 115_132, 115_264, false));
        assertFalse(proof.covers(1, uri, 1519, 115_133, 115_265, false));
        assertFalse(proof.covers(2, uri, 1519, 115_133, 115_264, false));
        assertFalse(proof.covers(1, uri + "other", 1519, 115_133, 115_264, false));
        assertFalse(proof.covers(1, uri, 1519, 115_133, 115_264, true));
    }

    @Test public void aTailGapDoesNotInventCoverageAfterDiscontinuousEvidence() {
        var proof = new MpvLocalProxyTailProof();
        String uri = "http://127.0.0.1:5000/proxy/current";
        String node = "{\"eof\":true,\"eof-cached\":true,\"underrun\":false,\"reader-pts\":115,\"cache-end\":115.03333333333333,\"cache-duration\":0.03333333333333144,\"seekable-ranges\":[{\"start\":115.21741496598639,\"end\":115.24063492063492}]}";
        proof.update(1, uri, node, 1000);
        assertFalse(proof.covers(1, uri, 1000, 115_133, 115_264, false));
        for (String changed : new String[]{
                node.replace("115.24063492063492", "115.5"),
                node.replace("\"reader-pts\":115", "\"reader-pts\":114"),
                node.replace("\"underrun\":false", "\"underrun\":true"),
                node.replace("\"eof\":true", "\"eof\":false"),
                node.replace("[{", "[{\"start\":0,\"end\":1}, {")}) {
            proof.clear();
            proof.update(1, uri, node, 1200);
            assertTrue(proof.covers(1, uri, 1200, 114_800, 115_264, false));
            proof.update(1, uri, changed, 1450);
            assertFalse(changed, proof.covers(1, uri, 1518, 115_133, 115_264, false));
        }
    }

    @Test public void generationUriAgeAndSeekingFenceEveryProof() {
        var proof = new MpvLocalProxyTailProof();
        String uri = "http://127.0.0.1:5000/cenc/owned/video.mp4";
        proof.update(2, uri, "{\"eof-cached\":true,\"seekable-ranges\":[{\"start\":0,\"end\":99.97}]}", 1000);
        assertTrue(proof.covers(2, uri, 1100, 20_000, 100_000, false));
        assertFalse(proof.covers(3, uri, 1100, 20_000, 100_000, false));
        assertFalse(proof.covers(2, uri + "x", 1100, 20_000, 100_000, false));
        assertFalse(proof.covers(2, uri, 999, 20_000, 100_000, false));
        assertFalse(proof.covers(2, uri, 6001, 20_000, 100_000, false));
        assertFalse(proof.covers(2, uri, 1100, 20_000, 100_000, true));
        proof.clear();
        assertFalse(proof.covers(2, uri, 1100, 20_000, 100_000, false));
        for (String json : new String[]{"{}", "{\"eof-cached\":false,\"seekable-ranges\":[{\"start\":0,\"end\":100}]}", "{\"eof-cached\":true,\"seekable-ranges\":[{\"start\":30,\"end\":20}]}", "bad"}) {
            proof.update(2, uri, json, 1100);
            assertFalse(proof.covers(2, uri, 1101, 20_000, 100_000, false));
        }
    }
}
