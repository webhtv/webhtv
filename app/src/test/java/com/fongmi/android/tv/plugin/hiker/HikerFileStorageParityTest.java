package com.fongmi.android.tv.plugin.hiker;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

/**
 * 海阔宿主「文件读写这一层」与 8.83 本体一致性的源码断言。
 *
 * <p>起因（真机日志）：小程序 preRule 用 {@code writeFile('hiker://files/rules/Apollo/<标题>.js', …)}
 * 把模块落盘，首页 {@code $.require("Apollo")} 再去读这个文件，结果读回空串
 * （{@code require 取不到页面内容，按空串返回}）→ {@code baseParse 找不到} → 首页 0 条。
 *
 * <p>根因是私有根接错：本体 {@code JSEngine.getFilesDir()} 是 {@code rootDir/rules/files/}，
 * 只有它是「私有区」；宿主把它接成了公开根 {@code HikerEnv.filesRoot()} 本身，于是
 * {@code stringToFile} 里「私有目录不许公开读写」的守卫把整片 {@code hiker://files} 都判成私有区，
 * 所有公开写都被静默丢弃。这里守住几条结构性事实，防止再退回「私有根 = 公开根」：
 * <ol>
 *   <li>私有根是 files 下的 rules/files 子目录，JS 插件根是 rules/js；</li>
 *   <li>公开读/写只拦这两个区，不再拦整片 hiker://files；</li>
 *   <li>writeFile/saveFile/readFile 带本体同位的 mode 入参（1=AES、0=明文），
 *       且 JS 包装层对 defaultInt 用 {@code != null} 判据，否则规则显式写 mode:0 会被顶成 1；</li>
 *   <li>fetch 读本地文件走「公开读」口径，与本体 fetchByHiker 相同。</li>
 * </ol>
 */
public class HikerFileStorageParityTest {

    private static final String ENGINE = "com/fongmi/hiker/service/parser/JSEngine.java";

    @Test
    public void privateRootIsNotThePublicRoot() throws Exception {
        String source = readCoreSource(ENGINE);
        String filesDir = methodBody(source, "public static String getFilesDir()");
        // 私有根必须落在 rules/files 下（本体 rootDir/rules/files），不能等于公开根本身
        assertTrue(filesDir.contains("new File(HikerEnv.filesRoot(), \"rules\""));
        assertTrue(filesDir.contains("files"));
        String jsDir = methodBody(source, "public static String getJsDir()");
        assertTrue(jsDir.contains("new File(HikerEnv.filesRoot(), \"rules\""));
        assertTrue(jsDir.contains("js"));
    }

    @Test
    public void publicWriteOnlyBlocksPrivateAndPluginAreas() throws Exception {
        String source = readCoreSource(ENGINE);
        String write = methodBody(source, "private void stringToFile(String content, String path, String rule, boolean encrypt)");
        // 公开写（rule 为空）只拦私有根与插件目录
        assertTrue(write.contains("path.contains(getFilesDir()) || inJsDir(path)"));
        // 老实现把 inJsDir 写成「插件目录里一律不许写」，本体只拦带扩展名/global 的文件
        String inJs = methodBody(source, "public static boolean inJsDir(String path)");
        assertTrue(inJs.contains("contains(\".\")"));
        assertTrue(inJs.contains("\"global\""));
        // 私有读/公开读都必须能区分 decrypt 与私有区
        String read = methodBody(source, "private String fileToString(File file, String rule, boolean decrypt)");
        assertTrue(read.contains("if (!decrypt) return getContentByCharsetDetect(path);"));
        assertTrue(read.contains("path.contains(getFilesDir())"));
    }

    @Test
    public void modeParameterMatchesTheOfficialPosition() throws Exception {
        String source = readCoreSource(ENGINE);
        // 入参位次与本体一致：writeFile/saveFile/readFile 都是 (…, mode, ruleTitleKey)
        assertTrue(count(source, "@Parameter(defaultInt = 1, value = \"mode\")") >= 3);
        assertTrue(methodBody(source, "public void writeFile(").contains("modeEncrypt(mode)"));
        assertTrue(methodBody(source, "public void saveFile(").contains("modeEncrypt(mode)"));
        assertTrue(methodBody(source, "public String readFile(").contains("modeEncrypt(mode)"));
        assertTrue(methodBody(source, "public void writeHexFile(").contains("path.contains(getFilesDir()) || inJsDir(path)"));
    }

    @Test
    public void defaultIntKeepsExplicitZero() throws Exception {
        String source = readCoreSource(ENGINE);
        // 本体：paramN = paramN != null ? paramN : defaultInt。用 `||` 会把 mode:0 顶成 1。
        assertTrue(source.contains("\" != null ? param\""));
        assertFalse(source.contains(".append(\" || \").append(defaultInt)"));
    }

    @Test
    public void fetchReadsLocalFileAsPublicRead() throws Exception {
        String source = readCoreSource(ENGINE);
        // 真正读文件的是带 inputStream 的四个参数版本（三参数只是转发）
        String fetch = methodBody(source, "private Object fetchByHiker(String url, Object rule, boolean toHex, boolean inputStream)");
        assertTrue(fetch.contains("fileToString(file, null, true)"));
        // 未命中/读成空都要留痕：规则拿到的只是空串，界面表现就是「0 条」，没有日志就无从判断
        assertTrue(fetch.contains("fetch 本地文件不存在"));
        assertTrue(fetch.contains("fetch 本地文件读成空串"));
        // 写盘同理：被私有区/插件区守卫拦下时必须打 WARN，成功时按磁盘实际大小回读落日志
        String write = methodBody(source, "private void stringToFile(String content, String path, String rule, boolean encrypt)");
        assertTrue(write.contains("写文件被拒：私有区/插件区不接受公开写"));
        assertTrue(write.contains("writeAndLog("));
        String writeAndLog = methodBody(source, "private void writeAndLog(String content, String path, String kind)");
        assertTrue(writeAndLog.contains("file.length()"));
    }

    @Test
    public void shareAndImportDropPrivateStorage() throws Exception {
        String filter = readCoreSource("com/fongmi/hiker/constants/JSONPreFilter.java");
        // 本体 getShareFilter = filter0 + storage + pageList；getSimpleFilter = filter0 + storage
        String share = methodBody(filter, "public static SimplePropertyPreFilter getShareFilter()");
        assertTrue(share.contains("\"storage\""));
        assertTrue(share.contains("\"pageList\""));
        String simple = methodBody(filter, "public static SimplePropertyPreFilter getSimpleFilter()");
        assertTrue(simple.contains("\"storage\""));
        String filter0 = methodBody(filter, "private static SimplePropertyPreFilter filter0()");
        assertTrue(filter0.contains("\"lastUseTime\""));
        assertTrue(filter0.contains("\"displayName\""));

        String store = readStoreSource();
        // 分享口令与小程序包都必须按排除名单过滤，不能原样把 storage 带出去
        assertTrue(methodBody(store, "public static String toCommand(String id)").contains("shareJson(json)"));
        assertTrue(methodBody(store, "private static JSONObject shareJson(JSONObject json)")
                .contains("getShareFilter().getExcludes()"));
        assertTrue(methodBody(store, "private static String save(JSONObject json)").contains("json.remove(\"storage\")"));
    }

    private static String readStoreSource() throws Exception {
        return Files.readString(Path.of("src", "main", "java", "com", "fongmi", "android", "tv",
                "plugin", "hiker", "HikerSiteStore.java"), StandardCharsets.UTF_8).replace("\r\n", "\n");
    }

    @Test
    public void privateFilesKeepDataAcrossTheRootFix() throws Exception {
        String source = readCoreSource(ENGINE);
        String privateFile = methodBody(source, "private File privateFile(String rule, String name)");
        // 老版本私有文件落在公开根下，读取时就地搬到新私有根；但不许抢公开 rules/ 下的文件
        assertTrue(privateFile.contains("HikerEnv.filesRoot()"));
        assertTrue(privateFile.contains("publicRules"));
        assertTrue(privateFile.contains("renameTo"));
    }

    @Test
    public void fetchInputStreamOptionReturnsAnOpenStream() throws Exception {
        String http = readCoreSource("com/fongmi/hiker/service/parser/HttpHelper.java");
        // 本体：toHex 与 inputStream 是两个独立开关
        assertTrue(http.contains("inputStream = readBool(op, \"inputStream\", false);"));
        // 本地文件/私有协议与 http 都要能把流交出去，且关流时连带关掉连接
        assertTrue(http.contains("Object fetch(String path, boolean toHex, boolean inputStream);"));
        assertTrue(http.contains("new ResponseStream(responseBody.byteStream(), response)"));
        String engine = readCoreSource(ENGINE);
        assertTrue(methodBody(engine, "private Object fetchByHiker(String url, Object rule, boolean toHex, boolean inputStream)")
                .contains("return FileUtil.fileToInputStream(filePath);"));
        // JS 包装层必须给 InputStream 留例外，否则会被 retStr + '' 变成 "[object …]"
        assertTrue(engine.contains("if(retStr instanceof java.io.InputStream) return retStr;"));
    }

    @Test
    public void publicItemsLiveInTheOfficialFile() throws Exception {
        String engine = readCoreSource(ENGINE);
        // 本体把公共条目存在 hiker://files/rules/_item00.json，规则之间、用户与规则之间共用一份
        assertTrue(engine.contains("\"hiker://files/rules/_item00.json\""));
        String set = methodBody(engine, "public void setPublicItem(");
        String get = methodBody(engine, "public String getPublicItem(");
        String clear = methodBody(engine, "public void clearPublicItem(");
        assertTrue(set.contains("writePublicItemTable("));
        assertTrue(get.contains("readPublicItemTable()"));
        assertTrue(clear.contains("writePublicItemTable("));
        // 不能再写回 prefs
        assertFalse(set.contains("kvPut"));
        assertFalse(clear.contains("kvPut"));
    }

    @Test
    public void setItemKeepsOfficialSizeGuards() throws Exception {
        String engine = readCoreSource(ENGINE);
        String setItem = methodBody(engine, "private void setItemNow(String key, String value, String r)");
        assertTrue(setItem.contains("1048576"));
        assertTrue(setItem.contains("524288"));
        assertTrue(setItem.contains("私有存储内容过大（1MB）"));
        assertTrue(setItem.contains("内容过大（512K）"));
    }

    private static String readCoreSource(String relative) throws Exception {
        Path moduleRelative = Path.of("src", "main", "java").resolve(relative);
        Path path = Files.exists(moduleRelative) ? moduleRelative
                : Path.of("..", "hiker-core", "src", "main", "java").resolve(relative);
        return Files.readString(path, StandardCharsets.UTF_8).replace("\r\n", "\n");
    }

    private static int count(String source, String needle) {
        int result = 0;
        int from = 0;
        while (true) {
            int at = source.indexOf(needle, from);
            if (at < 0) return result;
            result++;
            from = at + needle.length();
        }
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
