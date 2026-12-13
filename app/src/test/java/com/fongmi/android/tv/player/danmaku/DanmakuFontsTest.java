package com.fongmi.android.tv.player.danmaku;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNotSame;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

import android.graphics.Typeface;

import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;
import org.robolectric.annotation.GraphicsMode;

import java.io.ByteArrayInputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = 28, application = com.fongmi.android.tv.setting.DanmakuSettingTest.TestApp.class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
public class DanmakuFontsTest {

    @Rule public TemporaryFolder temporary = new TemporaryFolder();

    private File fontFixture() throws Exception {
        File file = temporary.newFile("fixture-" + System.nanoTime() + ".ttf");
        try (java.io.InputStream input = getClass().getResourceAsStream("/fonts/Arvo-Regular.ttf")) {
            assertNotNull("Robolectric bundled font fixture missing", input);
            Files.copy(input, file.toPath(), java.nio.file.StandardCopyOption.REPLACE_EXISTING);
        }
        return file;
    }

    @Test
    public void invalidDeletedAndUnsafeFontNamesFallBackToSystem() throws Exception {
        File directory = temporary.newFolder();
        Files.write(new File(directory, "bad.ttf").toPath(), new byte[]{1, 2, 3, 4});
        assertSame(Typeface.DEFAULT, DanmakuFonts.load(directory, "bad.ttf"));
        assertSame(Typeface.DEFAULT, DanmakuFonts.load(directory, "missing.ttf"));
        assertSame(Typeface.DEFAULT, DanmakuFonts.load(directory, "../outside.ttf"));
        assertSame(Typeface.DEFAULT, DanmakuFonts.load(directory, "/tmp/outside.ttf"));
        assertSame(Typeface.DEFAULT, DanmakuFonts.load(directory, "font.ttc"));
    }

    @Test
    public void importRejectsMalformedFontsAndNeverLeavesTemporaryFiles() throws Exception {
        File directory = temporary.newFolder();
        try {
            DanmakuFonts.importStream(directory, new ByteArrayInputStream(new byte[]{1, 2, 3}), "../../bad.ttf");
            fail("invalid font accepted");
        } catch (IOException expected) {
            assertNotNull(expected.getMessage());
        }
        assertEquals(0, directory.listFiles().length);
    }

    @Test
    public void supportedFontLoadsFromNativeFixtureThenDeletionInvalidatesCache() throws Exception {
        File source = fontFixture();
        assertTrue("native font fixture missing: " + source, source.isFile());
        File directory = temporary.newFolder();
        File copy = new File(directory, "sample.ttf");
        Files.copy(source.toPath(), copy.toPath());

        Typeface face = DanmakuFonts.load(directory, "sample.ttf");
        assertNotSame(Typeface.DEFAULT, face);
        assertSame(face, DanmakuFonts.load(directory, "sample.ttf"));
        assertTrue(copy.delete());
        assertSame(Typeface.DEFAULT, DanmakuFonts.load(directory, "sample.ttf"));
    }

    @Test
    public void externalSameLengthReplacementWithRestoredTimestampIsRevalidated() throws Exception {
        File directory = temporary.newFolder();
        File source = fontFixture();
        File target = new File(directory, "sample.ttf");
        Files.copy(source.toPath(), target.toPath());
        Typeface original = DanmakuFonts.load(directory, "sample.ttf");
        assertNotSame(Typeface.DEFAULT, original);
        long modified = target.lastModified();
        byte[] invalid = new byte[(int) target.length()];
        Files.write(target.toPath(), invalid);
        assertTrue(target.setLastModified(modified));
        assertSame(Typeface.DEFAULT, DanmakuFonts.load(directory, "sample.ttf"));
    }

    @Test
    public void primaryImportDirectoryIsAppPrivateWhileLegacyDirectoryRemainsReadOnly() throws Exception {
        File privateFiles = com.github.catvod.utils.Path.files().getCanonicalFile();
        assertEquals(new File(privateFiles, "fonts").getCanonicalFile(), DanmakuFonts.getPrimaryDirectory().getCanonicalFile());
    }

    @Test
    public void importValidFontSanitizesNameDeduplicatesAndEnforcesSizeLimit() throws Exception {
        File source = fontFixture();
        assertTrue("native font fixture missing: " + source, source.isFile());
        File directory = temporary.newFolder();

        DanmakuFonts.Entry first;
        try (InputStream in = new FileInputStream(source)) {
            first = DanmakuFonts.importStream(directory, in, "../../evil/My:Font?.ttf");
        }
        assertFalse(first.storageKey().contains("/"));
        assertFalse(first.storageKey().contains(".."));
        assertEquals(directory.getCanonicalFile(), first.file().getCanonicalFile().getParentFile());
        assertNotSame(Typeface.DEFAULT, first.typeface());

        DanmakuFonts.Entry duplicate;
        try (InputStream in = new FileInputStream(source)) {
            duplicate = DanmakuFonts.importStream(directory, in, "another-name.ttf");
        }
        assertEquals(first.storageKey(), duplicate.storageKey());
        assertEquals(1, directory.listFiles().length);

        InputStream huge = new InputStream() {
            private long remaining = DanmakuFonts.MAX_FILE_BYTES + 1024L;
            @Override public int read() { return remaining-- > 0 ? 0 : -1; }
            @Override public int read(byte[] b, int off, int len) {
                if (remaining <= 0) return -1;
                int n = (int) Math.min(len, remaining);
                remaining -= n;
                return n;
            }
        };
        try {
            DanmakuFonts.importStream(directory, huge, "huge.ttf");
            fail("oversized font accepted");
        } catch (IOException expected) {
            assertTrue(expected.getMessage().contains("32 MB"));
        }
        assertEquals(1, directory.listFiles().length);
    }
}
