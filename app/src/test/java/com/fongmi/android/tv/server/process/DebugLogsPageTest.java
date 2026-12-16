package com.fongmi.android.tv.server.process;

import org.junit.Test;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

import static org.junit.Assert.assertTrue;

public class DebugLogsPageTest {

    @Test
    public void logsPageHasBackToTopButton() throws Exception {
        Path sourcePath = findMainJavaPath().resolve(Path.of("com", "fongmi", "android", "tv", "server", "process", "DebugLogs.java"));
        String source = new String(Files.readAllBytes(sourcePath), StandardCharsets.UTF_8);

        assertTrue("debug logs page must render a back-to-top button",
                source.contains("id=\\\"topBtn\\\"") && source.contains("class=\\\"backtop\\\""));
        assertTrue("debug logs page must expose AI diagnosis",
                source.contains("/debug/diagnose") && source.contains("AI诊断"));
        assertTrue("back-to-top button must stay fixed near the lower-right corner",
                source.contains(".backtop{") && source.contains("position:fixed") && source.contains("right:"));
        assertTrue("back-to-top button must scroll the page to the top",
                source.contains("function scrollToTop()") && source.contains("scrollTo({top:0,behavior:'smooth'})"));
        assertTrue("back-to-top button must opt out of auto-stick-to-bottom after clicking",
                source.contains("topBtn.onclick=scrollToTop") && source.contains("stick=false"));
    }

    @Test
    public void spiderDebugLogsUseTheirSeverityPrefix() throws Exception {
        Path sourcePath = findMainJavaPath().resolve(Path.of("com", "fongmi", "android", "tv", "server", "process", "DebugLogs.java"));
        String source = new String(Files.readAllBytes(sourcePath), StandardCharsets.UTF_8);

        assertTrue("SpiderDebug lines must parse a severity prefix instead of classifying by keywords",
                source.contains("if(r.tag==='SpiderDebug'){e.kind='api';const m=/^")
                        && source.contains("const lv=m?m[1]:''"));
        assertTrue("SpiderDebug detail must drop the severity prefix",
                source.contains("e.detail=m?r.msg.slice(m[0].length):r.msg"));
        assertTrue("SpiderDebug keeps the legacy 成功/通过 fallback when a line carries no prefix",
                source.contains("(low.includes('成功')||low.includes('通过')?'ok':'raw')"));
        assertTrue("SpiderDebug must mark WARN/ERROR states",
                source.contains("lv==='ERROR'||lv==='FATAL'?'err':lv==='WARN'||lv==='WARNING'?'warn'"));
    }

    @Test
    public void logsPageKeepsAiTaggedFailuresInAiGroup() throws Exception {
        Path sourcePath = findMainJavaPath().resolve(Path.of("com", "fongmi", "android", "tv", "server", "process", "DebugLogs.java"));
        String source = new String(Files.readAllBytes(sourcePath), StandardCharsets.UTF_8);
        int aiTagged = source.indexOf("if(r.tag&&r.tag.startsWith('ai-'))");
        int genericError = source.indexOf("if(low.includes('error')||low.includes('exception')||low.includes('failed')");

        assertTrue("debug logs page must recognize ai-* tags",
                aiTagged >= 0);
        assertTrue("ai-* failures should remain in the AI group instead of being swallowed by the generic error group",
                genericError >= 0 && aiTagged < genericError);
        assertTrue("AI grouped failures should still render as error state",
                source.contains("e.kind='ai';e.state=low.includes('failed')"));
    }

    @Test
    public void lanShareGateProtectsDiagnoseAndAllowsCrashSession() throws Exception {
        Path sourcePath = findMainJavaPath().resolve(Path.of("com", "fongmi", "android", "tv", "server", "process", "DebugLogs.java"));
        String source = new String(Files.readAllBytes(sourcePath), StandardCharsets.UTF_8);
        int shareGate = source.indexOf("if (isShareProtected(url)");
        int diagnoseRoute = source.indexOf("if (url.startsWith(\"/debug/diagnose\")) return diagnose();");
        assertTrue("LAN share gate must run before /debug/diagnose", shareGate >= 0 && diagnoseRoute > shareGate);
        assertTrue("isShareProtected must include /debug/diagnose",
                source.contains("url.startsWith(\"/debug/diagnose\") || url.startsWith(\"/debug/diag/\")"));
        assertTrue("crash session must remain accessible over LAN for CrashActivity",
                source.contains("!DebugLogStore.isCrashSession()"));
    }

    private static Path findMainJavaPath() {
        Path moduleRelative = Path.of("src", "main", "java");
        if (Files.exists(moduleRelative)) return moduleRelative;
        return Path.of("app", "src", "main", "java");
    }
}
