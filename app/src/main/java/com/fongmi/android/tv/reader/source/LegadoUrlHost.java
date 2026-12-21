package com.fongmi.android.tv.reader.source;

import java.util.Map;

import io.legado.app.help.http.StrResponse;
import io.legado.app.model.analyzeRule.LegadoUrlNet;

/** AnalyzeUrl 只负责解析，实际请求仍走 webhtv 的 OkHttp。 */
public final class LegadoUrlHost implements LegadoUrlNet.Host {

    private static final LegadoUrlHost INSTANCE = new LegadoUrlHost();

    private LegadoUrlHost() {
    }

    public static void install() {
        LegadoUrlNet.install(INSTANCE);
    }

    @Override
    public StrResponse fetch(String url, String method, String body, Map<String, String> headers, String charset) {
        try {
            return LegadoHttp.fetchResultWithHeaders(null, url, method, body, headers, charset);
        } catch (Throwable e) {
            throw new IllegalStateException(e);
        }
    }
}
