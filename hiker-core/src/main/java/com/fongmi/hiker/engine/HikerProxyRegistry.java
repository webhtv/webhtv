package com.fongmi.hiker.engine;

import com.alibaba.fastjson.JSON;
import com.fongmi.hiker.compat.HikerHost;
import com.fongmi.hiker.compat.HikerLog;
import com.fongmi.hiker.service.parser.JSEngine;
import com.fongmi.hiker.utils.StringUtil;

import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * 规则本地代理（手册「启动代理服务器」）。
 *
 * <p>海阔的 {@code startProxyServer(js)} 会起一个本地服务，播放器每次请求都执行这段 JS，
 * 用 {@code MY_PARAMS} 拿请求参数。这里把「启动服务」交给宿主（复用宿主已有的 HTTP 端口，
 * 不另开端口），hiker-core 只负责：登记 token → JS、按 token 执行并返回内容。
 */
public final class HikerProxyRegistry {

    private static final Map<String, String> CODES = new ConcurrentHashMap<>();

    private HikerProxyRegistry() {
    }

    /** 登记一段代理 JS，返回给播放器的地址；宿主服务没起来时返回空串（调用方要按手册记 WARN）。 */
    public static String register(String code) {
        HikerHost.ProxyBridge bridge = HikerHost.proxy();
        String base = bridge == null ? "" : bridge.base();
        if (StringUtil.isEmpty(base)) {
            HikerLog.w("startProxyServer：宿主代理服务未就绪，无法生成代理地址");
            return "";
        }
        String token = Integer.toHexString((code.hashCode() + "" + System.nanoTime()).hashCode());
        CODES.put(token, code);
        // 手册：地址里要带 m3u8 字样，否则播放器可能不按 m3u8 处理；参数由规则自己往后拼
        return base + "/" + token + ".m3u8";
    }

    public static boolean has(String token) {
        return token != null && CODES.containsKey(token);
    }

    /**
     * 执行一次代理请求，返回 String（纯内容）或 JSON（{body, headers, statusCode}）。
     * 遵循手册：未自定义 header 时 Content-Type 固定为 application/vnd.apple.mpegurl。
     */
    public static Object execute(String token, Map<String, String> params) {
        String code = CODES.get(token);
        if (StringUtil.isEmpty(code)) {
            HikerLog.w("hiker 代理请求命中未知 token：%s", token);
            return "";
        }
        try {
            return JSEngine.getInstance().evalProxy(code, params);
        } catch (Throwable e) {
            HikerLog.e("hiker 代理执行失败 token=%s：%s", token, e.getMessage());
            return "";
        }
    }

    /** 代理返回体转成字符串（JSON 结果取 body 字段）。 */
    public static String bodyOf(Object result) {
        if (result == null) return "";
        if (result instanceof String) return (String) result;
        try {
            com.alibaba.fastjson.JSONObject json = JSON.parseObject(JSON.toJSONString(result));
            if (json == null) return "";
            String body = json.getString("body");
            return body == null ? json.toJSONString() : body;
        } catch (Throwable e) {
            return String.valueOf(result);
        }
    }
}
