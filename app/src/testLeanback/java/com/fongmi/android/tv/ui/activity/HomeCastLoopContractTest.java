package com.fongmi.android.tv.ui.activity;

import org.junit.Test;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

/**
 * 投屏不得自激的规格契约。
 *
 * <p>真机事故（电视日志 2026-12-04 14:34:48 → 14:35:24）：手机发来 1 条 {@code do=cast}，
 * 其接口为本机取不到的 {@code file://tvbox/xcat.json}。接收端按数据库 id 判等（两端 id 必然不同）
 * 判定「要切接口」→ 加载失败 → 回滚上一份可用接口成功 → 回调 {@code success()} 里又回到事件分发
 * → 重新判等又不相等 → 再加载 → 再失败……36 秒 96 轮、每轮 0.33~0.4 秒，失败提示反复弹，
 * 投屏永远播不出来，只能杀进程。
 *
 * <p>所以这里钉住三件事：判等必须走 {@code CastConfigMatch.needsSwitch}（按 url / 地址别名，
 * 且本机加载失败过的接口不再切）；加载/回滚完成后的回调必须**直接播**，不得回到事件分发；
 * 事件里的 history 可能为空（手机只推直链），必须判空。
 */
public class HomeCastLoopContractTest {

    private static final String HOME =
            "app/src/leanback/java/com/fongmi/android/tv/ui/activity/HomeActivity.java";
    private static final String CLASSIC =
            "app/src/leanback/java/com/fongmi/android/tv/ui/activity/HomeClassicActivity.java";
    private static final String RECEIVE =
            "app/src/mobile/java/com/fongmi/android/tv/ui/dialog/ReceiveDialog.java";

    @Test
    public void nativeHomeDecidesSwitchByInterfaceAddressNotByDatabaseId() throws Exception {
        String source = read(HOME);
        assertTrue("投屏必须用 CastConfigMatch.needsSwitch 判等（含 failedBefore），"
                + "不能退回只比数据库 id 的 Config.equals", source.contains("CastConfigMatch.needsSwitch"));
        assertFalse("投屏判定不得再用 Config.equals", source.contains("VodConfig.get().getConfig().equals(event.config())"));
        assertTrue("投屏必须判空 history（手机只推直链时没有 history）", source.contains("if (history == null) return;"));
    }

    @Test
    public void castCallbackNeverGoesBackToEventDispatch() throws Exception {
        for (String path : new String[]{HOME, CLASSIC}) {
            String source = withoutJavaComments(read(path));
            assertFalse(path + "：加载/回滚成功后的回调不得再回到 onCastEvent，"
                    + "否则「要切→加载→失败→回滚→成功→再判定」会自激成死循环",
                    source.contains("onCastEvent(event);"));
            int judge = source.indexOf("getCallback(CastEvent event)");
            assertTrue(path + "：必须保留投屏加载回调", judge > 0);
            int success = source.indexOf("public void success()", judge);
            assertTrue(path + "：投屏回调必须有 success 分支", success > judge);
            String body = source.substring(success, source.indexOf("};", success));
            assertTrue(path + "：加载/回滚成功后必须直接起播", body.contains("VideoActivity.cast"));
            assertFalse(path + "：投屏前不得 save(VodConfig.getCid())——它会先走一次 force 同名合并，"
                    + "对非 push 历史会删掉接收端同名的另一条记录；播放页自己会按当前 cid 落库",
                    source.contains("save(VodConfig.getCid())"));
        }
    }

    @Test
    public void mobileReceiveDialogAlsoCastsDirectlyAfterLoad() throws Exception {
        String source = withoutJavaComments(read(RECEIVE));
        assertTrue("手机接收端必须用同一套接口判等", source.contains("CastConfigMatch.needsSwitch"));
        assertFalse("手机接收端成功回调不得递归回 onReceiveCast", source.contains("public void success() {\n                onReceiveCast();"));
        int judge = source.indexOf("private Callback getCallback()");
        assertTrue(judge > 0);
        int success = source.indexOf("public void success()", judge);
        assertTrue(success > judge);
        String body = source.substring(success, source.indexOf("};", success));
        assertTrue("手机接收端加载/回滚成功后必须直接起播", body.contains("VideoActivity.cast"));
        assertFalse("手机接收端同样不得在投屏前 save(VodConfig.getCid())",
                source.contains("save(VodConfig.getCid())"));
    }

    private static String read(String path) throws Exception {
        return new String(Files.readAllBytes(Path.of(path)), StandardCharsets.UTF_8);
    }

    /** 注释里会解释「改动前/改动后」，正向负向断言都必须先剥注释，否则会命中说明文字。 */
    private static String withoutJavaComments(String source) {
        return source.replaceAll("//[^\n]*", "").replaceAll("/\\*[\\s\\S]*?\\*/", "");
    }
}
