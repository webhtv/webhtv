package com.fongmi.android.tv.utils;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;

import okhttp3.mockwebserver.MockResponse;
import okhttp3.mockwebserver.MockWebServer;

public class DownloadAtomicTest {

    @Rule
    public TemporaryFolder temp = new TemporaryFolder();

    @Test
    public void failedDownloadPreservesExistingTargetFile() throws Exception {
        File target = new File(temp.getRoot(), "spider.jar");
        Files.write(target.toPath(), "existing-good-jar".getBytes(StandardCharsets.UTF_8));

        try (MockWebServer server = new MockWebServer()) {
            server.enqueue(new MockResponse().setResponseCode(500).setBody("error"));
            server.start();

            boolean threw = false;
            try {
                Download.create(server.url("/spider.jar").toString(), target).get();
            } catch (RuntimeException expected) {
                threw = true;
            }
            assertTrue("Download failure should throw", threw);
            assertTrue("Existing cached file must survive failed refresh", target.exists());
            assertEquals("existing-good-jar", Files.readString(target.toPath(), StandardCharsets.UTF_8));
        }
    }
}
