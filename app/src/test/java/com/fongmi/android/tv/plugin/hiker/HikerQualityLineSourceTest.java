package com.fongmi.android.tv.plugin.hiker;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

/**
 * 「当前音质/画质」这类状态选择组在海阔里是**线路**，不是剧集。
 *
 * <p>聚合大全V2 的音乐详情脚本 {@code zydata} 里，{@code yinzhi(d)} 把 4 个档位 chip
 * （无损/高品/标准/流畅，{@code col_type: flex_button}）塞在歌曲前面，点它们只
 * {@code putMyVar('zy_br',…)} + {@code updateItem('zyq'+j,…)} + {@code return "hiker://empty"}；
 * 真正的取流脚本 {@code zyPlayInner} 在播放时才读 {@code zy_br}。
 *
 * <p>以前的 {@code isEpisodeItem} 只挡「点了就重刷当前页」的控件，挡不住这种「只改自身状态再返回
 * hiker://empty」的选择组，于是播放页的队列头部多出「1.无损 2.高品 3.标准 4.流畅」四集，
 * 而且点它们播的还是原来那一档。这里守住三件事：
 * <ol>
 *   <li>状态选择组不算剧集；</li>
 *   <li>一整个选择组行 → 若干条线路，线路名就是 chip 名；</li>
 *   <li>每条线路的剧集都裹着这条线路的 chip 脚本，播放前先置档位再解析剧集地址。</li>
 * </ol>
 */
public class HikerQualityLineSourceTest {

    private static final String SPIDER = "com/fongmi/android/tv/plugin/hiker/HikerSpider.java";
    private static final String SESSION = "com/fongmi/android/tv/plugin/hiker/HikerPageSession.java";

    @Test
    public void stateChipRowIsNotEpisodes() throws Exception {
        String source = readSource(SPIDER);
        String isEpisode = methodBody(source, "public static boolean isEpisodeItem(ArticleList item)");
        assertTrue(isEpisode.contains("isStateChip(url)"));
        String chip = methodBody(source, "static boolean isStateChip(String url)");
        // 「改自己样式 + 返回 hiker://empty」两条同时成立才算选择组；只凭 hiker://empty 会把「收藏」也算进来。
        assertTrue(chip.contains("\"updateItem(\""));
        assertTrue(chip.contains("\"hiker://empty\""));
        // 真取流的脚本也会 updateItem，但它带着播放包（urls/playedUrl），不能排掉
        assertTrue(chip.contains("\"urls:"));
        assertTrue(chip.contains("\"playedUrl\""));
        // 单选一条不算选择组：至少 2 条才成行
        String row = methodBody(source, "static List<ArticleList> stateChipRowAt(List<ArticleList> items, int index)");
        assertTrue(row.contains("< 2) return null"));
    }

    @Test
    public void chipRowBecomesLinesWithLineScopedEpisodes() throws Exception {
        String source = readSource(SPIDER);
        String lines = methodBody(source, "public static List<PlayListParser.Line> stateChipLines(List<ArticleList> chips, List<ArticleList> content)");
        // 线路名 = chip 名，剧集地址裹线路壳
        assertTrue(lines.contains("stripHtml(chip.getTitle())"));
        assertTrue(lines.contains("lineScopedUrl(chipUrl, link)"));
        assertTrue(lines.contains("if (!isEpisodeItem(item)) continue"));
        // 详情页：有档位选择组就按线路交付，不再按分组标题切/枚举 chip
        int chipAt = source.indexOf("firstStateChipRow(items)");
        int groupedAt = source.indexOf("groupedLines(content)");
        assertTrue("详情页要先认档位选择组", chipAt > 0);
        assertTrue("档位线路必须早于按分组标题切线路", groupedAt > chipAt);
        assertTrue(source.contains("stateChipLines(chipRow, content)"));
    }

    @Test
    public void playingALineRunsItsChipScriptFirst() throws Exception {
        String source = readSource(SPIDER);
        // 大方法里带花括号的字符串不少，用定长窗口而不是帮助函数的括号配平
        int playerAt = source.indexOf("public String playerContent(String flag, String id, List<String> vipFlags)");
        assertTrue(playerAt > 0);
        String player = source.substring(playerAt, playerAt + 4000);
        int chip = player.indexOf("chipUrlOfScoped(url)");
        int raw = player.indexOf("url.startsWith(RAW_ID)");
        assertTrue("先跑线路 chip 置档位，再解原地址", chip >= 0 && raw > chip);
        assertTrue(player.contains("clickRule(chipUrl, rule())"));
        // 线路壳自己能解回剧集原地址（播放包、暂存键都用原始地址）
        assertTrue(source.contains("static String episodeUrlOfScoped(String url)"));
        assertTrue(source.contains("static String chipUrlOfScoped(String url)"));
        assertFalse("线路壳里的分隔符不能被当成播放列表的 $ / # 分隔", source.contains("LINE_ID + chipUrl"));
    }

    @Test
    public void viewQueueAlsoUsesLinesAndPositionsOnTheCurrentTier() throws Exception {
        String session = readSource(SESSION);
        int queueAt = session.indexOf("private JSONObject queueRequest(int index, String content, String playUrl, JSONObject header, int parse)");
        assertTrue(queueAt > 0);
        String queue = session.substring(queueAt, queueAt + 6000);
        assertTrue(queue.contains("HikerSpider.firstStateChipRow(page.raw)"));
        assertTrue(queue.contains("HikerSpider.stateChipLines(chipRow, contentItems)"));
        // 定位集必须是「当前档位线路」里那一集，否则播放页从第 1 集开始
        assertTrue(queue.contains("HikerSpider.lineScopedUrl(chipUrl, episodeUrl)"));
        // 档位线路要在「按分组标题定线路名」之前处理：否则 chip 行仍会被当成筛选/分组名走另一条路
        assertTrue(queue.indexOf("firstStateChipRow") < queue.indexOf("HikerSpider.lineNameAt(page.raw, index)"));
    }

    @Test
    public void directoryDetailShapeUsesSameLineSourceAsDetailPage() throws Exception {
        String source = readSource(SPIDER);
        String shared = methodBody(source, "private List<PlayListParser.Line> linesOfDetailPage(ArticleListRule rule, String pageUrl, List<ArticleList> items,");
        // 一条链路一个来源：档位组 → 分组标题 → 逐条枚举，三段顺序固定
        int chip = shared.indexOf("firstStateChipRow(items)");
        int grouped = shared.indexOf("groupedLines(content)");
        int each = shared.indexOf("return detailLines(");
        assertTrue(chip > 0 && grouped > chip && each > grouped);
        assertTrue(shared.contains("stateChipLines(chipRow, content)"));
        // 目录层详情形态（dirContent）与详情页（detailContent）都必须走这一个来源，
        // 否则同一页在两处各算一遍，档位线路在一处是 4 条、在另一处被去重成 1 条
        String shape = methodBody(source, "private String detailShapeOf(ArticleListRule rule, List<ArticleList> items, String pageUrl, JSONObject data)");
        assertTrue(shape.contains("linesOfDetailPage(rule, pageUrl, items"));
        assertFalse("目录层不许自己再走一遍 detailLines", shape.contains("detailLines(rule, pageUrl, items)"));
        String detail = methodBody(source, "public String detailContent(List<String> ids)");
        assertTrue(detail.contains("linesOfDetailPage(next, pageUrl, items"));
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
