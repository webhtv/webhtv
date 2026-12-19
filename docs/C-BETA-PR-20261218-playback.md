# C-BETA-PR-20261218 · 向 beta 提交下一集预载与直播时移改动

## Recovery anchor

- 将 `origin/beta` 合入 `dev2` 后，用中文提交并向 `beta` 发起 PR。验收以远端提交一致、PR 方向正确及本次触发的检查通过为准。
- `dev2` 原提交 `0c28f316f7faa867d2d66878b7f584040861a62c` 已完成[播放器集成和定向回归](C-SYNC-SILENT1566-20261217-latest-merge.md)。
- `beta` 基线 [`31e7da758ebd519e40852cdc903df7ac276e6d2b`](https://github.com/Silent1566/webhtv/pull/671) 与共同祖先 `9131ab2d9703d0460faee9f864e968233087bbf2` 文件树相同。

## 检查点 1 · 合并验证

- 直接发起 PR 会遗漏要求同步的合并记录。采用 Git 双亲合并保留 #671 的历史，未改写任何已推送提交。
- 合并无冲突。更新本文和评估索引前，合并树与原 `dev2` 均为 `2f94db089871b92ee5696d5ee9ed2e8857b7fb90`。应用、依赖和工作流沿用已验证版本。
- 若需撤回，合入前可关闭 PR。若已合入，在目标分支上通过新的回退提交撤销该 PR。
- 下一步核对 `dev2` 和恢复标签的远端指向，验证 PR 的 `pull_request` 检查及相应 `push` 检查。
