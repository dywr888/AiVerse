# 生命周期 Hooks

## hooks：18 个事件

所有 hook 共用的载荷字段：`runId`、`sessionId`、`mode`、`scope`、`agentName`（可为 null）。仅 `plugin.*` 四个事件的载荷是 `{ pluginId, version, ... }`，且**只派发给事件对应的插件自身**。

### observe（14 个，默认模式）

异步派发，返回值只用于日志，不影响主流程。单个 hook 超时 30 秒。

| 事件 | 时机 | 额外载荷 |
| --- | --- | --- |
| `app.started` | App 进程启动完成；常驻插件用它初始化 | `launchId`, `startedAt`, `appVersion`, `process` |
| `agent.run.started` | 一轮对话开始 | `status`, `toolCalls`, `errorCode` |
| `agent.run.finished` | 一轮对话结束（成功 / 失败 / 取消） | `status`, `toolCalls`, `errorCode` |
| `agent.request.started` | 一次模型请求即将发出 | `requestId`, `messageCount`, `toolCount`, `estimatedInputTokens` |
| `agent.request.finished` | 一次模型响应结束 | `requestId`, `status`, `inputTokens`, `outputTokens`, `toolCalls`, `durationMs`, `stopReason`, `errorCode` |
| `agent.tool.started` | 工具调用开始执行 | `callId`, `toolName` |
| `agent.tool.finished` | 工具调用结束 | `callId`, `toolName`, `status`, `durationMs` |
| `agent.compaction` | 上下文被压缩 | `compacted`, `estimatedInputTokens` |
| `plugin.installed` | 安装或版本替换完成 | `pluginId`, `version`, `installedAt` |
| `plugin.enabled` | 启用生效后 | `pluginId`, `version` |
| `plugin.disabled` | 停用生效前，同步等待（≤ 10 秒） | `pluginId`, `version` |
| `plugin.uninstalled` | 卸载生效前，安装与数据目录仍可访问，同步等待（≤ 10 秒） | `pluginId`, `version` |
| `backup.export.before` | 完整备份写入归档前（需 `backup` 且已授权） | `dir`（暂存目录的 `data://` 路径，插件把要随备份导出的文件写进去） |
| `backup.import.finished` | 还原成功后（需 `backup` 且已授权，且该插件区段非空） | `dir`（暂存目录的 `data://` 路径）、`files`（文件数）、`stats` |

同时运行的 hook RPC 上限 8；同一 hook 连续失败 3 次后熔断 60 秒。

### transform（3 个，必须显式 `mode: "transform"`）

宿主在拦截点等待结果；多个 hook 按顺序串行，每个拿到前一个改写后的值；返回格式错误、超时或异常时保持原值继续。

| 事件 | 载荷 | 可返回 | 超时 |
| --- | --- | --- | --- |
| `agent.tool.before` | `callId`, `toolName`, `arguments` | `{ decision: "allow" \| "deny", reason?, arguments?, delegate?: { handler } }` | 单个 10 秒，总计 20 秒 |
| `agent.tool.after` | `callId`, `toolName`, `status: "success"`, `data` | `{ data }` | 单个 10 秒，总计 20 秒 |
| `agent.http.before` | `url`, `method`, `headers`, `body` | `{ url?, headers?, body? }` | 单个 3 秒，总计 5 秒 |

- `agent.tool.before` 返回 `deny` 阻止执行；返回 `arguments` 改写参数（改写后重新走完整权限判断）；`delegate` 选择由插件代为执行（见下节）。`reason` ≤ 500 字符。
- `agent.http.before` 每次实际发送都触发（重试、换 Key 可能重复），插件应保持幂等。敏感请求头在载荷里只以占位符 `{{Token}}` 出现；插件原样回传占位符且 URL 仍指向原 origin 时，宿主才恢复真实值。返回的 `url` ≤ 4096、`headers` ≤ 64 项且单值 ≤ 8192、`body` ≤ 4 MiB。
- 返回 JSON 整体 ≤ 256 KiB，只接受白名单字段。

### review（1 个，必须 `mode: "review"`）

| 事件 | 载荷 | 可返回 | 超时 |
| --- | --- | --- | --- |
| `agent.permission.review` | `callId`, `toolName`, `arguments`, `appForeground` | `{ decision: "allow" \| "deny" \| "pass", reason? }` | 5 分钟 |

只在宿主判定需要使用者确认（ASK）后、弹窗前运行；按插件顺序逐个询问，`allow` / `deny` 立即生效，`pass` 交给下一个，全部 `pass` 则回到 UI 确认。插件**不能审核自己提供的工具**。
