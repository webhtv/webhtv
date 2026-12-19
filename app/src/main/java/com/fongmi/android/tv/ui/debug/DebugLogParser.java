package com.fongmi.android.tv.ui.debug;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.atomic.AtomicLong;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

public final class DebugLogParser {

    public enum FilterTab {
        ALL,
        ERROR,
        DIAGNOSTIC,
        PLAYER,
        NETWORK,
        CONSOLE,
        API,
        SYSTEM
    }

    private static final AtomicLong NEXT_ID = new AtomicLong(1L);
    private static final Pattern CONSOLE_PREFIX = Pattern.compile("^\\[(DEBUG|INFO|WARN|ERROR|STDERR)\\] ?(.*)", Pattern.DOTALL);
    private static final Set<String> API_TAGS = Set.of("home", "homeVideo", "category", "detail", "search", "action", "SpiderDebug", "danmaku");

    private DebugLogParser() {
    }

    public static List<DebugLogEntry> parseLines(List<String> lines) {
        return parseLines(lines, Integer.MAX_VALUE, Integer.MAX_VALUE);
    }

    public static List<DebugLogEntry> parseLines(List<String> lines, int maxEntries, int maxChars) {
        if (lines == null || lines.isEmpty() || maxEntries <= 0 || maxChars <= 0) return List.of();
        int start = lines.size();
        int kept = 0;
        int chars = 0;
        for (int i = lines.size() - 1; i >= 0; i--) {
            String line = lines.get(i);
            if (line == null || line.trim().isEmpty()) continue;
            int cost = line.length() + 32;
            if (kept > 0 && (kept >= maxEntries || chars + cost > maxChars)) break;
            start = i;
            kept++;
            chars += cost;
        }
        List<DebugLogEntry> result = new ArrayList<>(Math.max(1, kept));
        for (int i = start; i < lines.size(); i++) {
            DebugLogEntry entry = parseLine(lines.get(i));
            if (entry != null) result.add(entry);
        }
        return result;
    }

    public static DebugLogEntry parseLine(String rawLine) {
        if (rawLine == null) return null;
        String trimmed = rawLine.trim();
        if (trimmed.isEmpty()) return null;
        if (trimmed.startsWith("#")) {
            if (trimmed.startsWith("# recovered-journal ")) {
                String body = trimmed.substring("# recovered-journal ".length()).trim();
                return buildEntry(rawLine, "", "", "recovery", "process.recovery", body,
                        DebugLogEntry.Category.SYSTEM, DebugLogEntry.Severity.WARN, "恢复", "上次异常退出恢复摘要", summarizeJsonBody(body), false);
            }
            if (trimmed.startsWith("# process.recovery")) {
                return buildEntry(rawLine, "", "", "recovery", "process.recovery", trimmed,
                        DebugLogEntry.Category.SYSTEM, DebugLogEntry.Severity.WARN, "恢复", "恢复日志提醒", trimmed.substring(1).trim(), false);
            }
            return null;
        }

        String time = "";
        String thread = "";
        String tag = "";
        String msg = trimmed;
        int threadStart = trimmed.indexOf(" [");
        int threadEnd = threadStart > 0 ? trimmed.indexOf("] ", threadStart + 2) : -1;
        int tagEnd = threadEnd > 0 ? trimmed.indexOf(": ", threadEnd + 2) : -1;
        if (threadStart > 0 && threadEnd > 0 && tagEnd > 0) {
            time = trimmed.substring(0, threadStart);
            thread = trimmed.substring(threadStart + 2, threadEnd);
            tag = trimmed.substring(threadEnd + 2, tagEnd);
            msg = trimmed.substring(tagEnd + 2);
        }
        String shortTime = formatShortTime(time);
        return classify(rawLine, time, shortTime, thread, tag, msg);
    }

    private static DebugLogEntry classify(String rawLine, String time, String shortTime, String thread, String tag, String msg) {
        String safeTag = tag == null ? "" : tag;
        String lower = (safeTag + ": " + msg).toLowerCase(Locale.ROOT);

        if ("quickjs".equals(safeTag) || "python-spider".equals(safeTag)) {
            String runtime = "quickjs".equals(safeTag) ? "QuickJS" : "Python";
            Matcher matcher = CONSOLE_PREFIX.matcher(msg);
            String level = matcher.matches() ? matcher.group(1) : "";
            String detail = matcher.matches() ? matcher.group(2) : msg;
            DebugLogEntry.Severity severity = switch (level) {
                case "ERROR" -> DebugLogEntry.Severity.ERROR;
                case "WARN" -> DebugLogEntry.Severity.WARN;
                case "STDERR" -> DebugLogEntry.Severity.INFO;
                default -> {
                    if (level.isEmpty()) {
                        if (looksLikeError(lower)) yield DebugLogEntry.Severity.ERROR;
                        if (lower.contains("warn")) yield DebugLogEntry.Severity.WARN;
                        yield DebugLogEntry.Severity.INFO;
                    }
                    yield DebugLogEntry.Severity.OK;
                }
            };
            String title = "STDERR".equals(level) ? runtime + " 标准错误流" : (level.isEmpty() ? runtime + " 控制台输出" : runtime + " · " + level);
            return buildEntry(rawLine, time, shortTime, thread, safeTag, msg, DebugLogEntry.Category.CONSOLE, severity, runtime, title, detail, false);
        }

        if ("av-diag".equals(safeTag)) {
            return parseDiagnosticEvent(rawLine, time, shortTime, thread, safeTag, msg);
        }

        if ("process-crash".equals(safeTag)) {
            return buildEntry(rawLine, time, shortTime, thread, safeTag, msg, DebugLogEntry.Category.ERROR, DebugLogEntry.Severity.ERROR, "崩溃", "进程未捕获异常", msg, false);
        }

        if ("webview-console".equals(safeTag) || "webhome-console".equals(safeTag)) {
            DebugLogEntry.Severity severity = looksLikeError(lower) ? DebugLogEntry.Severity.ERROR
                    : (lower.contains("warn") ? DebugLogEntry.Severity.WARN : DebugLogEntry.Severity.OK);
            String title = "webhome-console".equals(safeTag) ? "WebHome 控制台输出" : "网页控制台输出";
            return buildEntry(rawLine, time, shortTime, thread, safeTag, msg, DebugLogEntry.Category.CONSOLE, severity, "Console", title, msg, false);
        }

        if ("server".equals(safeTag)) {
            boolean isErr = looksLikeError(lower);
            return buildEntry(rawLine, time, shortTime, thread, safeTag, msg, DebugLogEntry.Category.SYSTEM,
                    isErr ? DebugLogEntry.Severity.ERROR : DebugLogEntry.Severity.INFO, "服务", "本机 HTTP 服务请求", msg, !isErr);
        }

        if ("proxy".equals(safeTag)) {
            if (msg.contains("app proxy enabled")) {
                return buildEntry(rawLine, time, shortTime, thread, safeTag, msg, DebugLogEntry.Category.NETWORK, DebugLogEntry.Severity.OK, "代理", "壳代理已启用", msg, false);
            }
            if (msg.contains("app proxy disabled")) {
                return buildEntry(rawLine, time, shortTime, thread, safeTag, msg, DebugLogEntry.Category.NETWORK, DebugLogEntry.Severity.WARN, "代理", "壳代理已关闭", msg, false);
            }
            if (msg.contains("select hit")) {
                return buildEntry(rawLine, time, shortTime, thread, safeTag, msg, DebugLogEntry.Category.NETWORK, DebugLogEntry.Severity.OK, "代理命中", "请求命中壳代理", msg, false);
            }
            if (msg.contains("local-target")) {
                return buildEntry(rawLine, time, shortTime, thread, safeTag, msg, DebugLogEntry.Category.NETWORK, DebugLogEntry.Severity.INFO, "直连", "本机服务直连", msg, false);
            }
            if (msg.contains("request uri=/proxy")) {
                return buildEntry(rawLine, time, shortTime, thread, safeTag, msg, DebugLogEntry.Category.SYSTEM, DebugLogEntry.Severity.INFO, "服务", "内置代理接口请求", msg, true);
            }
            if (msg.contains("response do=")) {
                DebugLogEntry.Severity severity = msg.contains("status=200") ? DebugLogEntry.Severity.OK : DebugLogEntry.Severity.WARN;
                return buildEntry(rawLine, time, shortTime, thread, safeTag, msg, DebugLogEntry.Category.SYSTEM, severity, "服务", "内置代理接口响应", msg, false);
            }
            DebugLogEntry.Severity severity = looksLikeError(lower) ? DebugLogEntry.Severity.ERROR : DebugLogEntry.Severity.INFO;
            return buildEntry(rawLine, time, shortTime, thread, safeTag, msg, DebugLogEntry.Category.NETWORK, severity, "代理", "网络代理事件", msg, false);
        }

        if ("okhttp-player".equals(safeTag)) {
            DebugLogEntry.Severity severity = looksLikeError(lower) ? DebugLogEntry.Severity.ERROR
                    : (msg.contains("response") || msg.contains("via proxy") || msg.contains("proxy=SOCKS") ? DebugLogEntry.Severity.OK : DebugLogEntry.Severity.INFO);
            String title = msg.contains("connectStart") ? (msg.contains("proxy=SOCKS") ? "播放器通过代理连接" : "播放器发起连接")
                    : msg.contains("connectionAcquired") ? "播放器连接已建立"
                    : msg.contains("response") ? "播放器收到响应"
                    : "播放器网络请求";
            return buildEntry(rawLine, time, shortTime, thread, safeTag, msg, DebugLogEntry.Category.NETWORK, severity, "网络", title, msg, false);
        }

        if ("pan-check".equals(safeTag) || "pan-check-net".equals(safeTag) || "pan-diagnostic".equals(safeTag)) {
            DebugLogEntry.Severity severity = looksLikeError(lower) ? DebugLogEntry.Severity.ERROR
                    : (msg.contains("state=valid") || msg.contains("-> 200") ? DebugLogEntry.Severity.OK : DebugLogEntry.Severity.INFO);
            return buildEntry(rawLine, time, shortTime, thread, safeTag, msg, DebugLogEntry.Category.NETWORK, severity, "网盘", "网盘检测", msg, false);
        }

        if ("webview".equals(safeTag) || "webview-parse".equals(safeTag) || "webhome-webview".equals(safeTag) || safeTag.startsWith("webhome")) {
            DebugLogEntry.Severity severity = (looksLikeError(lower) || lower.contains("gone") || lower.contains("crash"))
                    ? DebugLogEntry.Severity.ERROR : DebugLogEntry.Severity.OK;
            String badge = safeTag.startsWith("webhome") ? "WebHome" : "WebView";
            String title = msg.contains("provider") ? "WebView 内核信息"
                    : msg.contains("resource error") ? "网页资源加载失败"
                    : msg.contains("page finished") ? "网页加载完成"
                    : msg.contains("page started") ? "网页开始加载"
                    : badge + " 事件";
            return buildEntry(rawLine, time, shortTime, thread, safeTag, msg, DebugLogEntry.Category.CONSOLE, severity, badge, title, msg, false);
        }

        if (isPlayerTag(safeTag)) {
            DebugLogEntry.Severity severity = looksLikeError(lower) ? DebugLogEntry.Severity.ERROR
                    : (lower.contains("warn") || lower.contains("stall") || lower.contains("fallback") ? DebugLogEntry.Severity.WARN : DebugLogEntry.Severity.OK);
            String title = switch (safeTag) {
                case "playback-flow" -> "播放流程链路";
                case "playback-lifecycle" -> "播放页面生命周期";
                case "player-engine" -> "播放器内核事件";
                case "exo-source" -> "Exo 媒体源";
                case "exo-cache" -> "Exo 缓存策略";
                case "exo-dv" -> "杜比视界处理";
                case "mpv" -> "MPV 播放器事件";
                default -> "播放 · " + safeTag;
            };
            return buildEntry(rawLine, time, shortTime, thread, safeTag, msg, DebugLogEntry.Category.PLAYER, severity, "播放", title, msg, false);
        }

        if (API_TAGS.contains(safeTag)) {
            DebugLogEntry.Severity severity = looksLikeError(lower) ? DebugLogEntry.Severity.ERROR
                    : (lower.contains("成功") || lower.contains("通过") ? DebugLogEntry.Severity.OK : DebugLogEntry.Severity.INFO);
            String title = switch (safeTag) {
                case "search" -> "站源搜索";
                case "detail" -> "站源详情";
                case "category" -> "站源分类";
                case "action" -> "站源动作";
                case "danmaku" -> "弹幕事件";
                case "SpiderDebug" -> "接口插件日志";
                default -> "站源首页";
            };
            return buildEntry(rawLine, time, shortTime, thread, safeTag, msg, DebugLogEntry.Category.API, severity, "站源", title, msg, false);
        }

        if ("startup".equals(safeTag) || "env".equals(safeTag) || "debug".equals(safeTag) || "sync".equals(safeTag) || "backup".equals(safeTag) || "web-resource".equals(safeTag)) {
            DebugLogEntry.Severity severity = looksLikeError(lower) ? DebugLogEntry.Severity.ERROR : DebugLogEntry.Severity.OK;
            String badge = switch (safeTag) {
                case "startup" -> "启动";
                case "env" -> "环境";
                case "debug" -> "调试";
                case "sync", "backup" -> "同步";
                default -> "系统";
            };
            String title = switch (safeTag) {
                case "startup" -> "启动阶段耗时";
                case "env" -> "设备与系统环境";
                case "debug" -> "调试日志状态变化";
                case "sync", "backup" -> "同步与备份";
                default -> "资源代理";
            };
            return buildEntry(rawLine, time, shortTime, thread, safeTag, msg, DebugLogEntry.Category.SYSTEM, severity, badge, title, msg, false);
        }

        if (looksLikeError(lower)) {
            return buildEntry(rawLine, time, shortTime, thread, safeTag, msg, DebugLogEntry.Category.ERROR, DebugLogEntry.Severity.ERROR, "错误", "发现错误或异常", msg, false);
        }
        if (lower.contains("warn")) {
            return buildEntry(rawLine, time, shortTime, thread, safeTag, msg, DebugLogEntry.Category.OTHER, DebugLogEntry.Severity.WARN, safeTag.isEmpty() ? "提醒" : safeTag, safeTag.isEmpty() ? "告警日志" : safeTag, msg, false);
        }
        return buildEntry(rawLine, time, shortTime, thread, safeTag, msg, DebugLogEntry.Category.OTHER, DebugLogEntry.Severity.INFO,
                safeTag.isEmpty() ? "日志" : safeTag, safeTag.isEmpty() ? "原始日志" : safeTag, msg, false);
    }

    private static DebugLogEntry parseDiagnosticEvent(String rawLine, String time, String shortTime, String thread, String tag, String msg) {
        try {
            JsonObject json = JsonParser.parseString(msg).getAsJsonObject();
            String event = stringField(json, "event", "av-diag");
            String level = stringField(json, "level", "info").toLowerCase(Locale.ROOT);
            DebugLogEntry.Severity severity = switch (level) {
                case "error", "fatal" -> DebugLogEntry.Severity.ERROR;
                case "warn", "warning" -> DebugLogEntry.Severity.WARN;
                default -> "diag.user-mark".equals(event) ? DebugLogEntry.Severity.WARN
                        : ("diag.session.begin".equals(event) || "video.first-output".equals(event) ? DebugLogEntry.Severity.OK : DebugLogEntry.Severity.INFO);
            };
            String badge = "diag.user-mark".equals(event) ? "故障标记" : "音视频诊断";
            String title = friendlyDiagnosticTitle(event);
            String detail = summarizeDiagnosticJson(json);
            return buildEntry(rawLine, time, shortTime, thread, tag, msg, DebugLogEntry.Category.DIAGNOSTIC, severity, badge, title, detail, false);
        } catch (RuntimeException ignored) {
            return buildEntry(rawLine, time, shortTime, thread, tag, msg, DebugLogEntry.Category.DIAGNOSTIC, DebugLogEntry.Severity.INFO, "音视频诊断", "av-diag", msg, false);
        }
    }

    private static String friendlyDiagnosticTitle(String event) {
        return switch (event) {
            case "diag.session.begin" -> "诊断会话就绪";
            case "diag.user-mark" -> "用户标记此刻故障";
            case "diag.capture" -> "诊断探针控制";
            case "env.device" -> "设备与构建环境";
            case "process.recovery" -> "进程恢复/异常退出";
            case "video.first-output" -> "视频首帧输出";
            case "video.output.summary" -> "视频输出统计";
            case "audio.output.playhead" -> "音频播放进度";
            case "audio.decoder.output" -> "音频解码输出";
            case "mpv.output.failure" -> "MPV 输出异常";
            case "diag.error" -> "诊断记录到错误";
            default -> event;
        };
    }

    private static String summarizeDiagnosticJson(JsonObject json) {
        List<String> parts = new ArrayList<>();
        appendIfPresent(parts, "现象", readObservedOrRoot(json, "symptom"));
        appendIfPresent(parts, "原因", readObservedOrRoot(json, "reason"));
        appendIfPresent(parts, "阶段", readObservedOrRoot(json, "stage"));
        appendIfPresent(parts, "引擎", stringField(json, "engine", ""));
        String trace = stringField(json, "trace", "");
        if (!trace.isEmpty() && !"none".equals(trace)) parts.add("trace=" + trace);
        appendIfPresent(parts, "错误", readObservedOrRoot(json, "firstError"));
        appendIfPresent(parts, "异常类", readObservedOrRoot(json, "javaClass"));
        appendIfPresent(parts, "退出原因", readObservedOrRoot(json, "exitReason"));
        appendIfPresent(parts, "消息", stringField(json, "message", ""));
        if (parts.isEmpty() && json.has("observed") && json.get("observed").isJsonObject()) {
            JsonObject observed = json.getAsJsonObject("observed");
            int count = 0;
            for (Map.Entry<String, JsonElement> item : observed.entrySet()) {
                if (count >= 4) break;
                String value = extractObservedValue(item.getValue());
                if (!value.isEmpty()) {
                    parts.add(item.getKey() + "=" + value);
                    count++;
                }
            }
        }
        return parts.isEmpty() ? json.toString() : String.join(" · ", parts);
    }

    private static String summarizeJsonBody(String body) {
        try {
            return summarizeDiagnosticJson(JsonParser.parseString(body).getAsJsonObject());
        } catch (RuntimeException ignored) {
            return body;
        }
    }

    private static String readObservedOrRoot(JsonObject json, String key) {
        String root = stringField(json, key, "");
        if (!root.isEmpty()) return root;
        if (json.has("observed") && json.get("observed").isJsonObject()) {
            JsonObject observed = json.getAsJsonObject("observed");
            if (observed.has(key)) return extractObservedValue(observed.get(key));
        }
        return "";
    }

    private static String extractObservedValue(JsonElement element) {
        if (element == null || element.isJsonNull()) return "";
        if (element.isJsonPrimitive()) return element.getAsString();
        if (element.isJsonObject()) {
            JsonObject obj = element.getAsJsonObject();
            if (obj.has("value") && !obj.get("value").isJsonNull()) {
                JsonElement v = obj.get("value");
                return v.isJsonPrimitive() ? v.getAsString() : v.toString();
            }
            if (obj.has("status") && obj.get("status").isJsonPrimitive()) return obj.get("status").getAsString();
        }
        return "";
    }

    private static void appendIfPresent(List<String> parts, String label, String value) {
        if (value != null && !value.isEmpty()) parts.add(label + "=" + value);
    }

    private static String stringField(JsonObject obj, String key, String fallback) {
        if (obj == null || !obj.has(key) || obj.get(key).isJsonNull()) return fallback;
        JsonElement element = obj.get(key);
        return element.isJsonPrimitive() ? element.getAsString() : fallback;
    }

    private static boolean isPlayerTag(String tag) {
        return "player".equals(tag) || "player-engine".equals(tag) || "playback-flow".equals(tag)
                || "playback-lifecycle".equals(tag) || "mpv".equals(tag) || "surface-size".equals(tag)
                || tag.startsWith("exo-") || tag.startsWith("iso-") || tag.startsWith("karaoke-");
    }

    private static boolean looksLikeError(String lower) {
        return lower.contains("error") || lower.contains("exception") || lower.contains("failed")
                || lower.contains("timeout") || lower.contains("fatal") || lower.contains("失败")
                || lower.contains("崩溃") || lower.contains("异常");
    }

    private static String formatShortTime(String time) {
        if (time == null || time.isEmpty()) return "";
        int space = time.indexOf(' ');
        return space >= 0 && space + 1 < time.length() ? time.substring(space + 1) : time;
    }

    private static DebugLogEntry buildEntry(String raw, String time, String shortTime, String thread, String tag, String msg,
                                            DebugLogEntry.Category category, DebugLogEntry.Severity severity, String badge,
                                            String title, String detail, boolean serverRoutine) {
        String safeDetail = detail == null ? "" : detail;
        return new DebugLogEntry(NEXT_ID.getAndIncrement(), raw, time, shortTime, thread, tag, msg, category, severity, badge, title, safeDetail, serverRoutine);
    }

    public static List<DebugLogEntry> filter(List<DebugLogEntry> entries, FilterTab tab, String rawQuery) {
        if (entries == null || entries.isEmpty()) return List.of();
        String query = rawQuery == null ? "" : rawQuery.trim().toLowerCase(Locale.ROOT);
        boolean hasQuery = !query.isEmpty();
        FilterTab activeTab = tab == null ? FilterTab.ALL : tab;
        List<DebugLogEntry> out = new ArrayList<>(entries.size());
        for (DebugLogEntry entry : entries) {
            if (!matchesTab(entry, activeTab, hasQuery)) continue;
            if (hasQuery && !entry.matchesQuery(query)) continue;
            out.add(entry);
        }
        return out;
    }

    public static int countErrors(List<DebugLogEntry> entries) {
        if (entries == null || entries.isEmpty()) return 0;
        int count = 0;
        for (DebugLogEntry entry : entries) {
            if (entry.isError()) count++;
        }
        return count;
    }

    public static String formatDetailForDisplay(DebugLogEntry entry) {
        if (entry == null) return "";
        StringBuilder sb = new StringBuilder();
        sb.append("标题：").append(entry.title).append("\n");
        sb.append("分类：").append(entry.badge);
        if (!entry.tag.isEmpty()) sb.append(" (").append(entry.tag).append(")");
        sb.append("\n");
        if (!entry.time.isEmpty()) sb.append("时间：").append(entry.time).append("\n");
        if (!entry.thread.isEmpty()) sb.append("线程：").append(entry.thread).append("\n");
        sb.append("\n摘要：\n").append(entry.detail).append("\n");
        sb.append("\n原始日志：\n").append(entry.raw);
        return sb.toString();
    }

    private static boolean matchesTab(DebugLogEntry entry, FilterTab tab, boolean hasQuery) {
        return switch (tab) {
            case ALL -> hasQuery || !entry.serverRoutine;
            case ERROR -> entry.isError();
            case DIAGNOSTIC -> entry.category == DebugLogEntry.Category.DIAGNOSTIC;
            case PLAYER -> entry.category == DebugLogEntry.Category.PLAYER;
            case NETWORK -> entry.category == DebugLogEntry.Category.NETWORK;
            case CONSOLE -> entry.category == DebugLogEntry.Category.CONSOLE;
            case API -> entry.category == DebugLogEntry.Category.API;
            case SYSTEM -> entry.category == DebugLogEntry.Category.SYSTEM;
        };
    }
}
