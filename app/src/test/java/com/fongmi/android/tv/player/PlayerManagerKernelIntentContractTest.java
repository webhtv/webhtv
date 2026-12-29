package com.fongmi.android.tv.player;

import org.junit.Test;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

public class PlayerManagerKernelIntentContractTest {
    @Test
    public void directStartRestoresBeforePreparingNewInput() throws Exception {
        String body = method("public void start(PlaySpec spec, long timeout, boolean playWhenReady, long positionMs)");
        before(body, "restoreKernelForNewPlayback();", "prepareIjkRuntimeForUserPlayback();");

        before(body, "restoreKernelForNewPlayback();", "setMediaItem(timeout);");
    }

    @Test
    public void directParseRestoresBeforePreparingNewInput() throws Exception {
        String body = method("public void parse(String key, Result result, boolean useParse, MediaMetadata metadata, boolean playWhenReady, long positionMs)");
        before(body, "restoreKernelForNewPlayback();", "prepareIjkRuntimeForUserPlayback();");

        before(body, "restoreKernelForNewPlayback();", "startParseJob(result, useParse);");
    }

    @Test
    public void incomingSpecIsVisibleDuringRestoreAndRetainedForIjkRebuild() throws Exception {
        String start = method("public void start(PlaySpec spec, long timeout, boolean playWhenReady, long positionMs)");
        before(start, "this.spec = spec;", "restoreKernelForNewPlayback();");
        String afterStartRestore = start.substring(start.indexOf("restoreKernelForNewPlayback();") + "restoreKernelForNewPlayback();".length());
        before(afterStartRestore, "this.spec = spec;", "prepareIjkRuntimeForUserPlayback();");
        String parse = method("public void parse(String key, Result result, boolean useParse, MediaMetadata metadata, boolean playWhenReady, long positionMs)");
        before(parse, "PlaySpec newSpec = PlaySpec.fromParse(result, key, metadata, useParse);", "spec = newSpec;");
        before(parse, "spec = newSpec;", "restoreKernelForNewPlayback();");
        String afterParseRestore = parse.substring(parse.indexOf("restoreKernelForNewPlayback();") + "restoreKernelForNewPlayback();".length());
        before(afterParseRestore, "spec = newSpec;", "prepareIjkRuntimeForUserPlayback();");
    }

    @Test
    public void previousPlaybackTelemetryEndsBeforeStartPublishesIncomingSpec() throws Exception {
        String start = method("public void start(PlaySpec spec, long timeout, boolean playWhenReady, long positionMs)");
        before(start, "endPlaybackTelemetrySession(\"replace-start\");", "this.spec = spec;");
        before(start, "endPlaybackTelemetrySession(\"replace-start\");", "restoreKernelForNewPlayback();");
    }

    @Test
    public void onlyAutomaticKernelChangesRecordTheOriginalPlayer() throws Exception {
        String body = method("private void switchEngine(int type, boolean chosen, boolean notifyPrepare, int decode, long position, float speed, boolean repeat, boolean wasPlayWhenReady, String cause)");
        before(body, "int previousType = playerType;", "kernelFallbackState.recordAutomaticTransition(previousType, type);");
        // 自动回退的内核同时是「这份作品的实测内核」候选，必须和意图记录同一个分支里落下来。
        before(body, "if (!chosen) {", "pendingEffectiveKernelPlayer = type;");
    }

    @Test
    public void restoreConsumesTheStoredKernelAndPreparesIt() throws Exception {
        String body = method("private void restoreKernelForNewPlayback()");
        before(body, "int intended = kernelFallbackState.consumeOr(playerType);", "if (intended != playerType) preparePlayer(intended);");
    }

    @Test
    public void publicNonManualAndManualChoicesBothClearIntent() throws Exception {
        String publicChoice = method("public void switchPlayer(int type)");
        assertTrue(publicChoice.contains("switchPlayer(type, false);"));
        String delegate = method("private void switchPlayer(int type, boolean manual)");
        assertTrue(delegate.trim().startsWith("kernelFallbackState.clear();"));
        before(delegate, "kernelFallbackState.clear();", "if (type == playerType) return;");
    }

    @Test
    public void sameItemRetryAndReparseDoNotConsumeNextPlaybackIntent() throws Exception {
        assertFalse(method("private boolean reparseForPlayerSwitch(long position, float speed, boolean repeat)")
                .matches(".*(restoreKernelForNewPlayback|kernelFallbackState).*"));
        assertFalse(method("private void setMediaItem(long timeout)")
                .matches(".*(restoreKernelForNewPlayback|kernelFallbackState).*"));
        assertFalse(method("private void restartCurrentItemWithState()")
                .matches(".*(restoreKernelForNewPlayback|kernelFallbackState).*"));
    }

    @Test
    public void automaticFallbackDuringIjkRuntimeTemporarySwitchRetainsIjkIntent() throws Exception {
        String body = method("private void switchEngine(int type, boolean chosen, boolean notifyPrepare, int decode, long position, float speed, boolean repeat, boolean wasPlayWhenReady, String cause)");
        String runtime = method("private boolean switchIjkRuntimeFallback( IjkRuntimeProfileController.Decision decision)");
        before(runtime, "kernelFallbackState.recordAutomaticTransition(PlayerSetting.IJK, targetPlayer);", "playerType = targetPlayer;");
        assertTrue(body.contains("kernelFallbackState.recordAutomaticTransition("));
    }

    @Test
    public void explicitKernelChoicesClearIntentBeforeEarlyReturns() throws Exception {
        String prepared = method("public void preparePlayer(int type, boolean force)");
        before(prepared, "kernelFallbackState.clear();", "if (engine == null || player == null || (next == playerType && !force)) return;");
        String fresh = method("public void switchPlayer(int type, PlaySpec freshSpec, long position, float speed, boolean repeat)");
        before(fresh, "kernelFallbackState.clear();", "if (engine == null || player == null || freshSpec == null) return;");
        String result = method("public void switchPlayer(int type, Result result, String key, MediaMetadata metadata, boolean useParse, long position, float speed, boolean repeat)");
        before(result, "kernelFallbackState.clear();", "if (engine == null || player == null || result == null");
        String manual = method("private void switchPlayer(int type, boolean manual)");
        before(manual, "kernelFallbackState.clear();", "if (engine == null || player == null) return;");
    }

    @Test
    public void resetAndClearDoNotDiscardNextPlaybackIntent() throws Exception {
        assertFalse(method("public void reset()").contains("kernelFallbackState.clear();"));
        assertFalse(method("public void clear()").contains("kernelFallbackState.clear();"));
    }

    private static void before(String body, String first, String second) {
        assertTrue("Missing " + first, body.contains(first));
        assertTrue("Missing " + second, body.contains(second));
        assertTrue(first + " must precede " + second, body.indexOf(first) < body.indexOf(second));
    }

    private static String source() throws Exception {
        Path path = Path.of("src/main/java/com/fongmi/android/tv/player/PlayerManager.java");
        if (!Files.exists(path)) path = Path.of("app").resolve(path);
        String source = Files.readString(path);
        Pattern tokens = Pattern.compile("\"(?:\\\\.|[^\"\\\\])*\"|'(?:\\\\.|[^'\\\\])*'|/\\*.*?\\*/|//[^\\r\\n]*", Pattern.DOTALL);
        Matcher matcher = tokens.matcher(source);
        StringBuffer clean = new StringBuffer();
        while (matcher.find()) matcher.appendReplacement(clean,
                Matcher.quoteReplacement(matcher.group().startsWith("/") ? " " : matcher.group()));
        matcher.appendTail(clean);
        return clean.toString().replaceAll("\\s+", " ");
    }

    private static String method(String signature) throws Exception {
        String source = source();
        int start = source.indexOf(signature);
        assertTrue("Missing method " + signature, start >= 0);
        int open = source.indexOf('{', start);
        int depth = 1;
        for (int i = open + 1; i < source.length(); i++) {
            if (source.charAt(i) == '{') depth++;
            if (source.charAt(i) == '}' && --depth == 0) return source.substring(open + 1, i);
        }
        throw new AssertionError("Unclosed method " + signature);
    }
}
