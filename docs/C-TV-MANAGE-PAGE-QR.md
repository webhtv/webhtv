# C-TV-MANAGE-PAGE-QR — QR 标准渲染与管理页 LAN 二维码

## Recovery anchor

- 目标：统一二维码为手机标准扫码可识别的黑点白底图像，并在共享管理页对话框显示有效的局域网访问地址二维码。
- 来源：Silent1566/webhtv PR #583 commit 948e38fa43e934b069b1b70dc1470a11f7427e79；父提交 15cafaa963c4b9a1f2b6a094e46889e868590779。PR base 3f469e2fe51716c2068a13b9d48f61de34a89e0d，最终审查 head 56201b65372369c7b62e7d5e9817f7087877a83b。
- 本地实施：原子提交 aabc9dd05913e5923ea0d7097f3135ff40aa7a17（dev1 基线 c66c14d3c5fdbe90f4d5cd88406d10cc72728da3）。dev1 集成提交 bbfa4affc75a7062f93a345609f3b5df5325851a；恢复标签 recovery/C-PR583-DEV1-INTEGRATION/20261204193900-bbfa4affc75a。
- 范围：QRCode.java、共享 ManagePageDialog/layout、三语言标签、QR decode / layout contract tests。排除 PR 中的应用身份、更新 URL、远程设置写入端点、版本、native/二进制及其他 UI。
- 回滚：revert 对应 QR 代码提交，或回滚 PR583 集成 merge 提交；无数据迁移。
- 状态：已随 C-PR583-DEV1-INTEGRATION 合入本地 dev1；QR 定向测试在组合树通过。未推送；未做设备相机实扫。
- 下一动作：设备相机实扫保留为明确的未验证项；源码无需再改。

## 决策与适用边界

### 证据

| 来源 / 等级 | 事实 | WebHTV 影响 |
| --- | --- | --- |
| 上游 PR 精确 commit A：948e38fa43e934b069b1b70dc1470a11f7427e79，QRCode.java、ManagePageDialog.java 和三项新增测试 | 原渲染把定位图画成同心圆、默认极性反色、没有不透明白底、Margin 可为 0；管理页最初只有复制/打开 URL，无扫码区域。 | 方向值得采用；只是源码与像素模型证据，不等于所有相机/设备都验证通过。 |
| DENSO WAVE 官方 QR Code 文档 A：https://www.qrcode.com/en/howto/code.html（2026-12-04 阅读） | QR 符号四周的 quiet zone 规范要求宽度为四个 module。 | 把至少四模块 quiet zone 保留为实现和测试合同。 |
| 本地代码 A：QRCode.java 的所有 getBitmap/getLightBitmap 调用点；ManagePageDialog.java 与 Server.getAddress(false)；共享 dialog_manage_page.xml | 多个 mobile/TV/远程信任/推送页面复用同一 QRCode API；ManagePageDialog 位于 main source set，保留既有权限和服务 stop/open/copy 入口。 | 保持公开签名与标准极性一致；将 QR 添加到共享对话框，不新增设置写 endpoint。 |
| 本地工具测试 A：QRCodeDecodeRoundTripTest 与 ManagePageQrContractTest | 测试驱动生产 QRCode.computeSpec/renderToPainter 生成像素，再由 ZXing 解码；地址检查覆盖 HTTP(S)、loopback、localhost、link-local 和 query 中类似地址字样。 | 证明共享生产绘制指令模型能解码且 URL 判定边界；测试渲染使用 Java rasterizer，不直接执行 Android Canvas 或手机摄像头。 |
| PR review/discussion B | PR 审查将管理页二维码作为窄移植项；无关于此 QR hunk 的独立 follow-up/revert 证据。 | 不合入同 commit 的远程 GitHub 加速源写接口。 |
| Android TV focus 官方指引 / UI 相关论文、性能基准 | 对 QR 内容与尺寸的选择不产生可决定方案的约束；没有 QR 性能主张。 | 标记为不适用，避免扩展研究。 |

### 方案比较

- **不变更**：本地已有 QR API 但普通扫码页会使用反色/透明背景/圆形定位图，且管理页用户仍需手抄 LAN URL。保留此行为的安全性最简单，但不提供所需能力。
- **原样上游**：增加标准色值、4-module margin、方形定位图和管理页二维码。但原 URL 筛选是字符串包含判断，既可能将 query 中的 127.0.0.1 误判为 host，也可能漏过 127.x 或 IPv6 loopback 的格式。
- **窄适配（采用）**：保留 API 和共享 dialog，只显示通过 URI 解析 scheme/host 验证的 LAN http(s) URL；过滤 localhost、127/8、0.0.0.0、IPv6 loopback、169.254/16；图片不可聚焦，保留已有权限检查和服务控制。结果不扩大任何远程写权限。

## 实施与验证

- 原子实现提交：aabc9dd05913e5923ea0d7097f3135ff40aa7a17，提交消息 fix(qr): standardize QR rendering and add LAN QR to ManagePageDialog。
- 实现行为：两个公开 renderer 都为黑点白底；最小 4 modules margin；7×7/5×5/3×3 方角定位图；QR 面板默认 GONE，只有有效 LAN URL 且图像生成成功时显示；非聚焦 ImageView 不打断 TV D-pad 焦点链。
- 测试：QRCodeDecodeRoundTripTest 2 项；ManagePageQrContractTest 3 项。独立分支原测试均过；本次 dev1 组合树 Leanback/Mobile Arm64 Debug 合计 QR 相关 10 项均通过。
- 环境边界：未取得电视设备摄像头实扫；本次工作区连接的设备为手机。QR decode test 通过 ZXing 解码 production geometry/pixel stream，不执行 Android Canvas 位图输出，故不能宣称设备扫描通过。
- 视觉验收边界：没有可靠的相同 viewport/theme Before/After 设备捕获；Android TV 设备缺席。此提交只增加一块默认隐藏、有效 LAN 才显示的 QR 区，原 footer/复制/打开/停止行为保持；未观察到需要否决集成的已知问题。后续如提供 TV 设备，应验证有/无 LAN 的对话框高度与扫码。
- 发布与性能：无 API、依赖、权限、协议、包名、native ABI、包体或性能目标变化；不增加网络请求。二维码包含现有局域网管理 URL，保留原 LAN 服务访问授权边界，不添加认证替代。
- 回滚：单独 revert aabc9dd05913e5923ea0d7097f3135ff40aa7a17 可移除此能力；PR583 merge commit 同样可整批回滚。

## 最终集成坐标

- dev1 集成提交：bbfa4affc75a7062f93a345609f3b5df5325851a。
- 恢复标签：recovery/C-PR583-DEV1-INTEGRATION/20261204193900-bbfa4affc75a。
- 推送：未经授权，不推送。
