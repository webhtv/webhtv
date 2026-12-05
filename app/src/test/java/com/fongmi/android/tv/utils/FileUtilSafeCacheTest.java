package com.fongmi.android.tv.utils;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;

public class FileUtilSafeCacheTest {

    @Rule
    public TemporaryFolder temp = new TemporaryFolder();

    @Test
    public void clearSafeCacheDeletesKnownCachesAndPreservesUserStateAndPlugins() throws IOException {
        File cache = temp.newFolder("cache");
        File exoSegment = write(new File(cache, "exo/seg1.exo"), "video");
        File epgXml = write(new File(cache, "epg/guide.xml"), "<tv/>");
        File glideImg = write(new File(cache, "image_manager_disk_cache/poster.0"), "img");
        File tempApk = write(new File(cache, "update.apk"), "apk");
        File tempZip = write(new File(cache, "webhtv-sync-1.zip"), "zip");

        File pluginJar = write(new File(cache, "jar/spider.jar"), "dex");
        File quarkCookie = write(new File(cache, "quark_cookie.txt"), "cookie=123");
        File aliToken = write(new File(cache, "ali_token.json"), "{\"token\":\"abc\"}");
        File customState = write(new File(cache, "spider_state/session.dat"), "keep");

        FileUtil.clearSafeCache(cache, false, false);

        assertFalse("exo cache should be cleared", exoSegment.exists());
        assertFalse("epg cache should be cleared", epgXml.exists());
        assertFalse("glide cache should be cleared", glideImg.exists());
        assertFalse("temp apk should be cleared", tempApk.exists());
        assertFalse("temp zip should be cleared", tempZip.exists());

        assertTrue("plugin jar must be preserved in standard cleanup", pluginJar.exists());
        assertTrue("quark cookie must be preserved", quarkCookie.exists());
        assertTrue("ali token must be preserved", aliToken.exists());
        assertTrue("unclassified spider state must be preserved", customState.exists());
    }

    @Test
    public void clearSafeCacheSkipsPlaybackCacheWhenPlayingAndAllowsOptionalPluginClean() throws IOException {
        File cache = temp.newFolder("cache2");
        File exoSegment = write(new File(cache, "exo/seg1.exo"), "video");
        File pluginJar = write(new File(cache, "jar/spider.jar"), "dex");
        File quarkCookie = write(new File(cache, "quark_cookie.txt"), "cookie=123");

        FileUtil.clearSafeCache(cache, true, true);

        assertTrue("exo cache must not be deleted during playback", exoSegment.exists());
        assertFalse("plugin jar should be deleted when includePlugins=true", pluginJar.exists());
        assertTrue("login cookie must still be preserved even on deep clean", quarkCookie.exists());
    }

    private File write(File target, String content) throws IOException {
        File parent = target.getParentFile();
        if (parent != null) parent.mkdirs();
        Files.write(target.toPath(), content.getBytes(StandardCharsets.UTF_8));
        return target;
    }
}
