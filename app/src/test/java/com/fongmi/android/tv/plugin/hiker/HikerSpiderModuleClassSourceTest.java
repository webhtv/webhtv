package com.fongmi.android.tv.plugin.hiker;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

/**
 * 聚合类小程序（聚合大全V2）在宿主原生列表里的映射，以及音频直链的分流。
 *
 * <p>这一页的条目分两类「导航」：icon_5 的影视/音乐/听书/短剧/直播是**大类**（脚本写 ak_module 再 refreshPage，
 * 切的是整页模块），scroll_button 的精选推荐/电影/剧集/综艺/动漫是**子类**（脚本写 sd_cls）。
 * 以前的判据只认 scroll_button 行，于是大类被当成影片进了海报墙、子类被当成分类栏，
 * chips 行又没有组名，chipFilterGroups 一个组都产不出来（日志 filters=0），子类在宿主里无处可放。
 *
 * <p>音频同理：kuwo 的 {@code .flac} 不在 Sniffer 的 SNIFFER 正则里，被判成 parse=1 丢给 WebView 嗅探；
 * 而音乐播放器的入口又被「音频站点白名单」挡住（站点名里没有 {@code [音]}/{@code [听]}）。
 *
 * <p>只做源码断言：编译环境没有 JDK 工具链时，靠它守住这几处语义不被改回去。
 */
public class HikerSpiderModuleClassSourceTest {

    private static final String SPIDER = "com/fongmi/android/tv/plugin/hiker/HikerSpider.java";
    private static final String AUDIO_UTIL = "com/fongmi/android/tv/utils/AudioUtil.java";
    private static final String AUDIO_ACTIVITY = "com/fongmi/android/tv/ui/activity/AudioActivity.java";

    @Test
    public void iconModuleCardsBecomeClassesAndChipRowBecomesFilters() throws Exception {
        String source = readSource(SPIDER);
        // 大类判据：icon* + @lazyRule + refreshPage，且没有 @rule= 目录载荷（顺丰那种目录入口不受影响）
        String moduleSwitch = methodBody(source, "private boolean isModuleSwitch(ArticleList item)");
        assertTrue(moduleSwitch.contains("col.startsWith(\"icon\")"));
        assertTrue(moduleSwitch.contains("\"@lazyRule=\""));
        assertTrue(moduleSwitch.contains("refreshPage"));
        assertTrue(moduleSwitch.contains("!url.contains(\"@rule=\")"));
        // 大类行 → 分类栏：homeContent 先认大类，再退回原来的 chips 分类
        String home = methodBody(source, "public String homeContent(boolean filter)");
        assertTrue(home.contains("mode=module-classes"));
        // 大类分支要压在原 chips 分类分支之前（cateClasses 先跑只是为了顺手记下标 chip 的真实地址）
        assertTrue(home.indexOf("if (moduleClasses.length() > 0)") < home.indexOf("} else if (cateClasses.length() > 0)"));
        // 子类 chips 行在模块模式下变成「分类」筛选组，进分类页时也一样（否则进大类后筛选条是空的）
        String groups = methodBody(source, "private JSONArray moduleFilterGroups(List<ArticleList> items)");
        assertTrue(groups.contains("chipFilterGroups(items)"));
        assertTrue(groups.contains("chipsGroupValues(pickClassRow(items))"));
        assertTrue(groups.contains("FILTER_KEY + \""));
        String dyn = methodBody(source, "private String dynContent(ArticleListRule rule, String payload, int page, HashMap<String, String> extend)");
        assertTrue(dyn.contains("moduleRow(items) != null"));
        assertTrue(dyn.contains("moduleFilterGroups(items)"));
    }

    @Test
    public void moduleCardsAndFoldChipAreNotContentOrClasses() throws Exception {
        String source = readSource(SPIDER);
        // 大类卡不再进海报墙
        String contents = methodBody(source, "private List<ArticleList> contents(List<ArticleList> items)");
        assertTrue(contents.contains("isModuleSwitch(item)"));
        // ➥ 折叠开关（sd_fold）不算分类：日志里 classes=6 而真分类只有 5 个
        String fold = methodBody(source, "private boolean isFoldClick(String url)");
        assertTrue(fold.contains("MY_RULE.group"));
        assertTrue(fold.contains("FOLD_VAR.matcher(url).find()"));
        assertTrue(source.contains("FOLD_VAR = java.util.regex.Pattern.compile("));
    }

    @Test
    public void currentModuleIsReadFromTheRuleVariableBeforeTrustingColour() throws Exception {
        String source = readSource(SPIDER);
        String selected = methodBody(source, "private String selectedModuleId(List<ArticleList> items)");
        // 先读规则自己的状态变量（getMyVar），读不到才退到「唯一一项被标色」
        assertTrue(selected.contains("HikerEngine.lazyRule(\"js:getMyVar('\" + key + \"','')\""));
        assertTrue(selected.indexOf("getMyVar") < selected.indexOf("moduleTitleMarked"));
        assertTrue(selected.contains("markedCount == 1"));
        // 认不出就不挂筛选：挂错模块的子类，点一下取回的是空页面
        String filters = methodBody(source, "private JSONObject moduleFilters(List<ArticleList> items)");
        assertTrue(filters.contains("if (TextUtils.isEmpty(tid))"));
    }

    @Test
    public void audioFilesAreDirectAndReachTheMusicPlayer() throws Exception {
        String spider = readSource(SPIDER);
        // 音频直链不该被当成「需要嗅探」：.flac 不在 Sniffer.SNIFFER 正则里
        assertTrue(spider.contains("|| com.fongmi.android.tv.utils.AudioUtil.isAudioUrl(sniffUrl)"));
        String direct = spider.substring(spider.indexOf("boolean direct = !sniffUrl.startsWith(\"hiker://\")"));
        assertTrue(direct.contains("Sniffer.isVideoFormat(sniffUrl)"));
        // 白名单不再一刀切：链接本身是音频文件时也要进音乐播放器
        String util = readSource(AUDIO_UTIL);
        String should = methodBody(util, "public static boolean shouldRouteAudio(String key, Result result)");
        assertTrue(should.indexOf("isAudioSiteEnabled(key)") < should.indexOf("isAudioSiteExplicitlyDisabled(key, siteName(key))"));
        assertTrue(should.contains("return isAudio(result);"));
        String activity = readSource(AUDIO_ACTIVITY);
        String start = methodBody(activity, "public static boolean startIfAudio(Activity activity, String playbackKey, String siteKey, String flag, String vodName, String vodPic, List<Episode> episodes, int index, Result result, long timeout)");
        assertTrue(start.contains("AudioUtil.shouldRouteAudio(siteKey, result)"));
        assertFalse(start.contains("if (!AudioUtil.isAudioSiteEnabled(siteKey)) return false;"));
    }

    private static String readSource(String relative) throws Exception {
        Path moduleRelative = Path.of("src", "main", "java").resolve(relative);
        Path path = Files.exists(moduleRelative) ? moduleRelative : Path.of("app").resolve(moduleRelative);
        return Files.readString(path, StandardCharsets.UTF_8).replace("\r\n", "\n");
    }

    private static String methodBody(String source, String signature) {
        int start = source.indexOf(signature);
        assertTrue("source is missing " + signature, start >= 0);
        int open = source.indexOf('{', start + signature.length());
        assertTrue("source is missing the body of " + signature, open > start);
        int depth = 0;
        for (int i = open; i < source.length(); i++) {
            char current = source.charAt(i);
            if (current == '{') depth++;
            else if (current == '}' && --depth == 0) return source.substring(start, i + 1);
        }
        throw new AssertionError("unclosed body for " + signature);
    }
}
