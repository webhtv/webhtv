package com.fongmi.android.tv.plugin.hiker;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

/**
 * 两个结构性断言，守的是「只有一处实现」：
 *
 * <ul>
 *   <li>懒加载线路：详情里只给线路名、剧集留空的线路，原生详情页（双端 VideoActivity）切到它时
 *       必须向站点取一次（{@code Spider.lineContent}）。以前只有 TMDB 详情页做，原生端点 chip
 *       什么都不发生、列表也不换段。</li>
 *   <li>海阔视图正文：小说正文必须交给宿主阅读器（reader.html），不能只回页面浮层 ——
 *       浮层里没有书架、没有目录、没有进度。</li>
 * </ul>
 */
public class HikerLazyLineReaderTest {

    private static final String MOBILE_VIDEO = "app/src/mobile/java/com/fongmi/android/tv/ui/activity/VideoActivity.java";
    private static final String LEANBACK_VIDEO = "app/src/leanback/java/com/fongmi/android/tv/ui/activity/VideoActivity.java";
    private static final String SESSION = "app/src/main/java/com/fongmi/android/tv/plugin/hiker/HikerPageSession.java";
    private static final String BRIDGE = "app/src/main/java/com/fongmi/android/tv/plugin/hiker/HikerViewBridge.java";
    private static final String ROUTER = "app/src/main/java/com/fongmi/android/tv/ui/novel/NovelRouter.java";

    @Test
    public void bothEndsResolveLazyFlagBeforeBindingEpisodes() throws Exception {
        for (String file : new String[]{MOBILE_VIDEO, LEANBACK_VIDEO}) {
            String source = read(file);
            String click = methodBody(source, "public void onItemClick(Flag item)");
            assertTrue(file + " 切线路前必须先判这条线路的剧集是不是待取",
                    click.contains("HikerLazyFlag.needsFetch("));
            String body = methodBody(source, "private void fetchLazyFlag(Flag flag)");
            assertTrue(file + " 取回后要把剧集回填到这条线路本身", body.contains("mine.addAll(episodes)"));
            assertTrue(file + " 回填后要重走正常的切线路流程", body.contains("onItemClick(target)"));
        }
    }

    @Test
    public void readerTextGoesToHostReaderInsteadOfPageOverlay() throws Exception {
        String session = read(SESSION);
        // play() 体内有 JSON 字符串与注释里的花括号，按括号配对取不出方法体：这里只查关键语句。
        int textBranch = session.indexOf("readerLaunch(index, textBody, name)");
        assertTrue("正文分支要先尝试交给宿主阅读器", textBranch > 0);
        assertTrue("立不起书时才退回页面浮层",
                session.contains("if (launch != null) return launch;")
                        && session.indexOf("put(view, \"text\", textBody)") > textBranch);
        String launch = methodBody(session, "public JSONObject readerLaunch(int index, String text, String name)");
        assertTrue("阅读器启动数据必须带书身份", launch.contains("put(launch, \"vod\", page.vodId)"));
        assertTrue("阅读器启动数据必须带章节表", launch.contains("put(launch, \"chapters\", chapters)"));
        String bridge = read(BRIDGE);
        assertTrue("桥要认「正文」结果并转给宿主", bridge.contains("host.onRead(result)"));
        String router = read(ROUTER);
        String open = methodBody(router, "public static boolean openHikerReader(Context ctx, org.json.JSONObject launch)");
        assertTrue("宿主阅读器按站点书拉起", open.contains("WebReaderActivity.EXTRA_SITE_KEY"));
        assertTrue("章节表要一起交过去", open.contains("WebReaderActivity.cacheLargeData(text, chapters)"));
    }

    @Test
    public void pageEpisodeFilteringIsNotDuplicated() throws Exception {
        String session = read(SESSION);
        String queue = methodBody(session, "private JSONObject queueRequest(int index, String content, String playUrl, JSONObject header, int parse)");
        assertTrue("播放与阅读器共用同一份剧集过滤", queue.contains("collectEpisodeItems(page, readPage)"));
        assertFalse("播放路径不该再自己过滤一遍推荐卡", queue.contains("otherVodVid(link, pageVid)"));
    }

    private static String read(String relative) throws Exception {
        return Files.readString(Path.of(relative), StandardCharsets.UTF_8).replace("\r\n", "\n");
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
