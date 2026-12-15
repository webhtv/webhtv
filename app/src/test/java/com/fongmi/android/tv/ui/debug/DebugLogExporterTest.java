package com.fongmi.android.tv.ui.debug;

import com.github.catvod.crawler.diagnostics.DiagnosticLogBuffer;

import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import java.io.ByteArrayInputStream;
import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.List;
import java.util.zip.ZipFile;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotEquals;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

public class DebugLogExporterTest {

    @Rule
    public final TemporaryFolder temp = new TemporaryFolder();

    @Test
    public void clipboardFormattingKeepsNewestEntriesWithinBudgetAndReportsActualCount() {
        List<DebugLogEntry> entries = new ArrayList<>();
        for (int i = 0; i < 40; i++) {
            entries.add(DebugLogParser.parseLine("2026-12-14 18:45:00.000 [main] player: event-number-" + i + "-padding-content"));
        }
        DebugLogExporter.ClipboardResult bounded = DebugLogExporter.formatForClipboard(entries, 300);
        assertTrue(bounded.text().length() <= 300);
        assertTrue(bounded.truncated());
        assertTrue(bounded.entryCount() > 0 && bounded.entryCount() < 40);
        assertTrue(bounded.text().contains("event-number-39"));
        assertFalse(bounded.text().contains("event-number-0-"));
    }

    @Test
    public void exportsTxtZipUniqueNamesAndSkipsTempDuringPrune() throws Exception {
        File dir = temp.newFolder("exports");
        byte[] payload = ("# WebHTV AV diagnostics schema=1\n"
                + "2026-12-14 18:45:00.000 [main] player: first-frame ready\n").getBytes(StandardCharsets.UTF_8);
        java.util.function.Supplier<DiagnosticLogBuffer.Export> supplier = () -> new DiagnosticLogBuffer.Export(
                new ByteArrayInputStream(payload), payload.length, false, () -> new ByteArrayInputStream(payload));

        File txt1 = DebugLogExporter.exportTxtToFile(dir, "sample.txt", supplier);
        File txt2 = DebugLogExporter.exportTxtToFile(dir, "sample.txt", supplier);
        assertTrue(txt1.isFile());
        assertTrue(txt2.isFile());
        assertNotEquals(txt1.getName(), txt2.getName());
        assertTrue(Files.readString(txt1.toPath(), StandardCharsets.UTF_8).contains("first-frame ready"));

        File zip = DebugLogExporter.exportZipToFile(dir, "sample.zip", supplier);
        assertTrue(zip.isFile());
        try (ZipFile archive = new ZipFile(zip)) {
            assertTrue(archive.size() >= 2);
        }

        File inFlight = new File(dir, "in-flight.tmp");
        Files.writeString(inFlight.toPath(), "partial", StandardCharsets.UTF_8);
        for (int i = 0; i < 8; i++) {
            File stale = new File(dir, "stale-" + i + ".txt");
            Files.writeString(stale.toPath(), "x", StandardCharsets.UTF_8);
            stale.setLastModified(1_000_000L + i * 1000L);
        }
        DebugLogExporter.pruneExportDirectory(dir, 3);
        assertTrue(inFlight.isFile());
        long publishedCount = java.util.Arrays.stream(dir.listFiles()).filter(f -> !f.getName().endsWith(".tmp")).count();
        assertEquals(3L, publishedCount);
    }

    @Test
    public void fallbackSaveRefusesOverwritingSourceFile() throws Exception {
        File dir = temp.newFolder("same-dir");
        File source = new File(dir, "report.txt");
        Files.writeString(source.toPath(), "precious log content", StandardCharsets.UTF_8);
        try {
            DebugLogExporter.copyToFallbackDirectory(source, dir, "report.txt");
            fail("Expected IOException when destination overlaps source");
        } catch (IOException expected) {
            assertEquals("precious log content", Files.readString(source.toPath(), StandardCharsets.UTF_8));
        }
        File otherDir = temp.newFolder("other-dir");
        String savedPath = DebugLogExporter.copyToFallbackDirectory(source, otherDir, "report.txt");
        assertEquals("precious log content", Files.readString(new File(savedPath).toPath(), StandardCharsets.UTF_8));
    }
}
