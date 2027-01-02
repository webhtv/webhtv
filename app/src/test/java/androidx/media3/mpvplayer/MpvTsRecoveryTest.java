package androidx.media3.mpvplayer;

import org.junit.Test;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.junit.Assert.*;

public class MpvTsRecoveryTest {
    private static final String SOURCE = MpvTsRecovery.source("site", "line", "episode");
    private static final String URL = "https://media.invalid/stream?item=1&part=2";
    private static final List<MpvTsPrograms.Program> PROGRAMS = List.of(
            new MpvTsPrograms.Program(0, "default"), new MpvTsPrograms.Program(1, "target"));
    private static final MpvTsRecovery.Choice CHOICE = new MpvTsRecovery.Choice(1, PROGRAMS);

    private static String identity(String key) {
        return MpvTsRecovery.identity(SOURCE, key, URL, null, "auto");
    }

    @Test public void sourceIsBoundedAndLengthDelimited() {
        assertTrue(SOURCE.matches("[0-9a-f]{64}"));
        assertEquals(SOURCE, MpvTsRecovery.source("site", "line", "episode"));
        assertNotEquals(SOURCE, MpvTsRecovery.source("sitel", "ine", "episode"));
        assertNotEquals(SOURCE, MpvTsRecovery.source("site", "other", "episode"));
        assertNotEquals(SOURCE, MpvTsRecovery.source("site", "line", "episode2"));
        assertNotEquals(SOURCE, MpvTsRecovery.source("other", "line", "episode"));
        assertNotNull(MpvTsRecovery.source("站点", "线路", "片源\uD83C\uDF9E"));
        for (String bad : new String[]{null, "", "  ", "\uD800", "x".repeat(32_769)}) {
            assertNull(MpvTsRecovery.source(bad, "line", "episode"));
            assertNull(MpvTsRecovery.source("site", bad, "episode"));
            assertNull(MpvTsRecovery.source("site", "line", bad));
        }
    }

    @Test public void requestIncludesSourceHistoryRawQueryHeadersAndConfiguration() {
        String key = identity("item");
        assertTrue(key.matches("[0-9a-f]{64}"));
        assertEquals(key, MpvTsRecovery.identity(SOURCE, "item", URL, Map.of(), "auto"));
        assertNotEquals(key, identity("episode"));
        assertNotEquals(key, MpvTsRecovery.identity(MpvTsRecovery.source("site", "B", "episode"),
                "item", URL, null, "auto"));
        assertNotEquals(key, MpvTsRecovery.identity(SOURCE, "item", URL + "0", null, "auto"));
        assertNotEquals(key, MpvTsRecovery.identity(SOURCE, "item", URL, null, "copy"));
        Map<String, String> headers = new LinkedHashMap<>();
        headers.put("B", "2");
        headers.put("A", "1");
        String ordered = MpvTsRecovery.identity(SOURCE, "item", URL, headers, "auto");
        assertNotNull(ordered);
        assertNotEquals(key, ordered);
        headers.remove("B");
        headers.put("B", "2");
        assertEquals(ordered, MpvTsRecovery.identity(SOURCE, "item", URL, headers, "auto"));
        headers.put("B", "3");
        assertNotEquals(ordered, MpvTsRecovery.identity(SOURCE, "item", URL, headers, "auto"));
    }

    @Test public void invalidSourcesRequestsAndOversizedHeadersFailClosed() {
        for (String bad : new String[]{null, "", " ", "\uDC00", "x".repeat(32_769)}) {
            assertNull(MpvTsRecovery.identity(bad, "item", URL, null, "auto"));
            assertNull(MpvTsRecovery.identity(SOURCE, bad, URL, null, "auto"));
            assertNull(MpvTsRecovery.identity(SOURCE, "item", URL, null, bad));
        }
        assertNull(MpvTsRecovery.identity("z".repeat(64), "item", URL, null, "auto"));
        for (String bad : new String[]{null, "", "relative.ts", "http:/missing-host", "file:/local",
                URL + "%zz", URL + " ", URL + "a".repeat(32_768), URL.replace("invalid/", "invalid:70000/")}) {
            assertNull(MpvTsRecovery.identity(SOURCE, "item", bad, null, "auto"));
        }
        Map<String, String> headers = new HashMap<>();
        for (int i = 0; i < 64; i++) headers.put("X-" + i, "v");
        assertNotNull(MpvTsRecovery.identity(SOURCE, "item", URL, headers, "auto"));
        headers.put("extra", "v");
        assertNull(MpvTsRecovery.identity(SOURCE, "item", URL, headers, "auto"));
        headers.clear();
        headers.put("x", "v".repeat(32_767));
        assertNotNull(MpvTsRecovery.identity(SOURCE, "item", URL, headers, "auto"));
        headers.put("y", "");
        assertNull(MpvTsRecovery.identity(SOURCE, "item", URL, headers, "auto"));
        headers.clear();
        headers.put("x", null);
        assertNull(MpvTsRecovery.identity(SOURCE, "item", URL, headers, "auto"));
        headers.clear();
        headers.put(null, "v");
        assertNull(MpvTsRecovery.identity(SOURCE, "item", URL, headers, "auto"));
    }

    @Test public void immutableSnapshotAndEveryProgramParticipateInMatching() {
        String key = identity("snapshot");
        var programs = new ArrayList<>(PROGRAMS);
        var snapshot = new MpvTsRecovery.Choice(1, programs);
        programs.set(0, new MpvTsPrograms.Program(0, "changed"));
        assertEquals(CHOICE, snapshot);
        assertThrows(UnsupportedOperationException.class, () -> snapshot.programs().clear());
        assertFalse(snapshot.toString().contains("target"));
        MpvTsRecovery.remember(key, snapshot, 0);
        assertTrue(MpvTsRecovery.matches(key, CHOICE, 1));
        assertFalse(MpvTsRecovery.matches(identity("other"), CHOICE, 2));
        assertFalse(MpvTsRecovery.matches(key, new MpvTsRecovery.Choice(1, programs), 3));
        assertFalse(MpvTsRecovery.matches(key, CHOICE, 4));
        MpvTsRecovery.remember(key, CHOICE, 5);
        assertFalse(MpvTsRecovery.matches(key, new MpvTsRecovery.Choice(0, PROGRAMS), 6));
        assertFalse(MpvTsRecovery.matches(key, CHOICE, 7));
    }

    @Test public void missingOrMalformedEvidenceCannotTeachRecovery() {
        String key = identity("invalid");
        MpvTsRecovery.forget(null);
        MpvTsRecovery.remember(null, CHOICE, 0);
        assertFalse(MpvTsRecovery.matches(null, CHOICE, 0));
        MpvTsRecovery.remember("raw", CHOICE, 0);
        assertFalse(MpvTsRecovery.matches("raw", CHOICE, 0));
        for (var bad : new MpvTsRecovery.Choice[]{null, new MpvTsRecovery.Choice(1, null),
                new MpvTsRecovery.Choice(2, PROGRAMS), new MpvTsRecovery.Choice(0, PROGRAMS.subList(0, 1)),
                new MpvTsRecovery.Choice(0, List.of(PROGRAMS.get(0), PROGRAMS.get(0)))}) {
            MpvTsRecovery.remember(key, bad, 0);
            assertFalse(MpvTsRecovery.matches(key, bad, 0));
        }
        MpvTsRecovery.remember(key, CHOICE, -1);
        assertFalse(MpvTsRecovery.matches(key, CHOICE, 0));
    }

    @Test public void confirmationExpiresWithoutExtensionAndClockRollbackClearsAll() {
        String key = identity("clock"), other = identity("clock2");
        MpvTsRecovery.remember(key, CHOICE, 100);
        assertTrue(MpvTsRecovery.matches(key, CHOICE, 600_099));
        assertFalse(MpvTsRecovery.matches(key, CHOICE, 600_100));
        MpvTsRecovery.remember(key, CHOICE, 650_000);
        MpvTsRecovery.remember(other, CHOICE, 650_100);
        assertTrue(MpvTsRecovery.matches(key, CHOICE, 650_200));
        assertFalse(MpvTsRecovery.matches(key, CHOICE, 650_150));
        assertFalse(MpvTsRecovery.matches(other, CHOICE, 650_201));
    }

    @Test public void capacityEvictsOldestConfirmationAndForgetIsScoped() {
        for (int i = 0; i <= 16; i++) MpvTsRecovery.remember(identity("key" + i), CHOICE, i);
        assertFalse(MpvTsRecovery.matches(identity("key0"), CHOICE, 17));
        assertTrue(MpvTsRecovery.matches(identity("key1"), CHOICE, 17));
        MpvTsRecovery.forget(identity("key1"));
        assertFalse(MpvTsRecovery.matches(identity("key1"), CHOICE, 18));
        assertTrue(MpvTsRecovery.matches(identity("key16"), CHOICE, 18));
        for (int i = 1; i <= 16; i++) MpvTsRecovery.forget(identity("key" + i));
    }

    @Test public void playbackNeedsThreeSecondsOnBothClocksAndFreshEvidenceAfterReset() {
        var progress = new MpvTsRecovery();
        assertFalse(progress.advanced(50_000, 0));
        assertFalse(progress.advanced(53_000, 2_999));
        assertTrue(progress.advanced(53_001, 3_000));
        progress.reset();
        assertFalse(progress.advanced(60_000, 4_000));
        assertFalse(progress.advanced(62_999, 7_000));
        assertTrue(progress.advanced(63_000, 7_001));
    }

    @Test public void discontinuitiesDiscardPartialProgress() {
        var progress = new MpvTsRecovery();
        assertFalse(progress.advanced(0, 0));
        assertFalse(progress.advanced(2_000, 2_000));
        assertFalse(progress.advanced(70_000, 2_001));
        assertFalse(progress.advanced(71_000, 3_001));
        assertFalse(progress.advanced(69_000, 4_001));
        assertFalse(progress.advanced(71_999, 7_000));
        assertFalse(progress.advanced(72_000, 6_900));
        assertFalse(progress.advanced(72_000, 9_900));
        assertFalse(progress.advanced(-1, 10_000));
        assertFalse(progress.advanced(80_000, 11_000));
        assertFalse(progress.advanced(83_000, 31_000));
        assertTrue(progress.advanced(86_000, 34_000));
    }

    @Test public void smallInstantJumpsCannotAccumulateIntoPlayback() {
        var progress = new MpvTsRecovery();
        for (int i = 0; i <= 20; i++) assertFalse(progress.advanced(200L * i, i));
        assertFalse(progress.advanced(4_001, 3_100));
        assertTrue(progress.advanced(7_001, 6_100));
    }
}
