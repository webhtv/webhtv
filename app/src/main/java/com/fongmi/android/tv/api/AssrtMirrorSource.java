package com.fongmi.android.tv.api;

import com.fongmi.android.tv.R;
import com.fongmi.android.tv.bean.SubtitleSearchItem;
import com.fongmi.android.tv.bean.SubtitleSearchPage;
import com.fongmi.android.tv.setting.SubtitleServiceSetting.Service;
import com.fongmi.android.tv.utils.ResUtil;
import com.fongmi.android.tv.utils.SubtitleArchive;
import com.github.catvod.utils.Trans;

import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import okhttp3.HttpUrl;
import okhttp3.Request;
import okhttp3.Response;

final class AssrtMirrorSource {

    static final List<HttpUrl> HOSTS = List.of(HttpUrl.get("https://secure.assrt.net/"), HttpUrl.get("https://assrt.net/"), HttpUrl.get("https://2.assrt.net/"));
    private static final Pattern SUBITEM_SPLIT = Pattern.compile("(?i)<[^>]+\\bclass\\s*=\\s*[\"\'][^\"\']*\\bsubitem\\b[^\"\']*[\"\'][^>]*>");
    private static final Pattern INTRO_TITLE = Pattern.compile("(?is)<a\\b[^>]*\\bclass\\s*=\\s*[\"\'][^\"\']*\\bintrotitle\\b[^\"\']*[\"\'][^>]*>(.*?)</a>");
    private static final Pattern DOWNLOAD_BTN = Pattern.compile("(?is)<a\\b([^>]*\\bid\\s*=\\s*[\"\']downsubbtn[\"\'][^>]*)>");
    private static final Pattern DETAIL_LINK = Pattern.compile("(?is)<a\\b([^>]*\\bid\\s*=\\s*[\"\'](?:downsubbtn|btn_download)[\"\'][^>]*)>");
    private static final Pattern ONCLICK_ATTR = Pattern.compile("(?is)\\bonclick\\s*=\\s*(?:\"([^\"]*)\"|\'([^\']*)\')");
    private static final Pattern HREF_ATTR = Pattern.compile("(?is)\\bhref\\s*=\\s*(?:\"([^\"]*)\"|\'([^\']*)\')");
    private static final Pattern DOWNLOAD = Pattern.compile("location\\.href\\s*=\\s*[\'\"](/download/[^\'\"]+)[\'\"]");
    private static final Pattern RESULT_COUNT = Pattern.compile("(?is)<[^>]+\\bid\\s*=\\s*[\"\']result-count[\"\'][^>]*>(.*?)</[^>]+>");
    private static final Pattern HTML_TAG = Pattern.compile("(?s)<[^>]+>");
    private static final Pattern HTML_ENTITY = Pattern.compile("&(#x[0-9a-fA-F]+|#[0-9]+|amp|lt|gt|quot|apos|nbsp);");

    static List<SubtitleRequest<SubtitleSearchPage>> search(String keyword, int pos) {
        if (pos != 0) return List.of();
        String query = Trans.t2s(false, keyword);
        return HOSTS.stream().map(host -> new SubtitleRequest<>(new Request.Builder().url(host.newBuilder().addPathSegment("sub")
                .addPathSegment("").addQueryParameter("searchword", query).build()).build(), AssrtMirrorSource::parseSearch)).toList();
    }

    static List<SubtitleRequest<List<SubtitleSearchItem>>> detail(int id) {
        String path = "xml/sub/" + id / 1000 + "/" + id + ".xml";
        return HOSTS.stream().map(host -> new SubtitleRequest<>(new Request.Builder().url(host.newBuilder().addPathSegments(path).build()).build(),
                response -> parseDetail(response, id))).toList();
    }

    private static SubtitleSearchPage parseSearch(Response response) throws IOException {
        String html = AssrtSource.readBody(response);
        HttpUrl base = response.request().url();
        List<SubtitleSearchItem> items = parseSearchItems(html, base);
        if (items.isEmpty() && !isEmptySearch(html)) throw new IOException("Invalid ASSRT mirror search response");
        return SubtitleSearchPage.from(items.stream().filter(item -> SubtitleArchive.isSupported("", item.getUrl())).toList(), 0);
    }

    static List<SubtitleSearchItem> parseSearchItems(String html, HttpUrl base) {
        List<SubtitleSearchItem> items = new ArrayList<>();
        Matcher split = SUBITEM_SPLIT.matcher(html);
        List<Integer> starts = new ArrayList<>();
        while (split.find()) starts.add(split.end());
        for (int i = 0; i < starts.size(); i++) {
            int start = starts.get(i);
            int end = i + 1 < starts.size() ? starts.get(i + 1) : html.length();
            SubtitleSearchItem item = searchItem(html.substring(start, end), base);
            if (item != null) items.add(item);
        }
        return items;
    }

    static boolean isEmptySearch(String html) {
        Matcher match = RESULT_COUNT.matcher(html);
        return match.find() && stripHtml(match.group(1)).startsWith("找到0条匹配");
    }

    private static SubtitleSearchItem searchItem(String rowHtml, HttpUrl base) {
        Matcher titleMatch = INTRO_TITLE.matcher(rowHtml);
        Matcher buttonMatch = DOWNLOAD_BTN.matcher(rowHtml);
        if (!titleMatch.find() || !buttonMatch.find()) return null;
        String onclick = extractAttr(ONCLICK_ATTR, buttonMatch.group(1));
        if (onclick.isEmpty()) return null;
        Matcher dlMatch = DOWNLOAD.matcher(onclick);
        if (!dlMatch.find()) return null;
        HttpUrl url = getDownloadUrl(base, unescapeHtml(dlMatch.group(1)));
        return url == null ? null : SubtitleSearchItem.result(Service.ASSRT, 0, stripHtml(titleMatch.group(1)), url.toString(), "");
    }

    private static List<SubtitleSearchItem> parseDetail(Response response, int id) throws IOException {
        String html = AssrtSource.readBody(response);
        HttpUrl url = parseDetailUrl(html, response.request().url());
        if (url == null || AssrtDownloadSource.subtitleId(url) != id || !SubtitleArchive.isSupported("", url.toString())) throw new IOException(ResUtil.getString(R.string.error_empty));
        return List.of(SubtitleSearchItem.result(Service.ASSRT, id, AssrtDownloadSource.filename(url), url.toString(), ""));
    }

    static HttpUrl parseDetailUrl(String html, HttpUrl base) {
        Matcher linkMatch = DETAIL_LINK.matcher(html);
        while (linkMatch.find()) {
            String href = extractAttr(HREF_ATTR, linkMatch.group(1));
            if (href.isEmpty()) continue;
            HttpUrl url = getDownloadUrl(base, unescapeHtml(href));
            if (url != null) return url;
        }
        return null;
    }

    private static String extractAttr(Pattern pattern, String attrs) {
        Matcher match = pattern.matcher(attrs);
        if (!match.find()) return "";
        return match.group(1) != null ? match.group(1) : (match.group(2) != null ? match.group(2) : "");
    }

    private static String stripHtml(String text) {
        return unescapeHtml(HTML_TAG.matcher(text).replaceAll("")).replaceAll("\\s+", " ").trim();
    }

    private static String unescapeHtml(String text) {
        Matcher match = HTML_ENTITY.matcher(text);
        StringBuilder sb = new StringBuilder();
        while (match.find()) {
            String token = match.group(1);
            String replacement = switch (token) {
                case "amp" -> "&";
                case "lt" -> "<";
                case "gt" -> ">";
                case "quot" -> "\"";
                case "apos" -> "'";
                case "nbsp" -> " ";
                default -> decodeNumericEntity(token);
            };
            match.appendReplacement(sb, Matcher.quoteReplacement(replacement));
        }
        match.appendTail(sb);
        return sb.toString();
    }

    private static String decodeNumericEntity(String token) {
        try {
            int codePoint = token.startsWith("#x") || token.startsWith("#X")
                    ? Integer.parseInt(token.substring(2), 16)
                    : Integer.parseInt(token.substring(1), 10);
            return Character.isValidCodePoint(codePoint) ? new String(Character.toChars(codePoint)) : "&" + token + ";";
        } catch (NumberFormatException e) {
            return "&" + token + ";";
        }
    }

    private static HttpUrl getDownloadUrl(HttpUrl base, String path) {
        if (!path.startsWith("/download/")) return null;
        HttpUrl url = base.resolve(path);
        if (url == null || !url.host().equals(base.host()) || !url.encodedPath().startsWith("/download/")) return null;
        return AssrtDownloadSource.downloadUrl(url);
    }
}
