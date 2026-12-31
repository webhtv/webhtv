package com.fongmi.android.tv.plugin.hiker;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

/**
 * 海阔变量域命名空间的结构性断言：小程序变量与页面变量必须分开存。
 *
 * <p>起因（真机日志）：探色视频 首页/进入分类前 {@code putMyVar('vodhost', …)} 存下取流域名，
 * 进分类（宿主「新开一层」清页面变量）后表被清空，条目脚本 {@code getMyVar('vodhost')} 拿到
 * undefined，12 条地址全变成 {@code undefined/videos/2025…/index.m3u8}，播放页取不到 host。
 *
 * <p>根因是 {@code putMyVar} 落进了页面变量的 {@code pv:} 命名空间，于是被「清页面变量」一并清掉；
 * 同时 {@code clearVarByRule} 只比 {@code 规则名@}，与带前缀的键永远对不上，规则调它等于空跑。
 * 这里守住三条：小程序变量有自己的前缀、页面变量清理只动页面变量、按规则清理能对上真实键。
 */
public class HikerVarNamespaceTest {

    private static final String ENGINE = "com/fongmi/hiker/service/parser/JSEngine.java";

    @Test
    public void myVarHasItsOwnNamespace() throws Exception {
        String source = readCoreSource(ENGINE);
        assertTrue("小程序变量必须有独立前缀", source.contains("MY_VAR_PREFIX"));
        String put = methodBody(source, "public void putMyVar(");
        assertTrue("putMyVar 不能写进页面变量命名空间", put.contains("putMyVarValue(rule + \"@\" + res, o2)"));
        String get = methodBody(source, "public String getMyVar(");
        assertTrue("getMyVar 必须读小程序变量命名空间", get.contains("getMyVarValue(rule + \"@\" + res, defaultVal)"));
        String clear = methodBody(source, "public void clearMyVar(");
        assertTrue("clearMyVar 必须按同一前缀删除", clear.contains("MY_VAR_PREFIX + rule + \"@\" + res"));
        String write = methodBody(source, "private void putMyVarValue(");
        assertTrue("写入用 MY_VAR_PREFIX", write.contains("MY_VAR_PREFIX + name"));
        String read = methodBody(source, "private String getMyVarValue(");
        assertTrue("读取用 MY_VAR_PREFIX", read.contains("MY_VAR_PREFIX + name"));
    }

    @Test
    public void resetPageVarsOnlyClearsPageVars() throws Exception {
        String source = readCoreSource(ENGINE);
        String body = methodBody(source, "public void resetPageVars()");
        assertTrue("只清页面变量", body.contains("startsWith(PAGE_VAR_PREFIX)"));
        assertFalse("不能顺手把小程序变量也清掉", body.contains("MY_VAR_PREFIX"));
    }

    @Test
    public void clearVarByRuleMatchesRealKeys() throws Exception {
        String source = readCoreSource(ENGINE);
        String body = methodBody(source, "public void clearRuleVars(String ruleTitle)");
        assertTrue("要清该规则的小程序变量", body.contains("MY_VAR_PREFIX + rule + \"@\""));
        assertTrue("也要清历史遗留的页面变量键", body.contains("PAGE_VAR_PREFIX + rule + \"@\""));
        assertFalse("不能再用不带前缀的裸比较", body.contains("String prefix = rule + \"@\""));
    }

    private static String readCoreSource(String relative) throws Exception {
        Path moduleRelative = Path.of("src", "main", "java").resolve(relative);
        Path path = Files.exists(moduleRelative) ? moduleRelative
                : Path.of("..", "hiker-core", "src", "main", "java").resolve(relative);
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
