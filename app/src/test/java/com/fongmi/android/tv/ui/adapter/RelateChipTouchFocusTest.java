package com.fongmi.android.tv.ui.adapter;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

/**
 * 「相关作品」小图标的焦点策略：电视要焦点（遥控器走位），触屏不能要。
 *
 * <p>起因（真机反馈）：手机端点非当前项只是「把焦点挪过去」，要点第二次才打开 ——
 * 根因就是 chip 根布局带了 {@code focusableInTouchMode="true"}：触摸模式下第一次按下先取焦点并吞掉这次点击。
 */
public class RelateChipTouchFocusTest {

    private static final String MOBILE = "app/src/mobile/res/layout/adapter_relate.xml";
    private static final String MOBILE_GRID = "app/src/mobile/res/layout/adapter_relate_grid.xml";
    private static final String LEANBACK = "app/src/leanback/res/layout/adapter_relate.xml";
    private static final String LEANBACK_GRID = "app/src/leanback/res/layout/adapter_relate_grid.xml";
    private static final String ADAPTER = "app/src/main/java/com/fongmi/android/tv/ui/adapter/RelateAdapter.java";

    @Test
    public void mobileChipsAreNotFocusable() throws Exception {
        for (String file : new String[]{MOBILE, MOBILE_GRID}) {
            String xml = read(file);
            assertFalse(file + " 触屏端不能 focusable，否则第一次点击只挪焦点",
                    xml.contains("android:focusable="));
            assertFalse(file + " 触屏端不能 focusableInTouchMode",
                    xml.contains("android:focusableInTouchMode="));
        }
    }

    @Test
    public void leanbackChipsStayFocusable() throws Exception {
        for (String file : new String[]{LEANBACK, LEANBACK_GRID}) {
            String xml = read(file);
            assertTrue(file + " 电视端必须可聚焦（遥控器走位 + 确定键点击）",
                    xml.contains("android:focusable=\"true\""));
        }
    }

    /** 绑定处也要按端收口：布局可以分端，共用布局与 main 代码不行，只能在这里判。 */
    @Test
    public void adapterGatesFocusByLeanback() throws Exception {
        String source = read(ADAPTER);
        assertTrue("chip 的 focusable 只能按电视端开", source.contains("setFocusable(tv)"));
        assertTrue("触摸模式焦点一律关掉", source.contains("setFocusableInTouchMode(false)"));
    }

    private static String read(String relative) throws Exception {
        return Files.readString(Path.of(relative), StandardCharsets.UTF_8).replace("\r\n", "\n");
    }
}
