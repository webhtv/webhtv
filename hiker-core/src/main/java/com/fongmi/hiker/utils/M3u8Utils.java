package com.fongmi.hiker.utils;

import com.alibaba.fastjson.JSON;
import com.alibaba.fastjson.JSONObject;
import com.fongmi.hiker.compat.HikerLog;

import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.net.URL;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import okhttp3.OkHttpClient;
import okhttp3.Request;
import okhttp3.Response;
import okhttp3.ResponseBody;

/**
 * m3u8 索引下载与相对路径修正（照搬 hiker {@code utils/M3u8Utils.kt}）。
 *
 * <p>注意 hiker 的 {@code $.cacheM3u8} 只做两件事：把 m3u8 索引抓到本地、把里面
 * 相对路径/密钥地址改成绝对地址。它**不下载 ts 分片**（分片由播放器按绝对地址自己拉），
 * 所以这里不需要额外的下载器。
 */
public final class M3u8Utils {

    private static final OkHttpClient CLIENT = new OkHttpClient.Builder()
            .connectTimeout(20, java.util.concurrent.TimeUnit.SECONDS)
            .readTimeout(20, java.util.concurrent.TimeUnit.SECONDS)
            .build();

    private M3u8Utils() {
    }

    private static boolean isNotM3u8(String url) {
        if (url.contains(".flv") || url.contains(".m4a")
                || url.contains(".mp3") || url.contains("mine_type=video_mp4")) {
            return true;
        }
        return url.contains("mp4") && !url.contains("m3u8");
    }

    /** 下载 m3u8 索引到 hiker://files/cache/&lt;fileName&gt;，返回本地地址。 */
    public static String downloadM3u8(String url, String fileName, Object options, Object ruleKey) {
        if (isNotM3u8(url)) return url;
        String response = com.fongmi.hiker.service.parser.JSEngine.getInstance().fetchWithHeaders(url, options, ruleKey);
        JSONObject jsonObject = new JSONObject();
        if (StringUtil.isNotEmpty(response)) {
            try {
                jsonObject = JSON.parseObject(response);
            } catch (Throwable ignored) {
            }
        }
        String filePath = com.fongmi.hiker.service.parser.JSEngine.getFilePath("hiker://files/cache/" + fileName);
        String content = jsonObject.containsKey("body") ? jsonObject.getString("body") : "";
        String realUrl = jsonObject.containsKey("url") ? jsonObject.getString("url") : url;
        content = convertPath(content == null ? "" : content, realUrl, fileName, options, ruleKey);
        try {
            FileUtil.stringToFile(content, filePath);
        } catch (Throwable e) {
            HikerLog.e(e, "写 m3u8 失败 %s", filePath);
            return url;
        }
        return "file://" + filePath;
    }

    /**
     * 手册「移除M3U8广告片段」：缓存到本地后清掉 #EXT-X-DISCONTINUITY 附近的疑似广告分片。
     *
     * <p>广告插入的标准形态是「#EXT-X-DISCONTINUITY + 若干广告分片 + #EXT-X-DISCONTINUITY」，
     * 所以这里把连续两个 discontinuity 标签之间的分片整段删掉，并去掉这两个标签；
     * 只有一个标签（源站切片本身不连续）时只去标签、保留分片，不误删正片。
     */
    public static String clearAd(String url, Object options, String fileName) {
        if (isNotM3u8(url)) return url;
        String local = downloadM3u8(url, fileName, options, null);
        if (local == null || !local.startsWith("file://")) {
            HikerLog.w("clearM3u8Ad 缓存失败，原样返回：%s", url);
            return url;
        }
        String path = local.substring("file://".length());
        String content;
        try {
            content = FileUtil.fileToString(path);
        } catch (Throwable e) {
            HikerLog.w("clearM3u8Ad 读本地文件失败 %s：%s", path, e.getMessage());
            return url;
        }
        String[] lines = content == null ? new String[0] : content.split("\n");
        java.util.List<String> out = new ArrayList<>();
        int removed = 0;
        int i = 0;
        while (i < lines.length) {
            String line = lines[i];
            if (!line.startsWith("#EXT-X-DISCONTINUITY")) {
                out.add(line);
                i++;
                continue;
            }
            // 找这一段的结束：下一个 discontinuity 标签
            int j = i + 1;
            while (j < lines.length && !lines[j].startsWith("#EXT-X-DISCONTINUITY")) j++;
            if (j < lines.length) {
                // 两个标签之间的分片当作广告整段丢弃（含两个标签）
                removed += j - i - 1;
                i = j + 1;
            } else {
                // 只有一个标签：只去标签，保留后面的分片
                i = i + 1;
            }
        }
        try {
            FileUtil.stringToFile(String.join("\n", out), path);
        } catch (Throwable e) {
            HikerLog.w("clearM3u8Ad 写回本地文件失败 %s：%s", path, e.getMessage());
            return "file://" + path;
        }
        HikerLog.d("clearM3u8Ad path=%s removedSegments=%d", path, removed);
        return "file://" + path;
    }

    /** $.fixM3u8(url, content)：只做地址修正，不落盘、不重下。 */
    public static String fixPath(String content, String url) {
        if (StringUtil.isEmpty(content)) return "";
        return convertPath(content, url, "video.m3u8", null, null);
    }

    /** 把相对路径、EXT-X-KEY 里的 URI 改成绝对地址；索引里嵌套另一层 m3u8 时递归抓一层。 */
    private static String convertPath(String content, String url, String fileName, Object options, Object ruleKey) {
        List<String> fileString = new ArrayList<>();
        String[] lines = content.split("\n");
        boolean hasTs = false;
        for (String valueString : lines) {
            if (valueString.startsWith("#EXT-X-KEY:")) {
                Matcher m = Pattern.compile("URI=\"(.*?)\"").matcher(valueString);
                if (!m.find()) {
                    fileString.add(valueString);
                    continue;
                }
                String keyUri = m.group(1);
                String keyUrl;
                try {
                    keyUrl = keyUri.startsWith("http://") || keyUri.startsWith("https://")
                            ? keyUri : new URL(new URL(url), keyUri.trim()).toString();
                } catch (Throwable e) {
                    fileString.add(valueString);
                    continue;
                }
                fileString.add(valueString.replace(keyUri, keyUrl));
            } else if (valueString.startsWith("/")
                    || (!valueString.startsWith("#") && !valueString.startsWith("http"))) {
                String newUrl;
                try {
                    newUrl = new URL(new URL(url), valueString).toString();
                } catch (Throwable e) {
                    fileString.add(valueString);
                    continue;
                }
                if (!hasTs && valueString.endsWith(".m3u8") && !newUrl.equals(url)) {
                    return downloadM3u8(newUrl, fileName, options, ruleKey);
                }
                fileString.add(newUrl);
                hasTs = true;
            } else {
                fileString.add(valueString);
            }
        }
        return StringUtil.listToString(fileString, "\n");
    }

    /** 同步下载任意文件（$.downloadFile / $.requireDownload 用）。 */
    public static void downloadSync(String url, String path, Map<String, String> headers) throws Exception {
        if (StringUtil.isEmpty(url) || StringUtil.isEmpty(path)) throw new Exception("下载地址或保存路径为空");
        File file = new File(path);
        File parent = file.getParentFile();
        if (parent != null && !parent.exists() && !parent.mkdirs()) throw new Exception("建目录失败：" + parent);
        Request.Builder builder = new Request.Builder().url(url);
        if (headers != null) {
            for (Map.Entry<String, String> entry : headers.entrySet()) {
                if (entry.getKey() == null || entry.getValue() == null) continue;
                builder.addHeader(entry.getKey(), entry.getValue());
            }
        }
        try (Response response = CLIENT.newCall(builder.build()).execute()) {
            if (!response.isSuccessful()) throw new Exception("HTTP " + response.code());
            ResponseBody body = response.body();
            if (body == null) throw new Exception("响应为空");
            try (InputStream in = body.byteStream(); FileOutputStream out = new FileOutputStream(file)) {
                byte[] buf = new byte[8192];
                int len;
                while ((len = in.read(buf)) > 0) out.write(buf, 0, len);
                out.flush();
            }
        }
        HikerLog.d("download ok url=%s size=%d", url, file.length());
    }

    /** 同步取文本（$.parsePaste 等用）。 */
    public static String getSync(String url, Map<String, String> headers) {
        Request.Builder builder = new Request.Builder().url(url);
        if (headers != null) {
            for (Map.Entry<String, String> entry : headers.entrySet()) {
                if (entry.getKey() == null || entry.getValue() == null) continue;
                builder.addHeader(entry.getKey(), entry.getValue());
            }
        }
        try (Response response = CLIENT.newCall(builder.build()).execute()) {
            ResponseBody body = response.body();
            return body == null ? "" : body.string();
        } catch (Throwable e) {
            HikerLog.e(e, "getSync 失败 %s", url);
            return "";
        }
    }
}
