# 插件开发指南

本文按 AiVerse 当前源码（`feature/plugins/`）整理，描述的是 **`plugin.json` 清单 + JSON-RPC 进程协议 + 页面桥** 这一套插件系统。所有数字、字段名、上限与行为均来自宿主实现，不是约定俗成的写法；宿主对清单做白名单校验，写错一个字段名就会拒绝安装，所以请逐项对照。

::: tip 文档约定
代码与标识符用英文，说明用中文。术语统一用「插件」；「宿主」指 AiVerse App 本体；「进程」指插件 `runtime` 启动的 Node / Python 子进程；「页面」指插件包内的 HTML，由宿主 WebView 加载。
:::

## 目录

**上手与交付**

- [总览：一份数字表](#总览-一份数字表)
- [包结构与安装限制](#包结构与安装限制)
- [打包、安装、侧载与依赖](#打包、安装、侧载与依赖)
- [商店、索引与更新](#商店、索引与更新)
- [构建工具链与 SDK](#构建工具链与-sdk)
- [示例插件](#示例插件)
- [排错对照表](#排错对照表)

**清单与声明**

- [plugin.json 全字段](#plugin-json-全字段)
- [贡献类型总表](#贡献类型总表)
- [九个数组型贡献](#九个数组型贡献)
- [五个授权型声明](#五个授权型声明)
- [styleTokens 与 configPage](#styletokens-与-configpage)

**运行时与接口**

- [runtime：进程协议](#runtime-进程协议)
- [进程侧 host.\* 方法表（87 个）](#进程侧-host-方法表-87-个)
- [页面桥（91 个分支）](#页面桥-91-个分支)
- [槽位与入口渲染](#槽位与入口渲染)
- [hooks：18 个事件](#hooks-18-个事件)
- [委托工具执行](#委托工具执行)
- [会话源协议](#会话源协议)

---

## 总览：一份数字表

| 项目 | 数量 | 说明 |
| --- | --- | --- |
| `plugin.json` 顶层允许的键 | 15 | 含可选的 `$schema`、`configPage`、`styleTokens`、`icon` |
| `contributes` 允许的键 | 16 | 9 个数组 + 5 个授权对象 + `styleTokens` + `configPage` |
| 宿主槽位 `slot` | 13 | 12 个界面槽 + 1 个数据槽 |
| hook 事件 | 18 | 14 个 observe、3 个 transform、1 个 review |
| 进程侧 `host.*` 方法 | 87 | 插件进程通过 stdout 发起 |
| 页面桥分支 | 91 | 84 个与进程同名的能力 + 7 个页面专属 |
| 样式令牌字段 | 20 | 6 圆角、5 透明度、1 尺寸、1 阴影、7 颜色 |
| 内置示例插件 | 13 | `plugins/samples/` |

一份插件的生命周期：

```text
plugin.zip
  → 解压校验（大小 / 路径 / 重复条目）
  → 解析 plugin.json（白名单字段、格式、引用路径）
  → 读取引用文件（HTML / Markdown / JSON 存在性与大小）
  → 安装预览 → 使用者确认 → 写入 plugins/<id>/
  → 启用后按贡献类型分别生效：
      tools / hooks / sessionSources / 动作入口 → 按需启动插件进程（JSON-RPC over stdio）
      页面类入口 → 宿主 WebView 加载 HTML，经页面桥调用宿主
      skills / agents / mcp / providers / styleTokens → 纯声明式，直接注册
```

---

## 包结构与安装限制

一个插件就是一个目录，根目录放 `plugin.json`：

```text
demo-kit/
├── plugin.json          # 唯一入口声明
├── dist/main.js         # runtime 入口（有 tools / hooks / sessionSources / 动作入口时）
├── schemas/echo.input.json
├── pages/panel.html     # 页面入口
├── skills/hello/SKILL.md
├── agents/reviewer.md
└── mcp/context.json
```

目录名随意，但**安装目录名取清单 `id`**，引用路径一律相对包根。

### 路径约束

清单里所有指向包内文件的值（`runtime.entry`、`dependencies.file`、`inputSchema`、`file`、`page`、`pageFile`、`icon` 图片路径、`configPage`、overlay 的 `page`）都必须满足：

- 非空，长度 ≤ 200，以 `/` 分割后层级 ≤ 8；
- 不以 `/` 开头，不含 `\`、控制字符；
- 每一段都不能为空、不能是 `.` 或 `..`。

此外按类型限定后缀：页面 `.html` / `.htm`，技能与子代理 `.md`，工具 schema 与 MCP `.json`，JavaScript 入口 `.js` / `.mjs` / `.cjs`，Python 入口 `.py`，npm 依赖文件 `.json`，pip 依赖文件 `.txt`。安装时还会检查文件真实存在、且位于包内（不越界）。

### 压缩包限制

安装时逐条校验，任意一项超出即拒绝整个包：

| 项 | 上限 |
| --- | --- |
| 压缩包 | 16 MiB |
| 条目数 | 512 |
| 单个条目 | 4 MiB |
| 解压后总大小 | 32 MiB |
| 条目名 | 不得重复（含仅大小写不同）；不得越界 |

ZIP 里的符号链接与权限位被忽略，所有条目以普通文件写出。按内容类型的单文件上限：

| 内容 | 上限 |
| --- | --- |
| `plugin.json` | 256 KiB |
| 运行时入口 | 512 KiB |
| 页面 HTML（含 overlay 页面） | 512 KiB |
| 技能 / 子代理 Markdown | 512 KiB |
| 工具 JSON Schema | 256 KiB |
| MCP 配置 | 256 KiB |
| 清单图标位图 | 256 KiB |

---

## plugin.json 全字段

```json
{
  "$schema": "../schema/plugin.schema.json",
  "manifestVersion": 1,
  "id": "community.demo-kit",
  "name": { "default": "Demo Kit", "zh-CN": "演示套件" },
  "version": "1.0.0",
  "publisher": "community",
  "repository": "https://github.com/example/demo-kit",
  "description": { "default": "A demo plugin.", "zh-CN": "演示插件。" },
  "license": "MIT",
  "icon": "icons/icon.png",
  "engines": { "pluginApi": "^1.0.0" },
  "runtime": {
    "type": "javascript",
    "entry": "dist/main.js",
    "dependencies": { "tool": "npm", "file": "package.json" },
    "resident": true
  },
  "contributes": {}
}
```

顶层**只允许**这 15 个键，多出任何一个都以 `UNSUPPORTED_FIELD` 拒绝安装：

| 字段 | 必填 | 说明 |
| --- | --- | --- |
| `$schema` | 否 | 仅给编辑器用，宿主不解析其内容 |
| `manifestVersion` | 是 | 整数 `1`，其它值拒绝 |
| `id` | 是 | `发布者.插件名`，正则见下 |
| `name` | 是 | 本地化文本，≤ 80 字符，不能含换行 |
| `version` | 是 | 严格语义化版本，构建元数据会被丢弃 |
| `publisher` | 是 | 必须等于 `id` 第一段 |
| `repository` | 是 | `https://`，须有主机与非空路径，不能含账号、查询串、锚点，≤ 300 |
| `description` | 是 | 本地化文本，≤ 600 字符，允许换行 |
| `license` | 是 | ≤ 100 字符 |
| `icon` | 否 | 内置图标名，或包内 `.png` / `.webp` 相对路径 |
| `engines` | 是 | 只能是 `{ "pluginApi": "范围" }` |
| `runtime` | 条件必填 | 有 `tools` / `hooks` / `sessionSources`，或 `uiEntries` 里有带 `handler` 的入口时必填 |
| `contributes` | 否 | 贡献集合；**可以整体省略**（例如只靠顶层 `styleTokens` 做纯外观插件） |
| `configPage` | 否 | 配置页 HTML 路径；也可写在 `contributes.configPage` |
| `styleTokens` | 否 | 样式令牌；也可写在 `contributes.styleTokens`（两处都写时以 `contributes` 为准） |

### id 与 publisher

- `id` 正则：`^[\p{L}][\p{L}\p{N}_-]{0,31}\.[\p{L}][\p{L}\p{N}_-]{0,31}$`，两段各 ≤ 32 字符，允许 Unicode 字母；
- `publisher` 正则：`^[a-z][a-z0-9-]{0,31}$`，只允许小写 ASCII，且必须等于 `id` 第一段；
- 因此 `id` 第一段实际仍受 `publisher` 约束，只能是 `yhdmgf` 这类小写 ASCII；第二段（插件名）可以用中文；
- `id` 同时是安装目录名；商店侧要求第一段是作者名，`aiverse.*` 为官方保留。

### 本地化文本

`name`、`description`、各贡献的 `title` / `description` / `providers[].name` 都接受两种写法：

```json
{ "name": "演示套件" }
```

```json
{ "name": { "default": "Demo Kit", "zh-CN": "演示套件", "en": "Demo Kit" } }
```

对象写法规则：1～16 个键；键是 `default` 或语言标签（正则 `^[a-z]{2,3}(-[a-z0-9]{2,8})*$`，`zh_CN`、`zh-cn` 会被归一为 `zh-cn`）；值非空且不超长；归一后重复的键视为非法。`default` **不是必填**。

取值顺序：完整标签（`zh-CN`）→ 语言部分（`zh`）→ `default` → `en` → 第一项。

### version 与 engines.pluginApi

- `version` 必须是 `主.次.修订`，可带 `-预发布` 与 `+构建元数据`（后者解析时丢弃）；不允许前导零。
- `pluginApi` 是用空格分隔的一个或多个比较子，全部满足才算兼容：`^1.0.0`、`~1.0.0`、`>=1.0.0`、`>1.0.0`、`<=2.0.0`、`<2.0.0`、`=1.0.0`、`1.0.0`（精确）。不支持 `1.x`、`*`、`||`、连字符区间。宿主当前插件 API 为 `1.0.0`，范围不包含它则以 `API_INCOMPATIBLE` 拒绝。

### 图标

`icon` 以 `.png` / `.webp` 结尾时按包内位图处理（须满足路径约束、文件存在、≤ 256 KiB）；否则必须是内置图标名，正则 `^[a-z][a-z0-9-]{0,31}$`。写 `.svg` / `.jpg` 会被直接拒绝，不会当作图标名。未声明时用宿主默认图标。

### runtime

```json
{
  "runtime": {
    "type": "javascript",
    "entry": "dist/main.js",
    "command": ["node", "--max-old-space-size=256", "dist/main.js"],
    "dependencies": { "tool": "npm", "file": "package.json" },
    "resident": true
  }
}
```

| 字段 | 必填 | 说明 |
| --- | --- | --- |
| `type` | 是 | `javascript`（默认 `node <entry>`）或 `python`（默认 `python3 <entry>`） |
| `entry` | 是 | 包内入口，后缀须与 `type` 匹配 |
| `command` | 否 | 覆盖启动命令，1～16 段，每段非空、≤ 200 字符、不以 `/` 开头、不含 `..`；直接交给 `execve`，不经 shell |
| `dependencies` | 否 | `tool` 为 `npm`（`file` 须 `.json`）或 `pip`（`file` 须 `.txt`） |
| `resident` | 否 | `true` 时进程不参与空闲回收；停用、卸载、版本替换、App 退出仍会关闭 |

`runtime` 内只允许这 5 个键。何时必须声明：`contributes.tools` 非空、`contributes.hooks` 非空、`contributes.sessionSources` 非空、或 `uiEntries` 中任一入口带 `handler`。

---

## 贡献类型总表

`contributes` 是一个对象，允许的键**恰好 16 个**，其它键以 `UNSUPPORTED_CONTRIBUTION` 拒绝。写了 `contributes` 但里面 16 项全空，也视为无效。

| 键 | 形态 | 作用 | 需要 runtime |
| --- | --- | --- | --- |
| `tools` | 数组 ≤ 64 | AI 可调用工具 | 是 |
| `skills` | 数组 ≤ 64 | 技能 Markdown | 否 |
| `agents` | 数组 ≤ 64 | 子代理定义 | 否 |
| `workspaceTools` | 数组 ≤ 64 | 右侧项目工具抽屉里的页面入口 | 否 |
| `uiEntries` | 数组 ≤ 64 | 挂到 13 个宿主槽位的入口 | 仅带 `handler` 的入口 |
| `hooks` | 数组 ≤ 64 | 生命周期 hook | 是 |
| `mcp` | 数组 ≤ 64 | MCP 服务器配置文件 | 否 |
| `providers` | 数组 ≤ 64 | OpenAI 兼容提供商 | 否（通常自行设为常驻） |
| `sessionSources` | 数组 ≤ 64 | 外部会话源 | 是 |
| `shizuku` | 对象 | 声明使用 Shizuku 执行系统命令 | 否 |
| `ssh` | 对象 | 声明使用 SSH 桥 | 否 |
| `backup` | 对象 | 声明接收备份 / 还原事件 | 否 |
| `modelAccess` | 对象 | 声明调用使用者已配置的供应商 | 否 |
| `overlay` | 对象 | 声明系统浮层 | 否 |
| `styleTokens` | 对象 | 宿主组件纯装饰外观 | 否 |
| `configPage` | 字符串 | 插件详情里的配置页 | 否 |

所有数组内的 `id` 都是局部 ID：正则 `^[A-Za-z][A-Za-z0-9_-]{0,63}$`，同一数组内不可重复（`DUPLICATE_ID`）。

---

## 九个数组型贡献

### 1. tools —— AI 可调用工具

```json
{
  "tools": [
    {
      "id": "echo",
      "title": { "default": "Echo", "zh-CN": "回显" },
      "description": { "default": "Echo the given text.", "zh-CN": "原样回显文本。" },
      "inputSchema": "schemas/echo.input.json",
      "handler": "tools.echo"
    }
  ]
}
```

| 字段 | 必填 | 说明 |
| --- | --- | --- |
| `id` | 是 | 局部 ID |
| `title` | 是 | 本地化，≤ 80 |
| `description` | 否 | 本地化，≤ 600；省略时为空串（供 AI 判断何时调用） |
| `inputSchema` | 是 | 包内 `.json`，≤ 256 KiB，根必须是 `{"type": "object"}` |
| `handler` | 是 | 进程 handlers 表里的键 |

生效方式：注册为 AI 工具，对模型暴露的名字是 `plugin__<插件ID>__<工具ID>`（如 `plugin__community.demo-kit__echo`）。首次调用才启动进程，以 `tool.invoke` 调用 `handler`，`args` 就是模型给出的工具参数，单次默认超时 120 秒。handler 返回的 JSON 直接作为工具结果交给模型；抛错则为工具失败。插件工具按外部工具处理：默认需要使用者确认，PLAN 模式下被权限策略拦截；且不能经 `host.tools.execute` 调用。

### 2. skills —— 技能

```json
{ "skills": [{ "id": "hello", "file": "skills/hello/SKILL.md" }] }
```

`file` 是包内 `.md`（≤ 512 KiB），用宿主技能解析器解析，正文不能为空。生效后名字为 `<插件ID>:<局部ID>`；`description` 会被压成单行放进系统提示词的技能清单；**不附带资源目录**（`dirPath` 置空），技能引用的附件文件不会随包暴露给模型。

### 3. agents —— 子代理

```json
{ "agents": [{ "id": "reviewer", "file": "agents/reviewer.md" }] }
```

`file` 须能被子代理解析器解析，**不得声明 `provider` 或 `model`**（一律继承父会话），`description` 同样压成单行。名字为 `<插件ID>:<局部ID>`。

### 4. workspaceTools —— 项目工具页

```json
{
  "workspaceTools": [
    {
      "id": "build-apk",
      "title": { "default": "Build APK", "zh-CN": "构建 APK" },
      "description": { "default": "Build the current project." },
      "icon": "hammer",
      "category": "构建",
      "pageFile": "pages/build-apk.html"
    }
  ]
}
```

| 字段 | 必填 | 说明 |
| --- | --- | --- |
| `id` / `title` | 是 | 局部 ID；本地化 ≤ 80 |
| `description` | 否 | 本地化 ≤ 600，默认空串 |
| `icon` | 否 | 任意短标签，≤ 32，默认 `play` |
| `category` | 否 | ≤ 32，默认 `通用` |
| `pageFile` | 是 | 包内 `.html` / `.htm`，≤ 512 KiB |

生效方式：出现在右侧项目工具抽屉，按 `category` 分组；点击后以 WebView 打开该页面，页面可用页面桥。键名为 `<插件ID>:<局部ID>`。

### 5. uiEntries —— 槽位入口

```json
{
  "uiEntries": [
    {
      "id": "memory",
      "title": { "zh-CN": "记忆管理", "en": "Memory" },
      "slot": "settings.ai",
      "page": "pages/memory.html",
      "icon": "book"
    },
    {
      "id": "sync",
      "title": { "zh-CN": "同步笔记" },
      "slot": "drawer.footer",
      "icon": "refresh",
      "handler": "actions.sync",
      "confirm": true
    }
  ]
}
```

| 字段 | 必填 | 说明 |
| --- | --- | --- |
| `id` | 是 | 局部 ID，同一插件内唯一 |
| `title` | 是 | 本地化 ≤ 80 |
| `slot` | 是 | 13 个槽位之一（见[槽位与入口渲染](#槽位与入口渲染)） |
| `page` | 二选一 | 包内 `.html` / `.htm` |
| `handler` | 二选一 | 进程 handler 名；需要 `runtime` |
| `confirm` | 否 | 只能配合 `handler`，执行前弹确认框 |
| `icon` | 否 | ≤ 32，默认 `book` |

规则：`page` 与 `handler` 必须且只能出现一个；**每个槽位最多 2 条**，数组总长 ≤ 64。动作入口以 `ui.invoke` 调用，`args` 固定带 `entryId`、`slot`，以及当前上下文里存在的 `sessionId`、`path`、`isDirectory`、`selection`、`language`、`lineStart`、`lineEnd`；返回 `{ "message": "..." }` 时宿主展示该文案。

### 6. hooks —— 生命周期 hook

```json
{
  "hooks": [
    { "id": "run-log", "event": "agent.run.finished", "handler": "hooks.runFinished" },
    { "id": "guard-bash", "event": "agent.tool.before", "handler": "hooks.guardBash", "mode": "transform" },
    { "id": "review", "event": "agent.permission.review", "handler": "hooks.review", "mode": "review" }
  ]
}
```

| 字段 | 必填 | 说明 |
| --- | --- | --- |
| `id` | 是 | 局部 ID |
| `event` | 是 | 18 个事件之一 |
| `handler` | 是 | 进程 handler 名 |
| `mode` | 否 | `observe`（默认）、`transform`、`review`；**必须与事件所属模式完全一致** |

详细载荷、返回值与超时见 [hooks：18 个事件](#hooks-18-个事件)。`backup.*` 事件必须同时声明 `contributes.backup`。

### 7. mcp —— MCP 服务器

```json
{ "mcp": [{ "id": "project-context", "file": "mcp/project-context.json" }] }
```

`file` 是包内 `.json`（≤ 256 KiB），内容为 `{"mcpServers": {...}}`，解析不出任何 server 视为无效。每个 server 名会被改写为 `plugin__<插件ID>__<局部ID>__<原名>`（非字母数字下划线连字符的字符替换为 `_`），避免覆盖使用者的全局 MCP 配置。

### 8. providers —— OpenAI 兼容提供商

```json
{
  "providers": [
    {
      "id": "gateway",
      "name": { "zh-CN": "本地网关", "en": "Local Gateway" },
      "description": { "zh-CN": "本机 OpenAI 兼容服务" },
      "format": "openai",
      "baseUrl": "http://127.0.0.1:18080/v1"
    }
  ]
}
```

| 字段 | 必填 | 说明 |
| --- | --- | --- |
| `id` | 是 | 局部 ID |
| `name` | 是 | 本地化 ≤ 80 |
| `description` | 否 | 本地化 ≤ 600 |
| `format` | 是 | 目前只有 `openai` |
| `baseUrl` | 是 | `http` / `https` 绝对地址，不含账号、查询串、锚点，≤ 2048；末尾 `/` 会被去掉 |

生效方式：启用后在供应商列表注册一个 id 为 `plugin:<插件ID>:<提供商ID>` 的条目，带「插件」标记；停用或卸载即移除。宿主复用现有 OpenAI 适配器请求，不内置其它协议。插件通常要自己启动兼容服务，并把 `runtime.resident` 设为 `true`。进程可通过 `host.providers.*` 维护该提供商的模型列表、上下文窗口与单 Key。

### 9. sessionSources —— 外部会话源

```json
{
  "sessionSources": [
    {
      "id": "team",
      "title": { "zh-CN": "团队群聊", "en": "Team chat" },
      "handlers": {
        "listSessions": "sources.list",
        "readSession": "sources.read",
        "sendMessage": "sources.send",
        "interruptSession": "sources.interrupt",
        "createSession": "sources.create",
        "refresh": "sources.refresh"
      }
    }
  ]
}
```

| 字段 | 必填 | 说明 |
| --- | --- | --- |
| `id` | 是 | 局部 ID |
| `title` | 是 | 本地化 ≤ 80 |
| `handlers.listSessions` / `readSession` | 是 | 进程 handler 名 |
| `handlers.sendMessage` / `interruptSession` / `createSession` / `refresh` | 否 | 缺省时对应操作不可用 |

生效方式：侧栏出现该来源的分组；宿主通过 `ui.invoke` 调用上述 handler 拉取会话与消息，不把外部消息写入本地数据库。协议见[会话源协议](#会话源协议)。

---

## 五个授权型声明

`shizuku`、`ssh`、`backup`、`modelAccess` 都是 `{ "purpose": "..." }`（1～200 字符），`overlay` 多一个 `surfaces` 数组。它们只出现在安装预览与插件详情的授权界面，本身不授予任何能力。

| 声明 | 解锁的能力 | 授权方式 |
| --- | --- | --- |
| `shizuku` | 进程 `host.shizuku.exec`、页面 `aicode.shizuku.exec` | 使用者在插件详情单独开启；且系统 Shizuku 服务须处于就绪状态 |
| `ssh` | 进程 `host.ssh.list` / `host.ssh.exec`、页面 `aicode.ssh.*` | 使用者单独开启；只能在**使用者已配置**的 SSH 服务器上执行 |
| `backup` | `backup.export.before` / `backup.import.finished` 事件；`backup.data` 槽位 | 使用者单独开启 |
| `modelAccess` | 进程 `host.model.*`、页面 `aicode.model.*` | **无需单独授权**，声明即可；未声明调用返回 `MODEL_ACCESS_NOT_DECLARED` |
| `overlay` | 宿主托管的系统浮层 | 使用者单独开启，且 App 须有「显示在其他应用上层」权限 |

```json
{
  "shizuku": { "purpose": "切换免打扰与查询系统设置" },
  "ssh": { "purpose": "在使用者已配置的服务器上执行部署命令" },
  "backup": { "purpose": "把额外数据随备份一起导出" },
  "modelAccess": { "purpose": "在团队群聊中轮流调用多个模型" },
  "overlay": {
    "purpose": "悬浮小组件与状态 HUD",
    "surfaces": [
      { "id": "pet", "page": "pages/pet.html", "width": 240, "height": 320, "draggable": true, "snap": "x" }
    ]
  }
}
```

### overlay 的 surfaces

| 字段 | 必填 | 说明 |
| --- | --- | --- |
| `id` | 是 | 局部 ID，同一插件内唯一 |
| `page` | 是 | 包内 `.html` / `.htm`，≤ 512 KiB |
| `width` | 否 | 默认 240，范围 48–720（dp） |
| `height` | 否 | 默认 320，范围 48–1200（dp） |
| `draggable` | 否 | 默认 `true` |
| `snap` | 否 | `none`（默认）、`x`、`y`、`both` |

`surfaces` 至少 1 个、最多 3 个。声明只定义默认外观；真正显示由进程调用 `host.overlay.create`（或页面 `aicode.overlay.create`）。浮层页面用 `aicode.overlay.postMessage` 发给进程（进程收到 `overlay.message` handler，`args` 为 `{overlayId, payload}`），进程用 `host.overlay.postMessage` 回传，页面用 `aicode.overlay.onMessage` 接收。可见性策略 `setVisibilityPolicy` 取 `foreground` / `background` / `always`。

---

## styleTokens 与 configPage

### styleTokens —— 纯装饰外观

写在顶层或 `contributes.styleTokens`（后者优先）。只改宿主组件「长什么样」，不改功能、布局、内容，也接触不到使用者数据。每个字段独立可选；同一字段以**第一个声明它的已启用插件**为准，整体优先级为 插件 > 使用者设置 > 默认值；停用即恢复。至少写一个字段，空对象无效。

| 字段 | 类型 | 范围 | 作用 |
| --- | --- | --- | --- |
| `chatInputRadius` | 圆角 | 0–48 | 聊天输入框圆角 |
| `cardRadius` | 圆角 | 0–48 | 卡片圆角 |
| `buttonRadius` | 圆角 | 0–48 | 按钮圆角 |
| `fieldRadius` | 圆角 | 0–48 | 输入框 / 文本域圆角 |
| `bubbleRadius` | 圆角 | 0–48 | 聊天气泡圆角 |
| `imageRadius` | 圆角 | 0–48 | 图片圆角 |
| `userBubbleOpacity` | 透明度 % | 10–100 | 使用者气泡 |
| `assistantBubbleOpacity` | 透明度 % | 10–100 | AI 回复气泡 |
| `chatPanelOpacity` | 透明度 % | 10–100 | 聊天面板（输入框、悬浮面板、气泡等） |
| `topBarOpacity` | 透明度 % | 10–100 | 聊天顶栏；未声明颜色时回退主题底色 |
| `drawerOpacity` | 透明度 % | 10–100 | 侧栏；未声明颜色时回退页面背景 |
| `chatInputMinHeight` | 尺寸 dp | 0–160 | 聊天输入框最小高度 |
| `chatInputShadow` | 阴影 dp | 0–40 | 聊天输入框阴影强度；声明后覆盖宿主原阴影，填 `0` 即无阴影 |
| `bubbleUserColor` | 颜色 | 令牌名 / 十六进制 | 使用者气泡底色 |
| `bubbleUserTextColor` | 颜色 | 同上 | 使用者气泡文字色 |
| `topBarColor` | 颜色 | 同上 | 聊天顶栏底色 |
| `topBarTextColor` | 颜色 | 同上 | 聊天顶栏标题色 |
| `drawerColor` | 颜色 | 同上 | 侧栏底色 |
| `drawerTextColor` | 颜色 | 同上 | 侧栏条目文字色 |
| `iconColor` | 颜色 | 同上 | 图标颜色 |

数值字段只接受整数（不能是字符串），越界或类型不对使整个清单无效。颜色接受 16 个语义令牌名之一（`primary`、`onPrimary`、`secondary`、`tertiary`、`surface`、`surfaceVariant`、`background`、`onSurface`、`onSurfaceVariant`、`outline`、`error`、`success`、`warning`、`info`、`cardSurface`、`pageBackground`）或 `#RRGGBB` / `#AARRGGBB`；令牌名跟随亮暗主题自动变化。

```json
{ "styleTokens": { "bubbleRadius": 22, "bubbleUserColor": "cardSurface", "userBubbleOpacity": 85, "topBarOpacity": 90 } }
```

### configPage —— 配置页

顶层或 `contributes.configPage` 写一个包内 `.html` / `.htm` 路径（≤ 512 KiB）。它只出现在「设置 → 插件 → 插件详情 → 配置」标签，不会混入设置主菜单；仅在插件启用且首次切到配置标签时加载。配置页是普通插件页面，可用页面桥全部能力。停用、卸载或替换安装会使旧页面桥失效并取消其在途任务；重新启用后需重新打开页面。

---

## runtime：进程协议

### 启动与环境

- 进程在**当前激活的 Linux 容器**里运行（远程 SSH 模式下仍在手机端容器），工作目录是插件安装目录在容器内的映射 `/root/.aiverse/plugins/<id>/`，因此可以直接读包内文件、`node_modules` 或 `.venv`；
- 容器未初始化时进程无法启动，所有经进程的调用返回 `PLUGIN_RUNTIME_UNAVAILABLE`；
- 启动时注入环境变量：`AICODE_PLUGIN_ID`、`AICODE_PLUGIN_VERSION`、`AICODE_DATA_DIR`（插件数据目录的容器路径）、`AICODE_WORKSPACE`（当前工作区根）；
- 默认命令 `node <entry>` / `python3 <entry>`，可用 `runtime.command` 覆盖；
- 非常驻进程空闲 10 分钟后回收；调用超时时，非常驻进程会被关闭，下次调用重启；常驻进程只在停用、卸载、版本替换或 App 退出时关闭。

### 消息格式

宿主与进程之间通过 **stdin / stdout 单行 JSON-RPC 2.0** 通信，一行一条：

```text
宿主 → 插件：{"jsonrpc":"2.0","id":"...","method":"tool.invoke","params":{"handler":"tools.echo","args":{...}}}
插件 → 宿主：{"jsonrpc":"2.0","id":"...","result":{...}}
插件 → 宿主：{"jsonrpc":"2.0","id":"host-1","method":"host.fs.read","params":{"path":"data://notes.md"}}
宿主 → 插件：{"jsonrpc":"2.0","id":"host-1","result":{...}}
插件 → 宿主：{"jsonrpc":"2.0","method":"plugin.event","params":{"name":"...","payload":...}}   （通知，无 id）
```

宿主只会向插件下发三种 `method`，都按 `params.handler` 路由到进程的 handlers 表：

| method | 触发 | `params.args` |
| --- | --- | --- |
| `tool.invoke` | AI 调用工具；槽位动作；会话源 handler；浮层消息；tip 按钮回调；委托执行 | 工具参数 / 入口上下文 / 会话源请求 / `{overlayId, payload}` / 委托操作 |
| `hook.invoke` | 事件派发 | 事件载荷 |
| `ui.invoke` | 槽位动作入口、会话源 handler、`sessionSource.follow` / `unfollow` | 见各节 |

handler 返回值序列化为 `result`；返回 `undefined` 时宿主收到 `null`；抛错转成 `error`。进程写到 stderr 的内容会转入应用日志；handler 还可返回 `logs` 数组（≤ 50 行、单行 500 字符）主动写日志。

插件主动发出的通知只有 `plugin.event` 会被处理（转发给同插件已打开的页面），其它通知被忽略。

### 最小 runtime（纯 Node，无 SDK）

```js
const readline = require('readline');
const send = (msg) => process.stdout.write(JSON.stringify(msg) + '\n');

const handlers = {
  'tools.echo': async (args) => ({ message: `Hello, ${args.name || 'world'}!` }),
  'actions.sync': async () => ({ message: '已同步' })
};

readline.createInterface({ input: process.stdin }).on('line', (line) => {
  let msg; try { msg = JSON.parse(line); } catch { return; }
  if (!msg || typeof msg.method !== 'string' || msg.id == null) return;
  const handler = handlers[msg.params?.handler];
  if (!handler) return send({ jsonrpc: '2.0', id: msg.id, error: { code: 'HANDLER_NOT_FOUND', message: msg.params?.handler } });
  Promise.resolve().then(() => handler(msg.params.args || {})).then(
    (result) => send({ jsonrpc: '2.0', id: msg.id, result: result ?? null }),
    (err) => send({ jsonrpc: '2.0', id: msg.id, error: { code: err.code || 'PLUGIN_ERROR', message: String(err.message || err) } })
  );
});
```

### 委托执行的 handler 协议（非 SDK）

被委托执行工具的 handler 会收到 `operation` 为 `start` / `next` / `cancel` 的请求，响应格式见[委托工具执行](#委托工具执行)。

---

## 进程侧 host.* 方法表（87 个）

进程用 `{"jsonrpc":"2.0","id":"...","method":"host.xxx","params":{...}}` 调用，宿主回 `result` 或 `error`（`error.code` 是稳定错误码，如 `PARAM_MISSING`、`PATH_DENIED`、`TOO_LARGE`、`PLUGIN_INACTIVE`）。方法名与 SDK `HostMethodMap` 一一对应，由 `scripts/check-host-methods.mjs` 校验。

### 文件 `host.fs.*`（11）

路径为当前执行环境的真实绝对路径：本地模式是容器内路径（与终端一致），SSH 模式是远端路径；`~` 展开到 home；裸相对路径挂到工作区根；`data://` 映射到插件自己的数据目录（卸载时清除）。单次读 ≤ 512 KiB，写 ≤ 1 MiB，列表最多 500 项，路径 ≤ 1024 字符，不能修改受保护的根目录。

| 方法 | 入参 | 返回 |
| --- | --- | --- |
| `host.fs.read` | `path`，可选 `offset` / `limit`（字节） | `{ content, size, returned, nextOffset, truncated }`；不传 `limit` 且整文件超 512 KiB 报 `TOO_LARGE` |
| `host.fs.write` | `path`, `content` | `{ ok }` |
| `host.fs.append` | `path`, `content` | `{ ok }` |
| `host.fs.list` | `path` | 目录条目列表 |
| `host.fs.stat` | `path` | 大小、是否目录、修改时间等 |
| `host.fs.mkdir` | `path` | `{ ok }` |
| `host.fs.delete` | `path` | `{ ok }` |
| `host.fs.rename` | `from`, `to` | `{ ok }` |
| `host.fs.copy` | `from`, `to`, `overwrite`（默认 false） | `{ ok }` |
| `host.fs.readBinary` | `path` | `{ base64, size }` |
| `host.fs.writeBinary` | `path`, `base64` | `{ ok }` |

### Shell 与终端（8）

| 方法 | 入参 | 返回 / 说明 |
| --- | --- | --- |
| `host.bash` | `command`（≤ 4000 字符），`timeout`（秒，默认 30，上限 300） | `{ output, exitCode, truncated }`；在当前工作区一次性执行 |
| `host.terminal.run` | `command`, `title`（≤ 120） | `{ tabId, state }`；在共享终端新建标签，页面关闭不停止 |
| `host.terminal.poll` | `tabId`, `offset` | `{ output, offset, state, exitCode?, truncated }` |
| `host.terminal.write` | `tabId`, `text`, `appendNewline`（默认 true） | `{ ok }` |
| `host.terminal.stop` | `tabId` | 发 Ctrl-C；超时则关标签 |
| `host.terminal.close` | `tabId` | 关闭标签 |
| `host.terminal.list` | — | 本插件创建的标签及状态 |
| `host.shizuku.exec` | `command`, `timeout`（秒，默认 120） | `{ output, exitCode, truncated }`；需声明并授权 `shizuku` |

### SSH（2，需声明并授权 `ssh`）

| 方法 | 入参 | 返回 |
| --- | --- | --- |
| `host.ssh.list` | — | 使用者已配置的服务器 `[{ id, name }]` |
| `host.ssh.exec` | `serverId`, `command`, `timeout`（秒，默认 120） | `{ output, exitCode, truncated }`；独立连接，用完即关 |

### 端口映射（3）

| 方法 | 入参 | 返回 |
| --- | --- | --- |
| `host.ports.forward` | `requestedPort`（必填），`targetHost`（默认 127.0.0.1），`targetPort`（默认同 requestedPort） | `{ localPort }` |
| `host.ports.close` | `port`（即 requestedPort） | `{ closed }` |
| `host.ports.list` | — | `[{ requestedPort, localPort }]` |

进程退出时该插件的全部映射被回收。

### 聊天与会话 `host.chat.*`（17）

全部限定当前工作区。

| 方法 | 入参 | 返回 |
| --- | --- | --- |
| `host.chat.listSessions` | `includeSubagents`（默认 false），`limit` | `{ sessions: [...] }` |
| `host.chat.createSession` | `title?`, `mode?` | `{ session }` |
| `host.chat.listMessages` | `sessionId`, `limit`, `before` / `after`（时间戳，二选一） | `{ sessionId, messages, hasMore }` |
| `host.chat.sendMessage` | `sessionId`, `text` | `{ sessionId, accepted }`；真正发送一轮对话 |
| `host.chat.setDraft` | `sessionId?`, `text`, `append`（默认 false） | `{ accepted }` |
| `host.chat.stop` | `sessionId` | `{ accepted }` |
| `host.chat.openSession` | `sessionId` | 跳转到该会话 |
| `host.chat.getSession` | `sessionId` | `{ session }` |
| `host.chat.renameSession` | `sessionId`, `title` | `{ ok, session }` |
| `host.chat.pinSession` | `sessionId`, `pinned` | `{ ok, session }` |
| `host.chat.deleteSession` | `sessionId` | `{ accepted }` |
| `host.chat.getRunState` | `sessionId` | `{ sessionId, run }` |
| `host.chat.waitForRun` | `sessionId`, `timeoutMs` | `{ sessionId, timedOut, run }` |
| `host.chat.listApprovals` | `sessionId` | `{ tool, question, plan }`，无则为 `null` |
| `host.chat.resolveToolApproval` | `sessionId`, `requestId`, `choice`（`once` / `allow` / `always` / `reject` / `deny`） | `{ ok }`；不可记忆的请求写 `always` 报 `NOT_REMEMBERABLE` |
| `host.chat.resolveQuestion` | `sessionId`, `requestId`, `answers: [{ question, selected: [...], customText? }]` | `{ ok }` |
| `host.chat.resolvePlanApproval` | `sessionId`, `requestId`, `choice` | `{ ok }` |

### 模型句柄 `host.model.*`（7，需声明 `modelAccess`）

插件拿不到 Key；请求经宿主适配器发出并计入对应渠道用量。每个插件最多同时持有 16 个句柄、8 条流；`start` 请求体 ≤ 3 Mi 字符，`read` 单次最多 500 个事件、最长等待 20 秒。

| 方法 | 入参 | 返回 |
| --- | --- | --- |
| `host.model.listProviders` | — | `{ providers: [{ id, name, type, enabled, hasKey, isPlugin, isDefault, defaultModel, selectedModel, modelCount }] }`；不含 Key、地址、自定义头、代理 |
| `host.model.listModels` | `providerId` | `{ providerId, models: [...], truncated? }`；不联网 |
| `host.model.create` | `providerId`, `model?`, `systemPrompt?`, `params?`, `name?` | `{ handle }`；`params` 支持 `temperature`、`maxOutputTokens`、`reasoningEffort` |
| `host.model.start` | `handleId`, `messages`, `tools?`, `systemPrompt?`, `params?` | `{ streamId }` |
| `host.model.read` | `streamId`, `cursor`（默认 0）, `maxEvents`, `waitMs` | `{ streamId, events, cursor, done, status?, final?, error? }`；事件类型 `text` / `reasoning` / `retry` / `keySwitch` / `usage` |
| `host.model.cancel` | `streamId` | `{ ok }` |
| `host.model.close` | `handleId` | `{ ok }` |

### 插件提供商维护 `host.providers.*`（5）

只作用于调用方插件自己通过 `contributes.providers` 注册的提供商。

| 方法 | 入参 | 说明 |
| --- | --- | --- |
| `host.providers.listModels` | `providerId` | 该提供商当前模型列表 |
| `host.providers.addModel` | `providerId`, `model`, `options.contextTokens?` | 追加模型，重复视为成功；无选中模型时自动选中 |
| `host.providers.deleteModel` | `providerId`, `model` | 删除；删的是选中模型时回退 |
| `host.providers.setModelContext` | `providerId`, `model`, `contextTokens` | 设置上下文窗口 |
| `host.providers.setApiKey` | `providerId`, `apiKey` | 单 Key，空串清除；只加密落盘、不回显 |

### 宿主工具（4）

| 方法 | 入参 | 说明 |
| --- | --- | --- |
| `host.tools.list` | `includeSchema`（默认 false） | 宿主 AI 工具与 MCP server 状态（只读） |
| `host.tools.execute` | `name`, `arguments`, `timeoutMs?`, 会话上下文 | 执行内置 / MCP 工具；`plugin__` 工具与需要会话的工具不允许；受权限策略约束，需确认时挂起等使用者处理。**应用内浏览器**就是内置工具 `browser`，`arguments` 形如 `{ "action": "navigate", "url": "https://example.com" }`，动作有 `navigate` / `click`（`selector`）/ `type`（`selector` + `text`）/ `getText` / `screenshot` / `evaluate`（`script`）/ `scroll` / `back` / `forward` / `reload`，返回 JSON 文本结果；经此调用会在当前会话里走工具授权，与 AI 自己调用 `browser` 工具一致 |
| `host.tools.pending` | `sessionId` | 本插件发起的待审批请求 `{ approval }` |
| `host.tools.resolve` | `requestId`, `choice` | 回传使用者的选择（仅限本插件发起的请求） |

### 会话源推送 `host.sessionSource.*`（6，需声明 `sessionSources`）

见[会话源协议](#会话源协议)。

### 系统能力（13）

| 方法 | 入参 | 说明 |
| --- | --- | --- |
| `host.clipboard.read` | — | `{ text }` |
| `host.clipboard.write` | `text` | `{ ok }` |
| `host.share.text` | `text`, `title?` | 系统分享文本 |
| `host.share.image` | `path`, `title?` | 分享工作区图片（≤ 20 MiB） |
| `host.share.file` | `path`, `title?` | 分享工作区文件（≤ 20 MiB） |
| `host.ui.openUrl` | `url`（http / https） | **只用系统浏览器打开**，不会在应用内打开；要操作应用内（侧边栏）浏览器见下方 `host.tools.execute` + `browser` 工具 |
| `host.webview.login` | `loginUrl`, `targetDomain` / `cookieName` / `timeoutMs` / `localStorageKeys`（或 `url` + `cookieUrls`） | 应用内打开登录页并取该域 Cookie（含 HttpOnly）；需使用者确认且校验域名白名单；Cookie 只在内存传递、不落盘，登录页关闭后按目标域及其子域逐个 host 清理；取消抛 `LOGIN_CANCELED`；返回 `{ url, finalUrl, cookies }` |
| `host.app.info` | — | `{ packageName, versionName, versionCode, sdkInt, languageTag }` |
| `host.app.isForeground` | — | 布尔 |
| `host.log` | `level`, `message`, `tag?` | 写应用日志 |
| `host.notify` | `title`, `body`, `key?` | 系统通知；每个插件独立 tag，不覆盖他人通知 |
| `host.tip` | `text`, `title?`, `action?: { label, handler }` | 聊天内提示条；队列有界，同一插件只留最新一条；点击按钮时以 `tool.invoke` 调用 `handler` |
| `host.http.request` | `url`, `method`（默认 GET）, `headers?`, `body?`, `timeout`（秒） | 宿主代理的 HTTP；不跟随重定向、不注入宿主凭据；响应体最多 1 MiB；有 body 未设 Content-Type 时按 `application/json`；返回 `{ status, headers, body, truncated }` |

### 应用内登录 `host.webview.login`

让插件在自己的应用内窗口里打开目标站点的登录页，用户登录完成后把该站点的 Cookie 回传给插件，无需跳到系统浏览器。适合插件要接入需要账号的第三方服务（网盘、论坛、模型站点等）。

**流程**

1. 插件调用 `host.webview.login`，宿主先弹出确认框，写明是哪个插件、要登录哪个域名；用户点允许后才加载登录页。
2. 登录页在应用内打开，与内置浏览器共用同一套 Cookie 与主题，不会出现白框。
3. 用户在登录页完成登录后，点右上角「保存」；宿主读取当前地址的 Cookie（含 HttpOnly），再按目标域二次过滤。
4. 宿主回传 `{ url, finalUrl, cookies }`（声明了 `localStorageKeys` 时再加 `localStorage`），`cookies` 是 `{ name: value }` 对象；这些凭证只在内存里传递，不落盘、不写日志。
5. 回传完成后按登录过程中访问过的、属于目标域及其子域的每个 host 逐个清理 Cookie（子域上的 host-only Cookie 也在清理范围内），并按这些 host 的 origin 清理网站存储；内置浏览器里其它站点不受影响。

系统返回键或关闭按钮 → 报错 `CANCELLED`；超过 `timeoutMs` → `TIMEOUT`；同一插件同时只能有一个登录请求，否则 `REQUEST_EXISTS`。

**参数**

| 参数 | 必填 | 说明 |
| --- | --- | --- |
| `loginUrl` | 是（或用兼容写法 `url`） | 登录页地址，必须是 http / https，且 host 必须等于 `targetDomain` 或是它的子域 |
| `targetDomain` | 否 | 登录完成判定的目标域；回传时只取该域及其子域的 Cookie。缺省时取 `cookieUrls` 首个 host，再缺省取 `loginUrl` 自身 host。兼容写法 `cookieUrls`（数组） |
| `cookieName` | 否 | 只回传指定名字的 Cookie；传了但没读到时报错，防止把「没登录」当成成功 |
| `timeoutMs` | 否 | 登录超时毫秒数，默认 300000（5 分钟），下限 10000、上限 600000，超出自动钳制 |
| `localStorageKeys` | 否 | 字符串数组，最多 10 个，每个只允许字母、数字和 `_ . : -`（≤ 64 字符）。传了之后，点「保存」时会在登录页里读取这些键的 `localStorage` 值，随结果 `localStorage` 字段回传；用于凭证放在 localStorage 而不是 Cookie 的站点（如 DeepSeek 网页版的 `userToken`） |

**返回**

| 字段 | 说明 |
| --- | --- |
| `url` | 点「保存」时登录页的最终地址 |
| `finalUrl` | 与 `url` 相同，兼容另一种风格插件的读取字段 |
| `cookies` | `{ name: value }`，只含目标域及其子域的 Cookie |
| `localStorage` | 仅当传了 `localStorageKeys` 时出现：`{ key: value }`，只含声明过且读到的键；读取失败时带 `__error` 说明原因 |

**示例**

```js
const r = await host.call('host.webview.login', {
  loginUrl: 'https://example.com/login',
  targetDomain: 'example.com',
  cookieName: 'session',
  timeoutMs: 180000
});
// r.cookies.session 即登录凭证；后续请求请用 host.http.request 自带 Cookie 头
```

**Cookie 存在哪里、插件怎么取用**

宿主**不保存** Cookie。点「保存」时宿主从登录 WebView 的 Cookie 管理器读出当前站点的 Cookie，装进返回值的 `cookies` 一次性交给插件；登录页关闭后会立刻清掉目标域及其子域上、本次登录过程中访问过的每个 host 的 Cookie。因此：

| 问题 | 答案 |
| --- | --- |
| 宿主有没有把 Cookie 存到文件或系统 Cookie 里 | 没有。只在内存里传给调用方，不落盘、不写日志 |
| 内置浏览器 / 侧边栏浏览器会不会因此处于登录态 | 不会。登录态在回传后按域逐个 host 清理（含子域），两边不共享 |
| 登录页写进 localStorage 的数据会不会保留 | 会保留。Cookie 与 IndexedDB 会按域清理，但系统 WebView 不提供按站点清 localStorage 的接口，需要插件自己避免把凭据放在 localStorage |
| 插件后续请求会不会自动带上 Cookie | 不会。`host.http.request` 不注入任何宿主凭据，需要插件自己放进 `Cookie` 请求头 |
| 插件该把 Cookie 存在哪 | 自己调用 `host.secrets.set` 存到插件私有的加密存储里（按插件 ID 隔离） |

推荐写法：登录成功后立刻把 `cookies` 序列化存进 `host.secrets`，之后每次请求先取出、拼接请求头。

```js
// 1) 登录并持久化到插件私有加密存储
const r = await host.call('host.webview.login', {
  loginUrl: 'https://example.com/login',
  targetDomain: 'example.com',
  cookieName: 'session'
});
await host.call('host.secrets.set', {
  key: 'example_cookies',
  value: JSON.stringify(r.cookies)
});

// 2) 之后每次请求：取出 → 拼请求头 → 发请求
async function apiGet(path) {
  const { value } = await host.call('host.secrets.get', { key: 'example_cookies' });
  if (!value) throw new Error('未登录');
  const cookieHeader = Object.entries(JSON.parse(value))
    .map(([k, v]) => `${k}=${v}`).join('; ');
  return host.call('host.http.request', {
    url: 'https://example.com' + path,
    headers: { Cookie: cookieHeader }
  });
}

// 3) 服务端返回 401 / 403 时：删掉旧凭证并重新走第 1 步
await host.call('host.secrets.delete', { key: 'example_cookies' });
```

::: tip 与 `host.ui.openUrl` 的区别
`host.ui.openUrl` 只会用系统浏览器打开网址，拿不到任何 Cookie；需要在应用内登录并取凭证时用本方法。
:::

### 密钥存储 `host.secrets.*`（4）

插件私有的加密键值存储，按插件 ID 隔离。

| 方法 | 入参 | 返回 |
| --- | --- | --- |
| `host.secrets.get` | `key` | `{ value }`，不存在为空串 |
| `host.secrets.set` | `key`, `value` | `{ ok }` |
| `host.secrets.delete` | `key` | `{ ok }` |
| `host.secrets.list` | — | `{ keys: [...] }`，只返回键名 |

### 浮层 `host.overlay.*`（4，需声明并授权 `overlay`）

| 方法 | 入参 | 说明 |
| --- | --- | --- |
| `host.overlay.create` | `surface`（清单里的 surface id），可选位置 / 尺寸 | 显示一个已声明的浮层 |
| `host.overlay.update` | `overlayId`, 尺寸 / 位置 | 更新 |
| `host.overlay.close` | `overlayId` 或 `surface` | 关闭 |
| `host.overlay.postMessage` | `overlayId` 或 `surface`, `payload` | 发给浮层页面 |

浮层页面的消息会以 `overlay.message` handler 回到进程。

### 原生授权卡片 `host.permissions.*`（2）

| 方法 | 入参 | 返回 |
| --- | --- | --- |
| `host.permissions.request` | `title`（≤ 200）, `operation`（对象，≤ 8000 字符，`kind` 用于卡片标注）, `timeoutMs`（1 秒～10 分钟，默认 2 分钟） | `{ decision }`：`allow` / `deny` / `cancel`；超时 `reason: "timeout"` |
| `host.permissions.cancel` | `requestId` | 取消 |

卡片由 App 显示并标注来源插件，只对本次有效，不产生永久授权，也不能覆盖宿主工具的 DENY / PLAN；工作区切换、会话移除或插件停用时自动取消。

### MCP 与诊断（2）

| 方法 | 说明 |
| --- | --- |
| `host.mcp.status` | MCP server 连接状态 |
| （`host.tools.list` 已含） | — |

---

## 页面桥（91 个分支）

插件页面（槽位 `page`、`workspaceTools.pageFile`、`configPage`、overlay `page`）由宿主 WebView 加载，资源只经虚拟域提供：

- `https://appassets.androidplatform.net/plugin/` → 插件安装目录；
- `https://appassets.androidplatform.net/__aicode/` → 宿主 UI 资产；
- 不暴露本地文件系统。

页面 CSP：脚本只允许包内与内联；样式、图片、字体允许 https；`connect-src` 允许 http / https；**禁止 iframe、object、远程脚本**；页面资源不走浏览器缓存，插件更新后不会继续用旧内容。

### 引入与调用

```html
<script src="/__aicode/aicode.js"></script>
<script src="/__aicode/vue.global.prod.js"></script>
<script src="/__aicode/aicode-ui-vue.js"></script>
<link rel="stylesheet" href="/__aicode/ui.css">
```

宿主统一暴露 `window.aiverse`，并提供同对象别名 `window.aicode`（旧页面兼容）。所有方法返回 Promise；底层入口是 `window.aicode.call(method, params)`。失败时 reject 的 Error 带 `code`（与进程侧错误码一致）。

```js
const ctx = await window.aicode.context();
await window.aicode.toast('已同步');
const out = await window.aicode.bash('ls -1', { timeout: 10 });
await window.aicode.ui.openUrl('https://example.com');
window.aicode.events.on((event) => console.log(event.name, event.payload));
```

### 宿主 UI 资产

| 资源 | 用途 |
| --- | --- |
| `aicode.js` | 页面桥脚本 |
| `vue.global.prod.js` | 全局 Vue 构建 |
| `aicode-ui-vue.js` | 宿主 UI 组件库（先加载 Vue） |
| `ui.css` | 宿主 UI 样式 |
| `theme.css` | 虚拟路径 `/__aicode/theme.css`，由 App 按当前主题实时生成的 CSS 变量（见下节） |
| `eruda.min.js` | 页面内调试控制台 |
| `markdown/` | Markdown 渲染资源 |

### 页面样式与主题变量

页面加载 `ui.css` 后，用下面这套类名就能得到与 App 设置页一致的观感（尺寸对齐 Compose 组件，无需自己写缩进和方框大小）：

| 层级 | 类名 | 宿主给定的样式 |
| --- | --- | --- |
| 页面根 | `.aicode-page` | 纵向 flex，最小高度 100%，背景取页面底色；**本身没有内边距** |
| 顶栏 | `.aicode-page-header` / `.aicode-page-title` | 吸顶，高 64，标题 22（随字号缩放）单行省略 |
| 分组 | `.aicode-group` / `.aicode-group-header` | 纵向 flex，分组标题 13 |
| 卡片 | `.aicode-card` | 卡片底色，圆角 14，无边框，溢出裁切 |
| 列表行 | `.aicode-row` | 内边距 上下 11 / 左右 16；图标 16，标题 16，副标题 14，分隔线左右缩进 16 |
| Markdown | `.aicode-markdown` | 内边距 上下 12 / 左右 16，字号 14 × 缩放，行高 1.6；`pre` 内边距 10、圆角 8 |
| 表单 | `.aicode-field` / `.aicode-input` / `.aicode-textarea` | 描边输入框，触控目标最小 44 |

因为 `.aicode-page` 不带内边距，建议自己套一层容器决定页面缩进，官方示例统一用：

```css
main {
  display: flex;
  flex-direction: column;
  gap: 12px;            /* 分组之间的间隔 */
  max-width: 860px;     /* 平板 / 横屏时限制正文宽度并居中 */
  margin: 0 auto;
  padding: 12px 16px 36px;
}
```

颜色、间距、圆角、字体全部来自宿主在页面加载时注入的 `/__aicode/theme.css`（虚拟路径，由 App 按当前主题实时生成，不是包内文件）。它写入 `:root`，每个变量同时提供 `--aiverse-*` 与兼容旧页面的 `--aicode-*` 两个前缀，主题切换（明暗、主题色、字号缩放）时由 `aicode.js` 重新应用到根元素：

| 类别 | 变量 | 取值来源 |
| --- | --- | --- |
| 表面与文字 | `page-bg` `card-surface` `surface` `surface-variant` `on-surface` `on-surface-variant` `subtle-text` `subtle-border` | 当前配色方案 |
| 强调色 | `primary` `on-primary` `primary-container` `primary-soft`（12% 透明） `tertiary` `tertiary-soft` | 主题色 |
| 语义色 | `error` `success` `success-soft` `warning` `warning-soft` | 固定语义色 |
| 描边 | `outline` `outline-soft` `text-field-border` `text-field-focused-bg` `text-field-disabled-border` `text-field-disabled-text` | 主题 + 输入框状态 |
| 间距 | `space-xs` 4 / `space-sm` 8 / `space-md` 12 / `space-lg` 16 / `space-xl` 24 | 固定基准值 |
| 圆角 | `radius-xs` 4 / `radius-sm` 8 / `radius-md` 10 / `radius-md-large` 12 / `radius-lg` 14 / `radius-xl` 16 | 固定基准值 |
| 其它 | `font-scale`（跟随 App 字号缩放） `font-sans` `font-mono` `touch-target` 44 `switch-track` `switch-thumb` `dialog-surface` | — |

写样式时用 `var(--aiverse-space-md)`、`var(--aiverse-radius-lg)` 这类变量，而不是写死像素值，这样页面会随 App 的主题与密度一起变化；只有确实需要固定值的地方（如示例里的 `gap: 12px`）才直接写数字。

### 页面专属分支（7）

| 调用 | 说明 |
| --- | --- |
| `aicode.context()` | `{ pluginId, pageId, slot?, sessionId?, path?, isDirectory?, selection?, language?, lineStart?, lineEnd?, version, languageTag, theme, workspaceName, contextKey, visible, home, workspace, dataDir }` |
| `aicode.toast(message)` | 系统 Toast |
| `aicode.ui.close()` | 关闭当前页面 |
| `aicode.ui.onBack(handler)` | 注册返回键处理；后注册先执行，返回 `true` 表示已消费 |
| `aicode.ui.setOverlay(visible, rect)` | 页面内全屏弹层 |
| `aicode.invoke(handler, args)` | 调用同一插件进程的 handler（`ui.invoke`）；不支持跨插件 |
| `aicode.fs.watch(path, recursive, handler)` / `aicode.fs.unwatch(id)` | 订阅工作区内文件变更；页面关闭自动取消 |

### 与进程同名的 84 个能力

页面命名空间与进程方法一一对应，入参、返回值与限制相同，只是前缀换成 `aicode.`：

| 命名空间 | 方法 |
| --- | --- |
| `aicode.app` | `info()`、`isForeground()` |
| `aicode.fs` | `read`、`write`、`append`、`list`、`stat`、`mkdir`、`delete`、`rename`、`copy`、`readBinary`、`writeBinary` |
| `aicode.bash(command, options)` | 同 `host.bash` |
| `aicode.terminal` | `run`、`poll`、`write`、`stop`、`close`、`list` |
| `aicode.shizuku` | `exec(command, options)` |
| `aicode.ssh` | `list()`、`exec(options)` |
| `aicode.chat` | `listSessions`、`createSession`、`listMessages`、`sendMessage`、`setDraft`、`stop`、`openSession`、`getSession`、`renameSession`、`pinSession`、`deleteSession`、`getRunState`、`waitForRun`、`listApprovals`、`resolveToolApproval`、`resolveQuestion`、`resolvePlanApproval` |
| `aicode.model` | `listProviders`、`listModels`、`create`、`close`、`start`、`read`、`cancel`，另有页面专属便捷方法 `stream` |
| `aicode.providers` | `listModels`、`addModel`、`deleteModel`、`setModelContext`、`setApiKey` |
| `aicode.sessionSource` | `setMessages`、`pushEvent` |
| `aicode.tools` | `list`、`execute`、`pending`、`resolve` |
| `aicode.mcp` | `status()` |
| `aicode.http` | `request(options)` |
| `aicode.clipboard` | `read()`、`write(text)` |
| `aicode.share` | `text(text, options)`、`image(path, options)`、`file(path, options)` |
| `aicode.secrets` | `get`、`set`、`delete`、`list` |
| `aicode.permissions` | `request(options)`、`cancel(requestId)` |
| `aicode.overlay` | `create`、`update`、`close`、`postMessage`，另有浮层页面专属 `self()`、`moveBy(dx, dy)`、`resize(width, height, options)`、`setDragRegion(rect)`、`setVisibilityPolicy(policy)`、`onMessage(handler)` |
| `aicode.tip(options)` | 聊天内提示条 |
| `aicode.call` | `call('webview.login', options)`；SDK 没有 `aicode.webview` 封装，应用内登录只能走通用 `call` |
| `aicode.log` | `write(level, message, options)` |
| `aicode.ui` | `openUrl(url)` |
| `aicode.applyTheme(variables)` | 把宿主主题变量写到 `document.documentElement` |

页面**没有**端口映射（`host.ports.*` 仅进程侧）。

### 事件

进程用 SDK `emit(name, payload)`（即 `plugin.event` 通知）推送的事件，宿主转发给同插件已打开的页面：`aicode.events.on(handler)` 收到 `{ name, payload }`；宿主也会推送运行状态（`chat.run.started` / `chat.run.finished`）与页面生命周期（`ui.lifecycle`）事件。返回取消订阅函数。

---

## 槽位与入口渲染

`uiEntries[].slot` 只接受以下 13 个值：

| `slot` | 位置 | 接受的入口 | 每插件上限 |
| --- | --- | --- | --- |
| `settings.general` | 设置页「通用」分组末尾 | 只接受 `page` | 2 |
| `settings.ai` | 设置页「AI 配置」分组末尾 | 只接受 `page` | 2 |
| `settings.environment` | 设置页「运行环境」分组末尾 | 只接受 `page` | 2 |
| `settings.permissions` | 设置页「权限与后台」分组末尾 | 只接受 `page` | 2 |
| `settings.data` | 设置页「数据与诊断」分组末尾 | 只接受 `page` | 2 |
| `settings.help` | 设置页「帮助与关于」分组末尾 | 只接受 `page` | 2 |
| `drawer.footer` | 侧栏底部，浏览器与设置之上 | `page` 或 `handler` | 2 |
| `chat.header.menu` | 聊天顶栏「更多」菜单底部 | `page` 或 `handler` | 2 |
| `chat.welcome` | 聊天空态建议区 | `page` 或 `handler` | 2 |
| `chat.session.menu` | 会话长按菜单 | `page` 或 `handler` | 2 |
| `files.tree.menu` | 文件树文件 / 目录长按菜单 | 只接受 `handler` | 2 |
| `editor.selection.menu` | 代码编辑器选中文本后的浮动菜单 | 只接受 `handler` | 2 |
| `backup.data` | 备份页「选择导出数据」 | 只接受数据选项（仅 `id` / `title` / `icon`） | 1 |

12 个界面槽位已全部接入宿主 UI；入口只在插件启用时出现，排序由宿主决定。`files.tree.menu` 与 `editor.selection.menu` 的动作会带上下文：前者 `path` / `isDirectory`，后者 `selection` / `language` / `lineStart` / `lineEnd`。

`backup.data` 是数据槽：清单解析与安装校验都支持，但宿主目前没有可挂载的导出项，声明后不会显示在备份页。声明它还有两个前置条件：同时声明 `contributes.backup`，且 hooks 里有 `backup.export.before`。

---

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

---

## 委托工具执行

`agent.tool.before` 返回 `delegate: { handler: "tools.remote" }` 可把这次工具调用交给插件执行。before handler 只选择执行方，不应在这里执行；宿主收齐最终参数并重新完成权限与模式检查后，才以 `tool.invoke` 调用该 handler，受原工具相同的权限边界约束，不扩大 PLAN / DENY 的权限。首个合法委托固定归属其插件、版本与 handler，后续 hook 仍可改参数或拒绝，但不能抢占执行方。委托保留原工具卡片、进度与 started / finished 通知，不创建本地文件修改检查点。

执行 handler 收到的 `args`：

| `operation` | 字段 |
| --- | --- |
| `start` | `executionId`, `runId`, `callId`, `toolName`, `arguments`（最终参数） |
| `next` | `executionId`, `runId`, `callId`, `toolName` |
| `cancel` | 同 `next` |

响应必须回传相同 `executionId`，`type` 取：

```json
{ "executionId": "...", "type": "progress", "chunk": "读取中…" }
{ "executionId": "...", "type": "pending" }
{ "executionId": "...", "type": "completed", "data": { ... } }
{ "executionId": "...", "type": "error", "message": "..." }
```

约束：`next` 长轮询约 25 秒，单次 RPC 上限 35 秒；同一 `executionId` 不得重复启动或并发读取；单条进度 ≤ 64 Ki 字符；宿主总执行上限 30 分钟，异常或取消后最多等 2 秒发 `cancel`；完成后的执行标识在进程内保留 31 分钟用于拒绝重复启动。插件停用、更新、执行错误、超时或取消都不会回退到本地工具。

使用 SDK 的 `toolDelegate` 包装：异步生成器 `yield` 进度文本，`return` 最终 JSON，抛异常表示失败；需要取消的网络请求或子进程应监听 `signal`。

```ts
import { definePlugin, toolDelegate } from '@jieapi/plugin-sdk';

definePlugin({ handlers: {
  'hooks.route': (p) => p.toolName === 'readFile' ? { delegate: { handler: 'tools.remote' } } : {},
  'tools.remote': toolDelegate(async function* ({ arguments: args, signal }) {
    yield 'Reading remote file';
    const response = await fetch(String(args.path), { signal });
    if (!response.ok) throw new Error(`Read failed: ${response.status}`);
    return { content: await response.text() };
  })
} });
```

---

## 会话源协议

宿主以 `ui.invoke` 调用 `sessionSources[].handlers` 里声明的 handler 名，单次超时 60 秒（`refresh` 20 秒）。

### 宿主 → 插件

| handler | `args` | 插件应返回 |
| --- | --- | --- |
| `listSessions` | `sourceId`, `offset: 0`, `limit: 200` | `{ sessions: [{ sessionId, title, status?, running?, updatedAt?, hostName?, workspaceTitle?, group?, capabilities?, providerId?, model?, executionMode? }], errors?: [{ message }] }` |
| `readSession` | `sourceId`, `sessionId`, `cursor?`, `maxMessages`（1–100） | `{ sessionId, title?, status?, hasMore?, messages: [{ id, role?, createdAt?, status?, blocks: [...] }] }` |
| `sendMessage` | `sourceId`, `sessionId`, `message`（≤ 32000）, `operationId`（幂等键） | 任意 JSON，表示已接受 |
| `interruptSession` | `sourceId`, `sessionId` | 任意 JSON |
| `createSession` | 由插件自定义 | 任意 JSON |
| `refresh` | `sourceId` | 立即返回，随后用 `host.sessionSource.setSessions` 异步推送 |
| `sessionSource.follow` | `sessionId` | 开始实时跟随时调用；插件随后用 `pushEvent` 推增量 |
| `sessionSource.unfollow` | `sessionId` | 离开会话时调用 |

`sessionSource.follow` / `unfollow` 不在清单里声明，宿主直接按这两个名字调用进程 handler；未实现时静忽略并退化为轮询。

消息块 `blocks[].type`：`text`（`text`）、`reasoning`（`text`）、`tool`（`name`, `callId`, `status`, `input`, `output`）、`attachment`（`kind`, `name`, `mimeType`, `path`）、`notice`（`text`）；未知类型按 `text` 处理。

### 插件 → 宿主（`host.sessionSource.*`）

| 方法 | 入参 |
| --- | --- |
| `setSessions` | `sourceId`, `sessions`（≤ 1000，字段同上） |
| `setLoading` | `sourceId`, `loading` |
| `setError` | `sourceId`, `error`（字符串或对象，≤ 1000） |
| `setThinking` | `sourceId`, `sessionId`, `visible`, `text?`（≤ 200） |
| `setMessages` | `sourceId`, `sessionId`, `page: { messages: [...], hasMore? }`, `revision?` |
| `pushEvent` | `sourceId`, `sessionId`, `type`: `message` \| `turn-end` \| `tool-start` \| `tool-output` \| `tool-end`（`tool-*` 须带 `callId`） |

---

## 打包、安装、侧载与依赖

### 打包

```bash
cd demo-kit
zip -r ../demo-kit-1.0.0.zip .          # 注意末尾的 .
python3 -c "import shutil; shutil.make_archive('../demo-kit-1.0.0', 'zip', '.')"
```

压缩包根目录必须直接有 `plugin.json`；若打开后看到的是 `demo-kit/plugin.json`，说明多嵌套一层。建议排除 `node_modules`、`.git`、`.venv`、构建缓存与本地测试数据。

### 安装

「设置 → 插件 → 右上角 +」导入 `.zip`：解压校验 → 安装预览（列出全部贡献与授权项）→ 确认 → 写入 `plugins/<id>/`。同一 `id` 的新版本覆盖安装；停用只关闭能力、不删数据；卸载删除插件目录与 `plugins/data/<id>/`（即 `data://`）。

### 开发者侧载

1. 「设置 → 插件 → 右上角设置」开启「开发者侧载」；
2. 把项目目录放进容器的 `~/.aiverse/plugin-dev/<项目目录>/`（宿主侧为 `filesDir/aiverse/plugin-dev/`，始终在本机），每个目录须含 `plugin.json`。本地模式下可以直接让 AI 在这个目录里创建项目；
3. 回到插件页「开发中」标签，点「安装」或「重载」；保存文件自动重载，下拉可重新扫描。

侧载打包会跳过 `.git`、`node_modules`、`.venv`、`__pycache__`、`.idea`，只接受普通文件；打包上限 2000 个文件、64 MiB，但安装时仍受上面的安装限制约束。侧载不参与在线更新。远程 SSH 模式下该目录位于远端服务器。

### 准备依赖

声明了 `runtime.dependencies` 时，插件详情出现「准备依赖」。宿主在本地容器、插件安装目录里执行固定命令（不接受插件传入）：

| tool | 命令 |
| --- | --- |
| `npm` | 有 `package-lock.json` 则 `npm ci`，否则 `npm install --no-audit --no-fund` |
| `pip` | `python3 -m venv .venv && .venv/bin/pip install --disable-pip-version-check -r <file>` |

依赖文件变化（按摘要判断）后需重新准备；容器缺少 node / npm 或 python3 / venv 时会提示去终端「环境安装」。`node_modules` 与 `.venv` 留在插件目录内，进程可直接引用。

---

## 商店、索引与更新

### 索引来源

商店索引地址可在插件设置里添加（支持多个来源），默认指向 `https://raw.githubusercontent.com/yhdmgf/aiverserules/main/index.json`。索引直连拉取，不套镜像；`index.json` ≤ 2 MiB，`schema_version` 必须为 1，条目 ≤ 5000，`id` 全表唯一且符合插件 ID 规则。

| 条目字段 | 约束 |
| --- | --- |
| `id` | 合法插件 ID |
| `name` / `description` | 本地化文本，≤ 120 / 2000 |
| `author` | 正则 `^[\p{L}][\p{L}\p{N}_-]{0,31}$`，允许中文；**必须等于 `id` 第一段** |
| `repository` | `https` 且主机为 `github.com` |
| `version` | 合法语义化版本，不带 `v` 前缀 |
| `min_app_version` | 合法语义化版本；高于当前 App 版本时商店标记为「不兼容」、不可安装 |
| `logo` / `homepage` | 必须 `https` |
| `icon` | 可选，内置图标名 |
| `license` | 可选 |
| `tags` | ≤ 4 个且不重复，取值 `provider` / `tool` / `skill` / `agent` / `mcp` / `ui` / `integration` / `other` |
| `package_url` | 可选，插件包直链 |

「官方」标记按 `author` 是否在官方白名单判定，不是 tag。

### 下载与安装

有条目 `package_url` 时直接下载；否则依次尝试两层：先通过 GitHub Releases API 在该插件仓库的 release asset 里找 `{id}_{version}.zip`（兼容 AiCode 插件生态的发布方式，tag 格式不限），找不到再通过 GitHub Contents API 在 **main 分支 `packages/` 目录**找同名文件（条目无 `version` 时取 `{id}_*.zip` 中最高版本）。包下载按插件商店设置的镜像前缀加速，默认 CDN 节点，失败依次回退备用节点与直连；镜像地址留空则直连，压缩包 ≤ 16 MiB。安装前校验清单 `publisher` 必须等于条目 `author`，清单 `repository` 必须与条目一致，否则拒绝。

### 上传到商店

App 商店页的上传按钮：选择 `.zip` → 首次上传时弹窗填写「作者名」（必填，之后固定复用）→ 以 `multipart/form-data`（`file` + `uploader`）匿名 POST 到 `https://api.aivapp.cn/upload` 进入待审。后续流程在商店服务端完成：人工审核 → 写入仓库 `packages/{id}_{version}.zip` 与 `index.json`（main 分支）。文件名中的 `id` 第一段须为作者名、不能以 `aiverse` 开头。

### 更新

App 启动后静默检查所有已安装插件（逐来源，单个来源失败只跳过）；检测到可升级版本时聊天页底部出现「检测到 N 个插件可更新」提示条；插件管理页「已安装」标签提供「全部更新」，串行完成下载 → 预览 → 校验 → 安装，单个失败不阻断其余。在线更新依赖 `version` 变化，发布新版本务必递增。商店列表变更后需下拉刷新。

---

## 构建工具链与 SDK

### 仓库内的工具

```bash
cd plugins
npm install
node build.mjs                      # 构建全部示例：runtime → dist/main.js，src/pages/*.vue → pages/*.html
node build.mjs --plugin capability-demo
node build.mjs --watch
npm run typecheck:plugins
npm run check:host-methods          # 宿主 host.* ↔ SDK HostMethodMap
npm run check:page-bridge           # 页面桥分支 ↔ 页面 SDK 类型
npm run check:manifests             # 示例清单 ↔ schema
```

`plugins/template/` 是最小 TypeScript 模板（一个 echo 工具 + 一个配置页），`plugins/schema/plugin.schema.json` 供编辑器校验 `plugin.json`。

### SDK `@jieapi/plugin-sdk`

```ts
import { definePlugin, hostCall, emit, log, permissions, sessionSource, toolDelegate } from '@jieapi/plugin-sdk';

definePlugin({
  handlers: {
    'tools.echo': async (args) => ({ message: String(args.text) }),
    'hooks.runFinished': async (payload) => { log(`run ${payload.status}`); },
    'actions.sync': async () => { const r = await hostCall('host.fs.read', { path: 'data://notes.md' }); return { message: 'ok' }; }
  }
});
```

| 导出 | 作用 |
| --- | --- |
| `definePlugin({ handlers })` | 启动 stdin 消息循环，按 `params.handler` 路由 `tool.invoke` / `hook.invoke` / `ui.invoke`；每进程只能调用一次 |
| `hostCall(method, params)` | 调用宿主方法，入参与返回值按 `HostMethodMap` 自动推导 |
| `emit(name, payload)` | 向同插件已打开页面推送事件（`plugin.event`） |
| `log(message)` | 写 stderr，宿主转入应用日志 |
| `permissions.request(options)` / `cancel(requestId)` | 原生授权卡片 |
| `sessionSource.setMessages(options)` / `pushEvent(options)` | 会话源推送 |
| `toolDelegate(generator)` | 包装委托执行 handler |

SDK 只做进程侧；页面侧类型通过 `@jieapi/plugin-sdk/page` 与 `@jieapi/plugin-sdk/page/vue` 引入。

---

## 示例插件

| 目录 | 贡献 | 演示内容 |
| --- | --- | --- |
| `community.demo-kit` | skills, agents, hooks, tools, workspaceTools | 最小声明式套件 + 项目快照页 |
| `capability-demo` | tools, uiEntries, shizuku, configPage | 工具 schema、设置页、Shizuku |
| `ui-gallery` | uiEntries, configPage | 宿主 UI 组件库用法 |
| `dev-tools` | workspaceTools | 项目工具抽屉：构建 APK、清缓存 |
| `memory-manager` | uiEntries | 设置页里的记忆管理面板 |
| `chat-bridge` | uiEntries, hooks | 页面与进程互发事件 |
| `background-approval` | overlay, hooks | 浮层 + 代审核 |
| `backup-helper` | backup, hooks, uiEntries | 备份事件与 `backup.data` |
| `provider-demo` | providers, hooks, tools, configPage | 常驻进程启动本地 OpenAI 兼容服务 |
| `external-api` | tools, configPage | 调用外部 API 的工具 |
| `ssh-manager` | hooks, uiEntries, tools | `app.started` 连接服务器并暴露工具 |
| `team-chat` | modelAccess, uiEntries | 用使用者供应商做群聊 |

### 线上插件仓库：让 AI 照着现成压缩包写

上面的示例源码在 AiVerse 仓库的 `plugins/samples/`，而**插件商店实际分发的压缩包**在另一个仓库 [yhdmgf/aiverseRules](https://github.com/yhdmgf/aiverserules)：

| 内容 | 地址 |
| --- | --- |
| 商店索引（JSON，含每个插件的 `id` / `version` / `package_url`） | `https://raw.githubusercontent.com/yhdmgf/aiverserules/main/index.json`（国内可在插件商店的镜像设置里配置 CDN 前缀） |
| 已打包的插件压缩包 | 仓库 `packages/` 目录，如 `aiverse.dev-tools_1.1.1.zip` |
| 插件图标 | 仓库 `icons/` 目录 |

压缩包就是最终安装到手机里的形态（根目录含 `plugin.json`），结构比源码仓库更直接，适合让 AI「解压一个、照着改」。在本地容器的终端里，或在对话里直接让 AI 执行：

```bash
# 1. 取索引，挑一个和目标功能接近的插件
curl -L https://cdn.gh-proxy.org/https://raw.githubusercontent.com/yhdmgf/aiverserules/main/index.json

# 2. 下载并解压到开发目录（以 dev-tools 为例），目录名随意
mkdir -p ~/.aiverse/plugin-dev/my-plugin && cd ~/.aiverse/plugin-dev/my-plugin
curl -L -o pkg.zip https://cdn.gh-proxy.org/https://raw.githubusercontent.com/yhdmgf/aiverserules/main/packages/aiverse.dev-tools_1.1.1.zip
unzip -o pkg.zip && rm pkg.zip

# 3. 改 plugin.json 里的 id / name / version（id 必须与原插件不同），再按需改 main.js 与页面
```

保存后到「设置 → 插件 → 开发中」点「重载」即可看到效果（见[开发者侧载](#开发者侧载)）。注意：压缩包里的运行时是构建产物（`main.js` 由 TypeScript / Vue 编译而来），直接改它可行；要从源码改请用 `plugins/template/` 模板配合 `node build.mjs` 重新构建。

想批量参考，也可以直接克隆整个仓库：`git clone https://github.com/yhdmgf/aiverserules`。

---

## 排错对照表

| 现象 | 常见原因 |
| --- | --- |
| 压缩包根目录里没有 `plugin.json` | 打包多嵌套了一层目录 |
| `UNSUPPORTED_FIELD` / `UNSUPPORTED_CONTRIBUTION` | 清单里有不存在的键；宿主不忽略未知字段 |
| `FIELD_MISSING: runtime` | 有 tools / hooks / sessionSources，或 uiEntries 带 handler，却没声明 `runtime` |
| `FIELD_INVALID: contributes` | 写了 `contributes` 但 16 项全空 |
| `FIELD_INVALID: *.mode` | hook 的 `mode` 与事件模式不一致 |
| `FIELD_MISSING: contributes.backup` | 声明了 `backup.*` 事件或 `backup.data` 槽位却没声明 `backup` |
| `FIELD_MISSING: contributes.hooks` | 声明了 `backup.data` 却没有 `backup.export.before` hook |
| `FIELD_INVALID: uiEntries[i]` | `page` 与 `handler` 不是恰好一个；`settings.*` 写了 handler；动作槽写了 page；`backup.data` 带了 page / handler / confirm |
| `FIELD_INVALID: uiEntries[i].slot` | 同一槽位超过 2 条（`backup.data` 超过 1 条） |
| `API_INCOMPATIBLE` | `pluginApi` 范围不包含 `1.0.0` |
| `FILE_MISSING` | 清单引用的文件不存在或不在包内，注意大小写 |
| `CONTENT_INVALID` | 技能 / 子代理正文为空；子代理声明了 `provider` / `model`；schema 根不是 `type: object`；MCP 文件无 server；文件超过类型上限 |
| `PLUGIN_RUNTIME_UNAVAILABLE` | 容器未安装 / 未初始化，先用「终端」初始化 |
| `METHOD_UNKNOWN` | 调用了不存在的 `host.*`；用 `npm run check:host-methods` 对账 |
| `MODEL_ACCESS_NOT_DECLARED` / `SHIZUKU_NOT_DECLARED` / `SSH_NOT_DECLARED` / `OVERLAY_NOT_DECLARED` | 未声明对应授权型贡献 |
| `SHIZUKU_NOT_READY` / `SHIZUKU_NOT_AUTHORIZED` / `SSH_NOT_AUTHORIZED` / `OVERLAY_DENIED` / `OVERLAY_SYSTEM_PERMISSION_MISSING` | 使用者未在插件详情开启授权，或系统条件不满足（Shizuku 未运行、App 无悬浮窗权限） |
| `TOO_LARGE` / `PATH_DENIED` / `PATH_INVALID` | 文件超过读写上限、试图修改根目录、路径含非法段 |
| `TOOL_NOT_ALLOWED` | 经 `tools.execute` 调用了 `plugin__` 工具或需要会话的工具 |
| `REPOSITORY_MISMATCH` / publisher 校验失败 | 商店条目与包内清单的 `repository` / `author` 不一致 |

日志：进程启动、调用失败、hook 超时与熔断、浮层创建失败都写入应用日志，「设置 → 日志」搜索插件 ID 或 `Plugin`。handler 返回 `logs` 可主动写日志。修改 `plugin.json` 后需重载或重新导入，宿主不监听已安装插件的清单变化。
