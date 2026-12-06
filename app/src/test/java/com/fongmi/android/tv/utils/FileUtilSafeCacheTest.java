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
        File pluginJs = write(new File(cache, "js/spider.js"), "js");
        File pluginPy = write(new File(cache, "py/spider.py"), "py");
        File userData = write(new File(cache, "userdata/session.json"), "keep");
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
        assertTrue("plugin js must be preserved in standard cleanup", pluginJs.exists());
        assertTrue("plugin py must be preserved in standard cleanup", pluginPy.exists());
        assertTrue("userdata must be preserved in standard cleanup", userData.exists());
        assertTrue("quark cookie must be preserved", quarkCookie.exists());
        assertTrue("ali token must be preserved", aliToken.exists());
        assertTrue("unclassified spider state must be preserved", customState.exists());
    }

    @Test
    public void clearSafeCacheSkipsPlaybackCacheWhenPlayingAndAllowsOptionalPluginClean() throws IOException {
        File cache = temp.newFolder("cache2");
        File mpvHls = write(new File(cache, "mpv_hls/segment.ts"), "video");
        File mpvDemux = write(new File(cache, "mpv-demuxer-cache/segment"), "video");
        File exoSegment = write(new File(cache, "exo/seg1.exo"), "video");
        File pluginJar = write(new File(cache, "jar/spider.jar"), "dex");
        File pluginJs = write(new File(cache, "js/spider.js"), "js");
        File pluginPy = write(new File(cache, "py/spider.py"), "py");
        File userData = write(new File(cache, "userdata/session.json"), "keep");
        File quarkCookie = write(new File(cache, "quark_cookie.txt"), "cookie=123");

        FileUtil.clearSafeCache(cache, true, true);

        assertTrue("exo cache must not be deleted during playback", exoSegment.exists());
        assertTrue("mpv HLS cache must not be deleted during playback", mpvHls.exists());
        assertTrue("mpv demuxer cache must not be deleted during playback", mpvDemux.exists());
        assertFalse("plugin jar should be deleted when includePlugins=true", pluginJar.exists());
        assertFalse("plugin js should be deleted when includePlugins=true", pluginJs.exists());
        assertFalse("plugin py should be deleted when includePlugins=true", pluginPy.exists());
        assertTrue("userdata must be preserved even on deep clean", userData.exists());
        assertTrue("login cookie must still be preserved even on deep clean", quarkCookie.exists());
    }

    private File write(File target, String content) throws IOException {
        File parent = target.getParentFile();
        if (parent != null) parent.mkdirs();
        Files.write(target.toPath(), content.getBytes(StandardCharsets.UTF_8));
        return target;
    }
}
