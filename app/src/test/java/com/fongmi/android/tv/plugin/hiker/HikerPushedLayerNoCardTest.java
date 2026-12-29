package com.fongmi.android.tv.plugin.hiker;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

/**
 * 原生列表里点一张海报时，中间不许出现「共 N 集」的卡片层。
 *
 * <p>海阔的作品页（歌单/专辑/听书/短剧）在规则里就是详情：点海报做的那一步目录请求，
 * 返回的响应会带 {@code open_detail}，宿主据此直接开详情。以前的做法是「先把这张卡画出来，
 * 再自动点它进详情」，于是用户看到「海报 → 卡片 → 详情」，返回键还落在那张卡上。
 *
 * <p>这里守住三件事（手机端与电视端各一份）：
 * <ol>
 *   <li>推出来的这一层带着 {@code pushed} 标记，首屏回来前先判形态；</li>
 *   <li>判成详情形态时保持中间转圈，不把那张卡画出来，紧接着开详情并撤层；</li>
 *   <li>{@code open_detail} 是消耗式的，判形态读到的值必须原样传给开详情那一步，不许二次读取。</li>
 * </ol>
 */
public class HikerPushedLayerNoCardTest {

    private static final String MOBILE_TYPE = "src/mobile/java/com/fongmi/android/tv/ui/fragment/TypeFragment.java";
    private static final String MOBILE_FOLDER = "src/mobile/java/com/fongmi/android/tv/ui/fragment/FolderFragment.java";
    private static final String LEANBACK_TYPE = "src/leanback/java/com/fongmi/android/tv/ui/fragment/TypeFragment.java";
    private static final String LEANBACK_FOLDER = "src/leanback/java/com/fongmi/android/tv/ui/fragment/FolderFragment.java";

    @Test
    public void mobilePushedLayerDecidesShapeBeforeDrawingTheCard() throws Exception {
        String type = readSource(MOBILE_TYPE);
        assertTrue(type.contains("getArguments().getBoolean(\"pushed\", false)"));
        String adapter = methodBody(type, "private void setAdapter(Result result)");
        int decide = adapter.indexOf("isPushedLayer() && !mShapeDecided");
        int progress = adapter.indexOf("mBinding.progressLayout.showProgress()");
        assertTrue("判形态要先于显示列表", decide > 0 && progress > decide);
        // open_detail 只能读一次：读到的值要传给开详情那一步
        assertTrue(adapter.contains("openDetailIfAsked(result, openDetail)"));
        String open = methodBody(type, "private void openDetailIfAsked(Result result, String openDetail)");
        assertFalse("不许二次读取 open_detail", open.contains("getOpenDetail()"));
        // 撤层：详情开完把这层从回退栈里拿掉，返回直达列表
        assertTrue(open.contains("dropPushedLayer()"));
        String folder = readSource(MOBILE_FOLDER);
        assertTrue(folder.contains("putBoolean(\"pushed\", true)"));
        assertTrue(folder.contains("public void dropPushedLayer()"));
    }

    @Test
    public void leanbackPushedLayerDecidesShapeBeforeDrawingTheCard() throws Exception {
        String type = readSource(LEANBACK_TYPE);
        assertTrue(type.contains("getArguments().getBoolean(\"pushed\", false)"));
        String adapter = methodBody(type, "private void setAdapter(Result result)");
        int decide = adapter.indexOf("isPushedLayer() && !mShapeDecided");
        int progress = adapter.indexOf("mBinding.progressLayout.showProgress()");
        assertTrue(decide > 0 && progress > decide);
        assertTrue(adapter.contains("openDetailIfAsked(result, openDetail)"));
        String open = methodBody(type, "private void openDetailIfAsked(Result result, String openDetail)");
        assertFalse(open.contains("getOpenDetail()"));
        assertTrue(open.contains("dropPushedLayer()"));
        String folder = readSource(LEANBACK_FOLDER);
        assertTrue(folder.contains("putBoolean(\"pushed\", true)"));
        assertTrue(folder.contains("public void dropPushedLayer()"));
    }

    private static String readSource(String relative) throws Exception {
        Path moduleRelative = Path.of(relative);
        Path path = Files.exists(moduleRelative) ? moduleRelative : Path.of("app").resolve(relative);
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
