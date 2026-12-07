package com.github.catvod.crawler;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import com.github.catvod.crawler.diagnostics.DiagnosticLogBuffer;
import com.github.catvod.crawler.diagnostics.InMemoryDiagnosticFile;
import com.github.catvod.crawler.diagnostics.RollingDiagnosticFile;

import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.List;

public class DebugLogStoreTest {

    @Rule public TemporaryFolder temp = new TemporaryFolder();

    private static final DiagnosticLogBuffer.Limits LIMITS =
            new DiagnosticLogBuffer.Limits(8192, 1024, 1024, 1024, 1);
    private static final DiagnosticLogBuffer.Clock CLOCK = new DiagnosticLogBuffer.Clock() {
        @Override public long wallMillis() { return 0; }
        @Override public long monotonicNanos() { return 0; }
    };

    @Test
    public void memoryBudget_keepsNewestEntries() {
        try (DiagnosticLogBuffer buffer = new DiagnosticLogBuffer(LIMITS, new InMemoryDiagnosticFile(), CLOCK)) {
            buffer.start(false);
            for (String entry : List.of("one", "two", "three", "four")) {
                buffer.add("test", entry + "-" + "x".repeat(200), false);
            }

            DiagnosticLogBuffer.Snapshot snapshot = buffer.snapshot(-1, "", -1);
            assertEquals(2, snapshot.lines().size());
            assertTrue(snapshot.lines().get(0).contains("three-"));
            assertTrue(snapshot.lines().get(1).contains("four-"));
            assertFalse(snapshot.text().contains("one-"));
            assertFalse(snapshot.text().contains("two-"));
            assertEquals(3, snapshot.oldestSeq());
            assertEquals(4, snapshot.newestSeq());
            assertEquals(2, snapshot.health().get("evictedMemory").getAsInt());
            assertTrue(snapshot.health().get("memoryBytes").getAsInt() <= LIMITS.memoryBytes());
        }
    }

    @Test
    public void restore_discardsPartialFirstLine() throws Exception {
        File directory = temp.newFolder();
        File file = new File(directory, RollingDiagnosticFile.FILE_NAME);
        Files.writeString(file.toPath(), "one\ntwo-" + "x".repeat(1200) + "\nthree\n", StandardCharsets.UTF_8);

        RollingDiagnosticFile disk = new RollingDiagnosticFile(directory, LIMITS);

        assertEquals(List.of("# restored-history three"), disk.restore(1024));
        assertEquals("# restored-history three\n", Files.readString(file.toPath(), StandardCharsets.UTF_8));
    }
}
