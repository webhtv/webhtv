package com.fongmi.android.tv.ui.debug;

import org.junit.Test;

import java.util.List;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

public class DebugLogParserTest {

    @Test
    public void skipsExportCommentHeadersButPreservesRecoveryJournal() {
        assertNull(DebugLogParser.parseLine("# WebHTV AV diagnostics schema=1"));
        assertNull(DebugLogParser.parseLine("# av-diag-health {\"enabled\":true}"));
        DebugLogEntry recovered = DebugLogParser.parseLine("# recovered-journal {\"event\":\"process.recovery\",\"reason\":\"oom\"}");
        assertNotNull(recovered);
        assertEquals(DebugLogEntry.Category.SYSTEM, recovered.category);
        assertEquals(DebugLogEntry.Severity.WARN, recovered.severity);
        assertTrue(recovered.detail.contains("oom"));
    }

    @Test
    public void classifiesStructuredDiagnosticAndConsoleSeverities() {
        DebugLogEntry diag = DebugLogParser.parseLine(
                "2026-12-14 18:45:01.123 [main] av-diag: {\"schemaVersion\":1,\"event\":\"diag.user-mark\",\"level\":\"info\",\"trace\":\"play-9\",\"observed\":{\"symptom\":{\"value\":\"黑屏\"}}}"
        );
        assertNotNull(diag);
        assertEquals(DebugLogEntry.Category.DIAGNOSTIC, diag.category);
        assertEquals("故障标记", diag.badge);
        assertEquals("18:45:01.123", diag.shortTime);
        assertTrue(diag.detail.contains("黑屏"));
        assertTrue(diag.detail.contains("trace=play-9"));

        DebugLogEntry pyErr = DebugLogParser.parseLine("2026-12-14 18:45:02.000 [py] python-spider: [ERROR] traceback boom");
        assertNotNull(pyErr);
        assertEquals(DebugLogEntry.Category.CONSOLE, pyErr.category);
        assertEquals(DebugLogEntry.Severity.ERROR, pyErr.severity);
        assertTrue(pyErr.isError());

        DebugLogEntry qjsInfo = DebugLogParser.parseLine("2026-12-14 18:45:02.100 [js] quickjs: [INFO] initialized");
        assertNotNull(qjsInfo);
        assertEquals(DebugLogEntry.Category.CONSOLE, qjsInfo.category);
        assertEquals(DebugLogEntry.Severity.OK, qjsInfo.severity);
        assertFalse(qjsInfo.isError());
    }

    @Test
    public void filtersRoutineServerFromAllUnlessSearchingAndCountsErrors() {
        List<DebugLogEntry> entries = DebugLogParser.parseLines(List.of(
                "2026-12-14 18:45:00.000 [http] server: GET /debug/stream",
                "2026-12-14 18:45:01.000 [main] playback-flow: controller connected cost=18ms",
                "2026-12-14 18:45:02.000 [net] proxy: select hit host=remote-abc rule=r1",
                "2026-12-14 18:45:03.000 [main] process-crash: java.lang.IllegalStateException: boom"
        ));
        assertEquals(4, entries.size());
        assertEquals(1, DebugLogParser.countErrors(entries));

        List<DebugLogEntry> allTab = DebugLogParser.filter(entries, DebugLogParser.FilterTab.ALL, "");
        assertEquals(3, allTab.size());

        List<DebugLogEntry> searchServer = DebugLogParser.filter(entries, DebugLogParser.FilterTab.ALL, "debug/stream");
        assertEquals(1, searchServer.size());

        List<DebugLogEntry> errorTab = DebugLogParser.filter(entries, DebugLogParser.FilterTab.ERROR, "");
        assertEquals(1, errorTab.size());
        assertEquals("process-crash", errorTab.get(0).tag);

        List<DebugLogEntry> playerTab = DebugLogParser.filter(entries, DebugLogParser.FilterTab.PLAYER, "");
        assertEquals(1, playerTab.size());

        List<DebugLogEntry> networkTab = DebugLogParser.filter(entries, DebugLogParser.FilterTab.NETWORK, "");
        assertEquals(1, networkTab.size());
    }

    @Test
    public void preservesRawWhitespaceAndRespectsCharacterBudget() {
        String original = "2026-12-14 18:45:00.000 [main] player: keep trailing spaces   ";
        DebugLogEntry parsed = DebugLogParser.parseLine(original);
        assertNotNull(parsed);
        assertEquals(original, parsed.raw);

        List<String> many = List.of(
                "2026-12-14 18:45:00.000 [main] player: line-0-" + "a".repeat(80),
                "2026-12-14 18:45:01.000 [main] player: line-1-" + "b".repeat(80),
                "2026-12-14 18:45:02.000 [main] player: line-2-" + "c".repeat(80)
        );
        List<DebugLogEntry> bounded = DebugLogParser.parseLines(many, 10, 200);
        assertEquals(1, bounded.size());
        assertTrue(bounded.get(0).raw.contains("line-2-"));
    }
}
