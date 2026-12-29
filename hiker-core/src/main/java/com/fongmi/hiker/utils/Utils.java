package com.fongmi.hiker.utils;

/** 原实现借用 adblockplus 的 Utils，这里只补解析管线用到的两个字符串工具。 */
public final class Utils {

    private Utils() {
    }

    /** 把字符串安全塞进单引号 JS 字面量里（换行、反斜杠、单双引号都转义）。 */
    public static String escapeJavaScriptString(String value) {
        if (value == null) return "";
        StringBuilder sb = new StringBuilder(value.length() + 16);
        for (int i = 0; i < value.length(); i++) {
            char c = value.charAt(i);
            switch (c) {
                case '\\':
                    sb.append("\\\\");
                    break;
                case '\'':
                    sb.append("\\'");
                    break;
                case '"':
                    sb.append("\\\"");
                    break;
                case '\n':
                    sb.append("\\n");
                    break;
                case '\r':
                    sb.append("\\r");
                    break;
                case '\t':
                    sb.append("\\t");
                    break;
                case '\u2028':
                case '\u2029':
                    sb.append(' ');
                    break;
                default:
                    sb.append(c);
            }
        }
        return sb.toString();
    }
}
