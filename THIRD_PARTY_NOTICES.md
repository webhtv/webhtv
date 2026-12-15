# 第三方开源声明 / Third-Party Notices

本项目整体以 **GNU General Public License v3.0** 分发（见 `LICENSE.md`）。

## Legado（开源阅读）

- 项目：Legado / 开源阅读
- 主页：https://github.com/gedoor/legado
- 许可证：GNU General Public License v3.0
- 使用范围：`legado-core`、`legado-rhino` 两个模块以及 `app` 内 `com.fongmi.android.tv.reader.source` 适配层的规则解析内核，包含书源规则解析（AnalyzeRule / AnalyzeUrl / SourceRule）、书籍信息（BookInfo）、目录（BookChapterList）、正文（BookContent / ContentProcessor / HtmlFormatter）、替换净化（ReplaceRule）、Rhino JS 引擎封装及其依赖的实体与工具类。
- 修改说明：为嵌入 Android TV / 手机应用，对包内代码做了以下改动——移除 Room 数据库与 Android 组件依赖，改为内存 DAO（`AppDb`）与宿主存储；`AppConfig`、`AppLog`、`toast` 等宿主能力改为最小适配实现；移除简繁转换实现（`ChineseUtils` 原样返回）；Rhino 引擎去掉重复的 `setClassShutter` 调用。规则解析逻辑本身未改写。
- 分发要求：任何再分发本项目的产物，须保留本声明与 `LICENSE.md`，并按 GPL-3.0 提供对应源码。

## Rhino

- 项目：Rhino（Mozilla）
- 许可证：Mozilla Public License 2.0
- 使用方式：通过 `com.github.gedoor:rhino-android` / `org.mozilla:rhino` 依赖引入，未修改源码。

## edge-tts

- 项目：edge-tts（https://github.com/rany2/edge-tts）
- 许可证：GNU General Public License v3.0
- 使用范围：`app` 内 `com.fongmi.android.tv.tts.EdgeDrm` 按上游 `edge_tts/drm.py` 逐位移植的 Sec-MS-GEC v2 令牌算法（含其自定义 SHA-256 初始状态与 CS64 校验），用于微软 Edge「大声朗读」免 Key 合成。
- 修改说明：仅做 Python → Java 的等价移植，算法与常量保持一致；未引入其余模块。
- 分发要求：再分发时保留本声明，并按 GPL-3.0 提供对应源码。

## 其他

其余第三方库及其许可证见各模块 `build.gradle` 依赖与上游项目声明。
