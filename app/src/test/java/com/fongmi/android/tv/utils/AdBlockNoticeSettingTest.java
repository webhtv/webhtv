package com.fongmi.android.tv.utils;

import org.junit.AfterClass;
import org.junit.Before;
import org.junit.BeforeClass;
import org.junit.Test;

import java.io.ByteArrayOutputStream;
import java.lang.reflect.Method;
import java.net.URL;
import java.net.URLClassLoader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;

import static org.junit.Assert.*;

/**
 * Executes exact current source methods in an isolated JVM fixture, not a duplicate gate.
 * Android preferences, URLs, clock, executor, toast queue and stats persistence are external
 * test doubles. Real preference dispatch, stats counting and notice text/debounce execute
 * unchanged. This does not prove disk durability, Android UI, filtering or networking.
 */
public class AdBlockNoticeSettingTest {
    private static Path output;
    private static URLClassLoader loader;
    private static Class<?> fixture;
    private static final String MAIN = "app/src/main/java/";
    private static final String SETTING = MAIN + "com/fongmi/android/tv/setting/Setting.java";
    private static final String M3U8 = MAIN + "com/fongmi/android/tv/server/process/M3u8.java";
    private static final String EXO = MAIN + "com/fongmi/android/tv/player/exo/ExoHlsAdblockDataSource.java";
    private static final String MPV = MAIN + "androidx/media3/mpvplayer/MpvHlsProxy.java";

    @BeforeClass
    public static void compileCurrentMethods() throws Exception {
        output = Files.createTempDirectory("adblock-notice-setting-");
        List<String> sources = new ArrayList<>();
        add(sources, "HlsAdblockNotice.java", read(MAIN + "com/fongmi/android/tv/utils/HlsAdblockNotice.java"));
        add(sources, "HlsManifestCleaner.java", "package com.fongmi.android.tv.utils; public class HlsManifestCleaner { public record RemovedSegment(String adDomain, String ruleId, double startSeconds, double durationSec) {} }");
        add(sources, "HttpUrl.java", """
                package okhttp3;
                public record HttpUrl(String value) {
                    public static HttpUrl parse(String value) {
                        try { return java.net.URI.create(value).getHost() == null ? null : new HttpUrl(value); }
                        catch (IllegalArgumentException e) { return null; }
                    }
                    public String host() { return java.net.URI.create(value).getHost(); }
                    public String toString() { return value; }
                }
                """);
        String setting = read(SETTING);
        String prefers = read("catvod/src/main/java/com/github/catvod/utils/Prefers.java");
        String stats = read(MAIN + "com/fongmi/android/tv/api/config/AdBlockStatsStore.java");
        String bean = read(MAIN + "com/fongmi/android/tv/bean/AdBlockStats.java");
        String pipeline = read(MAIN + "com/fongmi/android/tv/utils/HlsAdblockPipeline.java");
        String generated = """
                import java.util.*;
                import com.fongmi.android.tv.utils.HlsAdblockNotice;
                import com.fongmi.android.tv.utils.HlsManifestCleaner;
                import okhttp3.HttpUrl;
                public class NoticeFixture {
                    static class System { static long now = 100000; static long currentTimeMillis() { return now; } }
                    static class Uri {
                        final String value;
                        Uri(String value) { this.value = value; }
                        String getHost() { return java.net.URI.create(value).getHost(); }
                        public String toString() { return value; }
                    }
                    static class PlayerSetting { static final int IJK = 1, MPV = 3; }
                    static class Memory {
                        final Map<String,Object> values = new HashMap<>();
                        boolean getBoolean(String key, boolean fallback) { return (Boolean) values.getOrDefault(key, fallback); }
                        Memory edit() { return this; }
                        Memory putString(String key, String value) { values.put(key,value); return this; }
                        Memory putBoolean(String key, boolean value) { values.put(key,value); return this; }
                        Memory putFloat(String key, float value) { values.put(key,value); return this; }
                        Memory putInt(String key, int value) { values.put(key,value); return this; }
                        Memory putLong(String key, long value) { values.put(key,value); return this; }
                        void apply() { }
                    }
                    static class App {
                        static final List<Runnable> queue = new ArrayList<>();
                        static void post(Runnable callback) { queue.add(callback); }
                    }
                    static class Notify {
                        static final List<String> shown = new ArrayList<>();
                        static void show(String message) { shown.add(message); }
                    }
                """
                + "static class Setting {" + section(setting, "    public static boolean isAdblock()", "    public static boolean isZhuyin()") + "}"
                + "static class Prefers { static final Memory memory = new Memory(); static Memory getPrefers() { return memory; }"
                + method(prefers, "public static boolean getBoolean(String key, boolean defaultValue)")
                + method(prefers, "public static void put(String key, Object obj)") + "}"
                + "static class HlsAdblockPipeline {" + method(pipeline, "public record Outcome(") + "}"
                + "static class M3u8 {" + method(read(M3U8), "private void recordAndNotify(HttpUrl url, HlsAdblockPipeline.Outcome clean)") + "}"
                + "static class Exo {" + method(read(EXO), "private static void recordAndNotify(Uri uri, HlsAdblockPipeline.Outcome outcome)")
                + method(read(EXO), "private static String notice(HlsAdblockPipeline.Outcome outcome)") + "}"
                + "static class Mpv { int kernel;" + method(read(MPV), "private void recordAndNotifyAdblock(String url, HlsAdblockPipeline.Outcome outcome)") + "}"
                + "static class AdBlockStats { long totalBlocked; Map<String,Long> siteBlocked = new HashMap<>(), pipelineCounts = new HashMap<>(), ruleCounts = new HashMap<>();"
                + method(bean, "public Map<String, Long> getSiteBlocked()")
                + method(bean, "public Map<String, Long> getPipelineCounts()")
                + method(bean, "public Map<String, Long> getRuleCounts()")
                + method(bean, "public void incrementBlocks(String siteKey, String pipeline, String ruleId, long count)")
                + method(bean, "private void incrementBlocks(String siteKey, String pipeline, String ruleId, long count, boolean includeTotal)")
                + method(bean, "private static void merge(Map<String, Long> target, String key, long count)")
                + method(bean, "private static long toLong(Object value)")
                + "void recordBlockLog(long t,String k,String n,String d,String p,String a,String r,double s,double v) {}"
                + "void recordBlockLogs(long t,String k,String n,String d,String p,String a,Map<String,Long> c,double v) {} }"
                + "static class AdBlockStatsStore { static AdBlockStats data = new AdBlockStats(); static int saves;"
                + "static class Executor { void execute(Runnable r) { r.run(); } } static Executor executor = new Executor();"
                + "record SiteIdentity(String siteKey,String siteName,String siteDomain) {}"
                + "static SiteIdentity resolveSiteIdentity(String key,String domain) { return new SiteIdentity(key,key,domain); }"
                + "static AdBlockStats load() { return data; } static void save(AdBlockStats value) { data = value; saves++; }"
                + method(stats, "public static void recordBlocks(String siteKeyOrDomain, String pipeline, Map<String, Long> ruleCounts,") + "}"
                + """
                    public static void reset() throws Exception {
                        Prefers.memory.values.clear(); Setting.adblockGeneration = 0;
                        App.queue.clear(); Notify.shown.clear();
                        AdBlockStatsStore.data = new AdBlockStats(); AdBlockStatsStore.saves = 0;
                        recent().clear(); System.now = 100000;
                    }
                    public static Map recent() throws Exception {
                        var field = HlsAdblockNotice.class.getDeclaredField("RECENT");
                        field.setAccessible(true); return (Map) field.get(null);
                    }
                    public static boolean enabled() { return Setting.isAdBlockNotice(); }
                    public static void enabled(boolean value) { Setting.putAdBlockNotice(value); }
                    public static Object stored() { return Prefers.memory.values.get("ad_block_notice"); }
                    public static void master(boolean value) { Setting.putAdblock(value); }
                    public static Object policy() { return Setting.adblockPolicy(); }
                    public static long generation() { return Setting.adblockPolicy().generation(); }
                    public static void time(long value) { System.now = value; }
                    public static void exit(String channel, boolean structured, boolean legacy, int count, double duration) {
                        String url = "https://video.example.test/" + channel + "/index.m3u8";
                        var outcome = new HlsAdblockPipeline.Outcome("filtered", structured, legacy, count, duration,
                            structured ? Map.of("rule-a", (long) count) : Map.of(), List.of());
                        switch (channel) {
                            case "HLS" -> new M3u8().recordAndNotify(HttpUrl.parse(url), outcome);
                            case "EXO" -> Exo.recordAndNotify(new Uri(url), outcome);
                            default -> { var mpv = new Mpv(); mpv.kernel = channel.equals("IJK") ? PlayerSetting.IJK : PlayerSetting.MPV;
                                mpv.recordAndNotifyAdblock(url, outcome); }
                        }
                    }
                    public static long total() { return AdBlockStatsStore.data.totalBlocked; }
                    public static long pipelineCount(String channel) { return AdBlockStatsStore.data.pipelineCounts.getOrDefault(channel, 0L); }
                    public static int saves() { return AdBlockStatsStore.saves; }
                    public static int queued() { return App.queue.size(); }
                    public static Object shown() { return List.copyOf(Notify.shown); }
                    public static void drain() { var copy = List.copyOf(App.queue); App.queue.clear(); copy.forEach(Runnable::run); }
                }
                """;
        add(sources, "NoticeFixture.java", generated);
        Object compiler = Class.forName("javax.tools.ToolProvider").getMethod("getSystemJavaCompiler").invoke(null);
        assertNotNull("A JDK compiler is required", compiler);
        List<String> args = new ArrayList<>(List.of("-proc:none", "-encoding", "UTF-8", "-classpath", output.toString(), "-d", output.toString()));
        args.addAll(sources);
        ByteArrayOutputStream errors = new ByteArrayOutputStream();
        int result = (Integer) Class.forName("javax.tools.Tool").getMethod("run",
                java.io.InputStream.class, java.io.OutputStream.class, java.io.OutputStream.class, String[].class)
                .invoke(compiler, null, errors, errors, args.toArray(new String[0]));
        assertEquals(errors.toString(StandardCharsets.UTF_8), 0, result);
        loader = new URLClassLoader(new URL[]{output.toUri().toURL()}, null);
        fixture = loader.loadClass("NoticeFixture");
    }

    @AfterClass
    public static void closeFixture() throws Exception {
        if (loader != null) loader.close();
        if (output != null) try (var files = Files.walk(output)) {
            for (Path file : files.sorted(Comparator.reverseOrder()).toList()) Files.delete(file);
        }
    }

    @Before public void resetFixture() throws Exception { call("reset"); }

    @Test public void unsetPreferenceDefaultsOn() throws Exception {
        assertNull(call("stored"));
        assertEquals(true, call("enabled"));
        assertNull("reading must not write a default", call("stored"));
    }

    @Test public void offAndOnRoundTripThroughBooleanPreferenceStorage() throws Exception {
        call("enabled", false);
        assertEquals(false, call("stored"));
        assertEquals(false, call("enabled"));
        call("enabled", true);
        assertEquals(true, call("stored"));
        assertEquals(true, call("enabled"));
    }

    @Test public void noticeToggleLeavesFilteringPolicyAndGenerationUnchanged() throws Exception {
        Object before = call("policy");
        call("enabled", false);
        assertEquals(before, call("policy"));
        call("enabled", true);
        assertEquals(before, call("policy"));
        call("master", false);
        assertEquals(1L, call("generation"));
        Object disabled = call("policy");
        call("enabled", false);
        call("enabled", true);
        assertEquals(disabled, call("policy"));
    }

    @Test public void hlsExitRecordsWithoutConsumingDisabledNotice() throws Exception { assertExit("HLS"); }
    @Test public void exoExitRecordsWithoutConsumingDisabledNotice() throws Exception { assertExit("EXO"); }
    @Test public void mpvExitRecordsWithoutConsumingDisabledNotice() throws Exception { assertExit("MPV"); }
    @Test public void ijkExitRecordsWithoutConsumingDisabledNotice() throws Exception { assertExit("IJK"); }

    private static void assertExit(String channel) throws Exception {
        call("enabled", false);
        call("exit", channel, true, false, 3, 27.5);
        call("exit", channel, false, true, 0, 0.0);
        assertEquals(channel, 4L, call("total"));
        assertEquals(channel, 4L, call("pipelineCount", channel));
        assertEquals(2, call("saves"));
        assertEquals("off must not enqueue a callback", 0, call("queued"));
        assertEquals(List.of(), call("shown"));
        assertTrue("off must not consume debounce", ((Map<?, ?>) call("recent")).isEmpty());
        call("enabled", true);
        call("exit", channel, true, false, 3, 27.5);
        assertEquals(1, call("queued"));
        call("drain");
        assertEquals(List.of("已跳过 3 个广告片段，总广告时长 27.5 秒"), call("shown"));
        call("time", 129999L);
        call("exit", channel, true, false, 3, 27.5);
        assertEquals(0, call("queued"));
        assertEquals(10L, call("total"));
        call("enabled", false);
        call("time", 130000L);
        call("exit", channel, true, false, 3, 27.5);
        assertEquals(100000L, ((Map<?, ?>) call("recent")).values().iterator().next());
        call("enabled", true);
        call("exit", channel, false, true, 0, 0.0);
        assertEquals(1, call("queued"));
        call("drain");
        assertEquals(List.of("已跳过 3 个广告片段，总广告时长 27.5 秒", "已跳过 1 个广告片段"), call("shown"));
        assertEquals(14L, call("total"));
        assertEquals(6, call("saves"));
        call("time", 160000L);
        call("exit", channel, false, false, 0, 0.0);
        assertEquals(14L, call("total"));
        assertEquals(0, call("queued"));
    }

    @Test public void bothSettingsRowsUseTheSameIndependentPreference() throws Exception {
        for (String[] ui : new String[][]{{"leanback", "activity", "Activity", "activity_setting_ad"},
                {"mobile", "fragment", "Fragment", "fragment_setting_ad"}}) {
            String source = read("app/src/" + ui[0] + "/java/com/fongmi/android/tv/ui/" + ui[1] + "/SettingAd" + ui[2] + ".java");
            assertTrue(source.contains("mBinding.adBlockNotice.setOnClickListener(this::setAdBlockNotice)"));
            assertTrue(source.contains("mBinding.adBlockNoticeText, () -> getSwitch(Setting.isAdBlockNotice())"));
            String setter = method(source, "private void setAdBlockNotice(View view)");
            assertTrue(setter.contains("Setting.putAdBlockNotice(!Setting.isAdBlockNotice());"));
            assertTrue(setter.contains("setText();"));
            assertFalse(setter.contains("putAdblock("));
            String layout = read("app/src/" + ui[0] + "/res/layout/" + ui[3] + ".xml");
            assertTrue(layout.contains("@+id/adBlockNotice\""));
            assertTrue(layout.contains("@+id/adBlockNoticeText\""));
            assertTrue(layout.contains("@string/setting_ad_notice"));
        }
    }

    private static Object call(String name, Object... args) throws Exception {
        Class<?>[] types = new Class<?>[args.length];
        for (int i = 0; i < args.length; i++) types[i] = args[i] instanceof Boolean ? boolean.class
                : args[i] instanceof Integer ? int.class : args[i] instanceof Long ? long.class
                : args[i] instanceof Double ? double.class : String.class;
        Method method = fixture.getMethod(name, types);
        return method.invoke(null, args);
    }

    private static void add(List<String> sources, String name, String source) throws Exception {
        Path file = output.resolve(name);
        Files.writeString(file, source, StandardCharsets.UTF_8);
        sources.add(file.toString());
    }

    private static String method(String source, String signature) {
        int start = source.indexOf(signature);
        assertTrue("missing method: " + signature, start >= 0);
        assertEquals("ambiguous method: " + signature, start, source.lastIndexOf(signature));
        int open = source.indexOf('{', start + signature.length());
        assertTrue("missing method body: " + signature, open >= 0);
        int depth = 0;
        for (int i = open; i < source.length(); i++) {
            if (source.charAt(i) == '{') depth++;
            if (source.charAt(i) == '}' && --depth == 0) return source.substring(start, i + 1);
        }
        throw new AssertionError("unbalanced method: " + signature);
    }

    private static String section(String source, String start, String end) {
        assertEquals(source.indexOf(start), source.lastIndexOf(start));
        assertEquals(source.indexOf(end), source.lastIndexOf(end));
        int from = source.indexOf(start), to = source.indexOf(end);
        assertTrue("missing setting section", from >= 0 && to > from);
        return source.substring(from, to);
    }

    private static String read(String relative) throws Exception {
        Path root = Files.isDirectory(Path.of("app/src/main")) ? Path.of(".") : Path.of("..");
        return Files.readString(root.resolve(relative), StandardCharsets.UTF_8);
    }
}
