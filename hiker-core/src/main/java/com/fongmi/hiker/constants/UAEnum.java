package com.fongmi.hiker.constants;

/**
 * 作者：By 15968
 * 日期：On 2020/7/21
 * 时间：At 21:04
 */

public enum UAEnum {
    AUTO("auto", "自动提取（不建议使用）", ""),
    // UA 字符串按海阔视界 8.83 本体 UAEnum 原值（反编译核对过）：站点侧按 UA 做风控/分流时，
    // 宿主拿一套多年前的旧 UA 去请求，会跟本体走到不同分支——实测有站对移动 UA 直接回
    // Cloudflare 挑战页（跳出「Just a moment」HTML，解析出来是空），本体同源却正常。
    MOBILE("mobile", "移动端（mobile、Android）", "Mozilla/5.0 (Linux; Android 15; 2407FRK8EC Build/AP3A.240617.008; wv) AppleWebKit/537.36 (KHTML, like Gecko) Version/4.0 Chrome/128.0.6613.127 Mobile Safari/537.36"),
    PC("pc", "电脑端（pc、Windows）", "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/126.0.0.0 Safari/537.36");

    UAEnum(String code, String name, String content) {
        this.code = code;
        this.name = name;
        this.content = content;
    }

    private final String code;
    private final String name;
    private final String content;

    public String getName() {
        return name;
    }

    public String getCode() {
        return code;
    }

    public static UAEnum getByName(String name) {
        if (name == null) {
            return AUTO;
        }
        for (UAEnum value : values()) {
            if (value.getName().equals(name)) {
                return value;
            }
        }
        return AUTO;
    }

    public static UAEnum getByCode(String name) {
        if (name == null) {
            return AUTO;
        }
        for (UAEnum value : values()) {
            if (value.getCode().equals(name)) {
                return value;
            }
        }
        return AUTO;
    }

    public String getContent() {
        return content;
    }
}
