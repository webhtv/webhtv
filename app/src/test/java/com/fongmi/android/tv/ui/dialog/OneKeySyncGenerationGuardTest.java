package com.fongmi.android.tv.ui.dialog;

import static org.junit.Assert.assertTrue;

import org.junit.Test;

import java.nio.file.Files;
import java.nio.file.Path;

/**
 * 一键同步的「陈旧回调」守卫：每次同步开始换一个代际，异步回调执行前比对代际。
 *
 * <p>为什么需要这个守卫：取消/失败/成功都是 OkHttp 线程 → {@code App.post} 的异步投递。
 * 用户在上一条 post 尚未执行时就重新点「开始同步」，旧回调会把**新一次同步**的界面复位：
 * 进度清零、按钮文案回「开始同步」、方向选择器被重新启用（{@code setSyncing(false)} 里三件事）。
 * 请求方向本身已在 {@code startSync()} 入口快照，所以这不是数据错误，而是界面与真实请求
 * 不一致——正是这类「只错显示」的竞态最容易被后续重构悄悄删掉守卫，因此单独锁死。
 */
public class OneKeySyncGenerationGuardTest {

    private static final Path DIALOG = Path.of("app/src/main/java/com/fongmi/android/tv/ui/dialog/OneKeySyncDialog.java");

    @Test public void newSyncAndDestroyInvalidatePriorGeneration() throws Exception {
        String source = code(DIALOG);
        assertTrue(methodBody(source, "private void startSync()").contains("++syncGeneration"));
        assertTrue(methodBody(source, "public void onDestroyView()").contains("++syncGeneration"));
        assertTrue(methodBody(source, "private boolean transferring(").contains("syncing && generation == syncGeneration"));
    }

    @Test public void staleNegotiationDoesNotConfirmOrPrepare() throws Exception {
        String body = methodBody(code(DIALOG), "private void startSync(Device");
        int caps = body.indexOf("LanClient.negotiate");
        int confirm = body.indexOf("new MaterialAlertDialogBuilder");
        int gate = body.indexOf("!transferring(generation)", caps);
        assertTrue("caps call must exist", caps >= 0);
        assertTrue("generation check must exist after caps", gate >= 0);
        assertTrue("confirmation must exist after generation check", confirm >= 0);
        assertTrue(gate > caps && confirm > gate);
        assertTrue(body.contains("if (transferring(generation)) prepareSync("));
        String error = methodBody(code(DIALOG), "private void compatibilityFailure(");
        int current = error.indexOf("!current(generation)");
        int reset = error.indexOf("setSyncing(false)");
        assertTrue(current >= 0 && reset >= 0 && current < reset);
    }

    @Test public void cancellationGatesArchivePreparationAndEnqueue() throws Exception {
        String source = code(DIALOG);
        String prepare = methodBody(source, "private void prepareSync(");
        assertTrue("archive cancellation supplier must exist", prepare.contains("() -> transferring(generation)"));
        int archive = prepare.indexOf("SyncFiles.createArchive");
        int gate = prepare.indexOf("!transferring(generation)");
        assertTrue(archive >= 0 && gate >= 0 && gate < archive);
        String request = methodBody(source, "private void request(");
        int post = request.indexOf("App.post");
        int enqueueGate = request.indexOf("!transferring(transfer.generation)", post);
        int enqueue = request.indexOf("call.enqueue(");
        assertTrue(post >= 0 && enqueueGate >= 0 && enqueue >= 0 && enqueueGate < enqueue);
        String retry = methodBody(source, "private void retry(");
        assertTrue(retry.contains("!transferring(transfer.generation)"));
    }

    @Test public void staleCompletionCleansEachArchiveAndCannotResetDialog() throws Exception {
        String source = code(DIALOG);
        String complete = methodBody(source, "private void complete(");
        int cleanup = complete.indexOf("transfer.deleteArchives()");
        int post = complete.indexOf("App.post");
        assertTrue(cleanup >= 0 && post >= 0 && cleanup < post);
        String deletion = methodBody(source, "private static void deleteArchives(");
        for (String archive : new String[]{"archive", "mpvArchive", "loginArchive"}) {
            int field = deletion.indexOf(archive + ".delete()");
            assertTrue("missing cleanup for " + archive, field >= 0);
        }
        String finish = methodBody(source, "private void finish(");
        int current = finish.indexOf("!current(generation)");
        int reset = finish.indexOf("setSyncing(false)");
        assertTrue(current >= 0 && reset >= 0 && current < reset);
        for (String method : new String[]{"private void updatePrepare(", "private void updatePrepareProgress(", "private void updateUpload("}) {
            String body = methodBody(source, method);
            assertTrue("missing generation guard in " + method, body.indexOf("generation != syncGeneration") >= 0);
        }
    }

    /**
     * 去掉注释行后再断言：否则把守卫注释掉也能满足「语句存在」的断言，守卫退化成恒真检查。
     *
     * <p>路径从 {@code user.dir} 逐级向上找项目根，避免依赖单测工作目录是仓库根还是模块目录。
     */
    private static String code(Path relative) throws Exception {
        Path root = Path.of(System.getProperty("user.dir")).toAbsolutePath();
        while (root != null && !Files.isRegularFile(root.resolve(relative))) root = root.getParent();
        if (root == null) throw new IllegalStateException("找不到项目根，无法读取 " + relative);
        StringBuilder result = new StringBuilder();
        for (String line : Files.readString(root.resolve(relative)).replace("\r\n", "\n").split("\n", -1)) {
            String trimmed = line.trim();
            if (!trimmed.startsWith("//") && !trimmed.startsWith("*") && !trimmed.startsWith("/*")) {
                result.append(line).append('\n');
            }
        }
        return result.toString();
    }

    /** 用花括号配平取方法/块的正文，避免字面量缩进匹配在换行风格或缩进变化后静默失配。 */
    private static String methodBody(String source, String signature) {
        int start = source.indexOf(signature);
        if (start < 0) throw new IllegalStateException("找不到方法：" + signature);
        int open = source.indexOf('{', start);
        return block(source, open);
    }

    private static String block(String source, int open) {
        if (open < 0) throw new IllegalStateException("找不到块起始花括号");
        int depth = 0;
        for (int i = open; i < source.length(); i++) {
            char c = source.charAt(i);
            if (c == '"' || c == '\'') {
                i = skipLiteral(source, i);
                continue;
            }
            if (c == '{') depth++;
            else if (c == '}' && --depth == 0) return source.substring(open, i + 1);
        }
        throw new IllegalStateException("块缺少配对的结束花括号");
    }

    /** 返回字面量结束引号的下标（跳过转义）；未闭合时返回最后一个下标，让配平继续往前走。 */
    private static int skipLiteral(String source, int quote) {
        char delimiter = source.charAt(quote);
        for (int i = quote + 1; i < source.length(); i++) {
            char c = source.charAt(i);
            if (c == '\\') i++;
            else if (c == delimiter) return i;
        }
        return source.length() - 1;
    }
}
