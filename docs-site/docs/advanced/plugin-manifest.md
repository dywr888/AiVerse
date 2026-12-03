# 清单字段与贡献类型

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
