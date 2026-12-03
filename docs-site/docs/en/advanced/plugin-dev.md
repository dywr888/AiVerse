# Plugin Development Guide

This document is derived from the current AiVerse source (`feature/plugins/`) and describes the **`plugin.json` manifest + JSON-RPC process protocol + page bridge** plugin system. Every number, field name, limit and behaviour below comes from the host implementation. The host validates the manifest against a whitelist: one misspelled field rejects the whole package, so check each item carefully.

::: tip Conventions
Code and identifiers are in English. "Host" means the AiVerse app itself; "process" means the Node / Python child process started by the plugin's `runtime`; "page" means an HTML file inside the plugin package, loaded by the host WebView.
:::

## Contents

**Getting started & delivery**

- [Overview: the numbers](#overview-the-numbers)
- [Package layout and install limits](#package-layout-and-install-limits)
- [Packaging, install, sideloading and dependencies](#packaging-install-sideloading-and-dependencies)
- [Store, index and updates](#store-index-and-updates)
- [Build toolchain and SDK](#build-toolchain-and-sdk)
- [Sample plugins](#sample-plugins)
- [Troubleshooting](#troubleshooting)

**Manifest & declarations**

- [plugin.json fields](#plugin-json-fields)
- [Contribution types](#contribution-types)
- [The nine array contributions](#the-nine-array-contributions)
- [The five authorization declarations](#the-five-authorization-declarations)
- [styleTokens and configPage](#styletokens-and-configpage)

**Runtime & interfaces**

- [runtime: the process protocol](#runtime-the-process-protocol)
- [Process-side host.\* methods (87)](#process-side-host-methods-87)
- [Page bridge (91 branches)](#page-bridge-91-branches)
- [Slots and entry rendering](#slots-and-entry-rendering)
- [hooks: 18 events](#hooks-18-events)
- [Delegated tool execution](#delegated-tool-execution)
- [Session source protocol](#session-source-protocol)

---

## Overview: the numbers

| Item | Count | Notes |
| --- | --- | --- |
| Keys allowed at the top level of `plugin.json` | 15 | Includes optional `$schema`, `configPage`, `styleTokens`, `icon` |
| Keys allowed in `contributes` | 16 | 9 arrays + 5 authorization objects + `styleTokens` + `configPage` |
| Host slots (`slot`) | 13 | 12 UI slots + 1 data slot |
| Hook events | 18 | 14 observe, 3 transform, 1 review |
| Process-side `host.*` methods | 87 | Issued by the plugin process over stdout |
| Page bridge branches | 91 | 84 capabilities shared with the process side + 7 page-only |
| Style token fields | 20 | 6 radius, 5 opacity, 1 size, 1 shadow, 7 colors |
| Bundled sample plugins | 13 | `plugins/samples/` |

A plugin's lifecycle:

```text
plugin.zip
  → extract and validate (size / paths / duplicate entries)
  → parse plugin.json (whitelisted fields, formats, referenced paths)
  → read referenced files (HTML / Markdown / JSON existence and size)
  → install preview → user confirms → written to plugins/<id>/
  → once enabled, each contribution type takes effect separately:
      tools / hooks / sessionSources / action entries → process started on demand (JSON-RPC over stdio)
      page entries → host WebView loads the HTML, calls the host through the page bridge
      skills / agents / mcp / providers / styleTokens → purely declarative, registered directly
```

---

## Package layout and install limits

A plugin is a directory with `plugin.json` at its root:

```text
demo-kit/
├── plugin.json          # the only entry declaration
├── dist/main.js         # runtime entry (needed for tools / hooks / sessionSources / action entries)
├── schemas/echo.input.json
├── pages/panel.html     # page entry
├── skills/hello/SKILL.md
├── agents/reviewer.md
└── mcp/context.json
```

The directory name is free, but the **install directory is named after the manifest `id`**, and all referenced paths are relative to the package root.

### Path constraints

Every value in the manifest that points at a file inside the package (`runtime.entry`, `dependencies.file`, `inputSchema`, `file`, `page`, `pageFile`, image paths in `icon`, `configPage`, overlay `page`) must:

- be non-empty, ≤ 200 characters, and at most 8 levels deep when split on `/`;
- not start with `/` and contain no `\` or control characters;
- have no empty segment and no `.` or `..` segment.

Extensions are also fixed per type: pages `.html` / `.htm`, skills and agents `.md`, tool schemas and MCP `.json`, JavaScript entries `.js` / `.mjs` / `.cjs`, Python entries `.py`, npm dependency files `.json`, pip dependency files `.txt`. At install time the host also checks that the file exists and lies inside the package.

### Archive limits

Each item is checked during install; exceeding any one rejects the whole package:

| Item | Limit |
| --- | --- |
| Archive | 16 MiB |
| Entries | 512 |
| Single entry | 4 MiB |
| Total extracted size | 32 MiB |
| Entry names | No duplicates (case-insensitive); no escaping paths |

Symbolic links and permission bits in the ZIP are ignored; every entry is written as a plain file. Per-content-type limits:

| Content | Limit |
| --- | --- |
| `plugin.json` | 256 KiB |
| Runtime entry | 512 KiB |
| Page HTML (including overlay pages) | 512 KiB |
| Skill / agent Markdown | 512 KiB |
| Tool JSON Schema | 256 KiB |
| MCP config | 256 KiB |
| Manifest icon bitmap | 256 KiB |

---

## plugin.json fields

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

**Exactly these 15 keys** are allowed at the top level; anything else is rejected with `UNSUPPORTED_FIELD`:

| Field | Required | Notes |
| --- | --- | --- |
| `$schema` | no | Editor hint only; the host ignores its content |
| `manifestVersion` | yes | Integer `1`; any other value is rejected |
| `id` | yes | `publisher.name`, regex below |
| `name` | yes | Localized text, ≤ 80 characters, no newlines |
| `version` | yes | Strict semver; build metadata is dropped |
| `publisher` | yes | Must equal the first segment of `id` |
| `repository` | yes | `https://`, must have a host and a non-empty path, no credentials / query / fragment, ≤ 300 |
| `description` | yes | Localized text, ≤ 600 characters, newlines allowed |
| `license` | yes | ≤ 100 characters |
| `icon` | no | Built-in icon name, or an in-package `.png` / `.webp` path |
| `engines` | yes | Must be `{ "pluginApi": "range" }` |
| `runtime` | conditional | Required when `tools` / `hooks` / `sessionSources` are non-empty, or any `uiEntries` item has a `handler` |
| `contributes` | no | The contribution set; **may be omitted entirely** (e.g. a pure-appearance plugin that only uses top-level `styleTokens`) |
| `configPage` | no | Config page HTML path; may also be written as `contributes.configPage` |
| `styleTokens` | no | Style tokens; may also be written as `contributes.styleTokens` (when both exist, `contributes` wins) |

### id and publisher

- `id` regex: `^[\p{L}][\p{L}\p{N}_-]{0,31}\.[\p{L}][\p{L}\p{N}_-]{0,31}$`, each segment ≤ 32 characters, Unicode letters allowed;
- `publisher` regex: `^[a-z][a-z0-9-]{0,31}$`, lowercase ASCII only, and must equal the first segment of `id`;
- Consequently the first segment of `id` is still restricted by `publisher` to lowercase ASCII such as `yhdmgf`; the second segment (plugin name) may use Chinese;
- `id` is also the install directory name. On the store side the first segment must be the author name; `aiverse.*` is reserved for official plugins.

### Localized text

`name`, `description`, the `title` / `description` of each contribution and `providers[].name` all accept two forms:

```json
{ "name": "演示套件" }
```

```json
{ "name": { "default": "Demo Kit", "zh-CN": "演示套件", "en": "Demo Kit" } }
```

Object form: 1–16 keys; keys are `default` or a language tag (regex `^[a-z]{2,3}(-[a-z0-9]{2,8})*$`; `zh_CN` and `zh-cn` normalize to `zh-cn`); values are non-empty and within the length limit; duplicate keys after normalization are invalid. `default` is **not** mandatory.

Lookup order: full tag (`zh-CN`) → language part (`zh`) → `default` → `en` → first entry.

### version and engines.pluginApi

- `version` must be `major.minor.patch`, optionally with `-prerelease` and `+build` (the latter is dropped when parsed); no leading zeros.
- `pluginApi` is one or more whitespace-separated comparators; all must match: `^1.0.0`, `~1.0.0`, `>=1.0.0`, `>1.0.0`, `<=2.0.0`, `<2.0.0`, `=1.0.0`, or a bare `1.0.0` (exact). `1.x`, `*`, `||` and hyphen ranges are not supported. The host's plugin API is `1.0.0`; a range that does not include it is rejected with `API_INCOMPATIBLE`.

### Icon

If `icon` ends with `.png` / `.webp` it is treated as an in-package bitmap (must satisfy the path constraints, exist, and be ≤ 256 KiB); otherwise it must be a built-in icon name matching `^[a-z][a-z0-9-]{0,31}$`. `.svg` / `.jpg` are rejected outright rather than treated as names. If omitted, the host default icon is used.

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

| Field | Required | Notes |
| --- | --- | --- |
| `type` | yes | `javascript` (default `node <entry>`) or `python` (default `python3 <entry>`) |
| `entry` | yes | In-package entry; extension must match `type` |
| `command` | no | Overrides the launch command: 1–16 parts, each non-empty, ≤ 200 characters, not starting with `/`, no `..`; passed to `execve` directly, no shell |
| `dependencies` | no | `tool` is `npm` (`file` must be `.json`) or `pip` (`file` must be `.txt`) |
| `resident` | no | When `true` the process is exempt from idle recycling; it is still closed on disable, uninstall, version replacement or app exit |

Only these 5 keys are allowed inside `runtime`. `runtime` is mandatory when: `contributes.tools` is non-empty, `contributes.hooks` is non-empty, `contributes.sessionSources` is non-empty, or any `uiEntries` item has a `handler`.

---

## Contribution types

`contributes` is an object whose allowed keys are **exactly these 16**; any other key is rejected with `UNSUPPORTED_CONTRIBUTION`. Writing `contributes` with all 16 items empty is also invalid.

| Key | Shape | Purpose | Needs runtime |
| --- | --- | --- | --- |
| `tools` | array ≤ 64 | AI-callable tools | yes |
| `skills` | array ≤ 64 | Skill Markdown | no |
| `agents` | array ≤ 64 | Sub-agent definitions | no |
| `workspaceTools` | array ≤ 64 | Page entries in the project tools drawer | no |
| `uiEntries` | array ≤ 64 | Entries mounted into 13 host slots | only entries with a `handler` |
| `hooks` | array ≤ 64 | Lifecycle hooks | yes |
| `mcp` | array ≤ 64 | MCP server config files | no |
| `providers` | array ≤ 64 | OpenAI-compatible providers | no (usually set resident anyway) |
| `sessionSources` | array ≤ 64 | External session sources | yes |
| `shizuku` | object | Declares Shizuku use for system commands | no |
| `ssh` | object | Declares SSH bridge use | no |
| `backup` | object | Declares receiving backup / restore events | no |
| `modelAccess` | object | Declares calling the user's configured providers | no |
| `overlay` | object | Declares system overlays | no |
| `styleTokens` | object | Purely decorative host appearance | no |
| `configPage` | string | Config page inside the plugin detail | no |

Every `id` inside an array is a local ID: regex `^[A-Za-z][A-Za-z0-9_-]{0,63}$`, unique within its array (`DUPLICATE_ID`).

---

## The nine array contributions

### 1. tools — AI-callable tools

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

| Field | Required | Notes |
| --- | --- | --- |
| `id` | yes | Local ID |
| `title` | yes | Localized, ≤ 80 |
| `description` | no | Localized, ≤ 600; empty string when omitted (the model uses it to decide when to call) |
| `inputSchema` | yes | In-package `.json`, ≤ 256 KiB, root must be `{"type": "object"}` |
| `handler` | yes | Key in the process handlers table |

Effect: registered as an AI tool exposed to the model as `plugin__<pluginId>__<toolId>` (e.g. `plugin__community.demo-kit__echo`). The process starts on first call; the host invokes `handler` with `tool.invoke`, where `args` is exactly what the model produced, with a default 120-second timeout per call. Whatever JSON the handler returns becomes the tool result; a thrown error is a tool failure. Plugin tools are treated as external tools: they require user confirmation by default, are blocked by the permission policy in PLAN mode, and cannot be invoked through `host.tools.execute`.

### 2. skills

```json
{ "skills": [{ "id": "hello", "file": "skills/hello/SKILL.md" }] }
```

`file` is an in-package `.md` (≤ 512 KiB) parsed by the host skill parser; the body must not be empty. Once enabled the skill is named `<pluginId>:<localId>`; its `description` is flattened to one line in the skill list injected into the system prompt; **no resource directory is attached** (`dirPath` is cleared), so files referenced by the skill are not exposed to the model.

### 3. agents

```json
{ "agents": [{ "id": "reviewer", "file": "agents/reviewer.md" }] }
```

`file` must parse with the sub-agent parser and **must not declare `provider` or `model`** (always inherits the parent session); `description` is flattened to one line as well. Name: `<pluginId>:<localId>`.

### 4. workspaceTools — project tool pages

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

| Field | Required | Notes |
| --- | --- | --- |
| `id` / `title` | yes | Local ID; localized ≤ 80 |
| `description` | no | Localized ≤ 600, empty by default |
| `icon` | no | Any short label, ≤ 32, default `play` |
| `category` | no | ≤ 32, default `通用` |
| `pageFile` | yes | In-package `.html` / `.htm`, ≤ 512 KiB |

Effect: appears in the project tools drawer on the right, grouped by `category`; tapping opens the page in a WebView, which can use the page bridge. Key: `<pluginId>:<localId>`.

### 5. uiEntries — slot entries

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

| Field | Required | Notes |
| --- | --- | --- |
| `id` | yes | Local ID, unique within the plugin |
| `title` | yes | Localized ≤ 80 |
| `slot` | yes | One of the 13 slots (see [Slots and entry rendering](#slots-and-entry-rendering)) |
| `page` | exactly one | In-package `.html` / `.htm` |
| `handler` | exactly one | Process handler name; needs `runtime` |
| `confirm` | no | Only with `handler`; shows a confirmation dialog before running |
| `icon` | no | ≤ 32, default `book` |

Rules: exactly one of `page` / `handler`; **at most 2 entries per slot**, array length ≤ 64. Action entries are invoked with `ui.invoke`; `args` always contains `entryId` and `slot`, plus whichever of `sessionId`, `path`, `isDirectory`, `selection`, `language`, `lineStart`, `lineEnd` exist in the current context. Returning `{ "message": "..." }` shows that text in the host.

### 6. hooks — lifecycle hooks

```json
{
  "hooks": [
    { "id": "run-log", "event": "agent.run.finished", "handler": "hooks.runFinished" },
    { "id": "guard-bash", "event": "agent.tool.before", "handler": "hooks.guardBash", "mode": "transform" },
    { "id": "review", "event": "agent.permission.review", "handler": "hooks.review", "mode": "review" }
  ]
}
```

| Field | Required | Notes |
| --- | --- | --- |
| `id` | yes | Local ID |
| `event` | yes | One of the 18 events |
| `handler` | yes | Process handler name |
| `mode` | no | `observe` (default), `transform`, `review`; **must exactly match the event's mode** |

Payloads, return values and timeouts: [hooks: 18 events](#hooks-18-events). `backup.*` events also require `contributes.backup`.

### 7. mcp — MCP servers

```json
{ "mcp": [{ "id": "project-context", "file": "mcp/project-context.json" }] }
```

`file` is an in-package `.json` (≤ 256 KiB) with the shape `{"mcpServers": {...}}`; if no server can be parsed the file is invalid. Each server name is rewritten to `plugin__<pluginId>__<localId>__<original>` (characters outside letters, digits, `_`, `-` become `_`) so it cannot override the user's global MCP config.

### 8. providers — OpenAI-compatible providers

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

| Field | Required | Notes |
| --- | --- | --- |
| `id` | yes | Local ID |
| `name` | yes | Localized ≤ 80 |
| `description` | no | Localized ≤ 600 |
| `format` | yes | Only `openai` |
| `baseUrl` | yes | Absolute `http` / `https`, no credentials / query / fragment, ≤ 2048; trailing `/` is stripped |

Effect: once enabled, a provider entry with id `plugin:<pluginId>:<providerId>` is registered and marked as a plugin; disabling or uninstalling removes it. The host reuses its existing OpenAI adapter and adds no other protocol. The plugin usually runs the compatible service itself and should set `runtime.resident` to `true`. The process can maintain that provider's model list, context window and single key through `host.providers.*`.

### 9. sessionSources — external session sources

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

| Field | Required | Notes |
| --- | --- | --- |
| `id` | yes | Local ID |
| `title` | yes | Localized ≤ 80 |
| `handlers.listSessions` / `readSession` | yes | Process handler names |
| `handlers.sendMessage` / `interruptSession` / `createSession` / `refresh` | no | The corresponding action is unavailable when omitted |

Effect: a group for this source appears in the sidebar; the host calls the handlers above via `ui.invoke` to fetch sessions and messages and never writes external messages into the local database. Protocol: [Session source protocol](#session-source-protocol).

---

## The five authorization declarations

`shizuku`, `ssh`, `backup`, `modelAccess` are all `{ "purpose": "..." }` (1–200 characters); `overlay` adds a `surfaces` array. They only appear in the install preview and the authorization UI of the plugin detail; by themselves they grant nothing.

| Declaration | Unlocks | How it is granted |
| --- | --- | --- |
| `shizuku` | Process `host.shizuku.exec`, page `aicode.shizuku.exec` | User toggles it in the plugin detail; the system Shizuku service must also be ready |
| `ssh` | Process `host.ssh.list` / `host.ssh.exec`, page `aicode.ssh.*` | User toggles it; commands run only on servers the **user has already configured** |
| `backup` | `backup.export.before` / `backup.import.finished` events; the `backup.data` slot | User toggles it |
| `modelAccess` | Process `host.model.*`, page `aicode.model.*` | **No separate grant**; declaring is enough. Calling without it returns `MODEL_ACCESS_NOT_DECLARED` |
| `overlay` | Host-managed system overlays | User toggles it, and the app needs the "display over other apps" permission |

```json
{
  "shizuku": { "purpose": "Toggle DND and read system settings" },
  "ssh": { "purpose": "Run deploy commands on servers the user configured" },
  "backup": { "purpose": "Export extra data with each backup" },
  "modelAccess": { "purpose": "Rotate models in a team chat" },
  "overlay": {
    "purpose": "Floating widget and status HUD",
    "surfaces": [
      { "id": "pet", "page": "pages/pet.html", "width": 240, "height": 320, "draggable": true, "snap": "x" }
    ]
  }
}
```

### overlay surfaces

| Field | Required | Notes |
| --- | --- | --- |
| `id` | yes | Local ID, unique within the plugin |
| `page` | yes | In-package `.html` / `.htm`, ≤ 512 KiB |
| `width` | no | Default 240, range 48–720 (dp) |
| `height` | no | Default 320, range 48–1200 (dp) |
| `draggable` | no | Default `true` |
| `snap` | no | `none` (default), `x`, `y`, `both` |

`surfaces`: at least 1, at most 3. The declaration only defines the default appearance; an overlay is actually shown when the process calls `host.overlay.create` (or a page calls `aicode.overlay.create`). Overlay pages send to the process with `aicode.overlay.postMessage` (the process receives an `overlay.message` handler with `args` = `{overlayId, payload}`); the process sends back with `host.overlay.postMessage` and the page receives it via `aicode.overlay.onMessage`. Visibility policy for `setVisibilityPolicy` is `foreground` / `background` / `always`.

---

## styleTokens and configPage

### styleTokens — purely decorative appearance

Write it at the top level or as `contributes.styleTokens` (the latter wins). It only changes how host components **look** — no behavior, layout or content changes, and no access to user data. Every field is independently optional; for a given field the **first enabled plugin that declares it** wins; overall precedence is plugin > user setting > default; disabling restores the previous look. At least one field is required; an empty object is invalid.

| Field | Type | Range | Applies to |
| --- | --- | --- | --- |
| `chatInputRadius` | radius | 0–48 | Chat input corner radius |
| `cardRadius` | radius | 0–48 | Card corner radius |
| `buttonRadius` | radius | 0–48 | Button corner radius |
| `fieldRadius` | radius | 0–48 | Input / textarea corner radius |
| `bubbleRadius` | radius | 0–48 | Chat bubble corner radius |
| `imageRadius` | radius | 0–48 | Image corner radius |
| `userBubbleOpacity` | opacity % | 10–100 | User bubble |
| `assistantBubbleOpacity` | opacity % | 10–100 | Assistant bubble |
| `chatPanelOpacity` | opacity % | 10–100 | Chat panel (input, floating panels, bubbles, …) |
| `topBarOpacity` | opacity % | 10–100 | Chat top bar; falls back to the themed surface when no color is declared |
| `drawerOpacity` | opacity % | 10–100 | Sidebar; falls back to the page background when no color is declared |
| `chatInputMinHeight` | size dp | 0–160 | Chat input minimum height |
| `chatInputShadow` | shadow dp | 0–40 | Chat input shadow strength; declaring it overrides the host shadow, `0` means no shadow |
| `bubbleUserColor` | color | token / hex | User bubble background |
| `bubbleUserTextColor` | color | same | User bubble text color |
| `topBarColor` | color | same | Chat top bar background |
| `topBarTextColor` | color | same | Chat top bar title color |
| `drawerColor` | color | same | Sidebar background |
| `drawerTextColor` | color | same | Sidebar item text color |
| `iconColor` | color | same | Icon color |

Numeric fields accept integers only (not strings); out-of-range or wrong types invalidate the whole manifest. Colors are one of 16 semantic tokens (`primary`, `onPrimary`, `secondary`, `tertiary`, `surface`, `surfaceVariant`, `background`, `onSurface`, `onSurfaceVariant`, `outline`, `error`, `success`, `warning`, `info`, `cardSurface`, `pageBackground`) or `#RRGGBB` / `#AARRGGBB`; tokens follow the light/dark theme automatically.

```json
{ "styleTokens": { "bubbleRadius": 22, "bubbleUserColor": "cardSurface", "userBubbleOpacity": 85, "topBarOpacity": 90 } }
```

### configPage

A single in-package `.html` / `.htm` path (≤ 512 KiB), at the top level or as `contributes.configPage`. It appears only under "Settings → Plugins → plugin detail → Config" and never in the main settings menu; it loads only when the plugin is enabled and the Config tab is first opened. A config page is a regular plugin page with the full page bridge. Disabling, uninstalling or replacing the plugin invalidates the old page bridge and cancels its in-flight work; after re-enabling, the page must be reopened.

---

## runtime: the process protocol

### Launch and environment

- The process runs in the **currently active Linux container** (in remote SSH mode it still runs in the on-device container), with the working directory set to the container mapping of the plugin install directory `/root/.aiverse/plugins/<id>/`, so package files, `node_modules` or `.venv` can be used directly;
- If the container is not initialized the process cannot start and every process-backed call returns `PLUGIN_RUNTIME_UNAVAILABLE`;
- Environment variables injected at launch: `AICODE_PLUGIN_ID`, `AICODE_PLUGIN_VERSION`, `AICODE_DATA_DIR` (container path of the plugin data directory), `AICODE_WORKSPACE` (current workspace root);
- Default commands are `node <entry>` / `python3 <entry>`; override with `runtime.command`;
- Non-resident processes are recycled after 10 idle minutes; on a call timeout a non-resident process is closed and restarted on the next call; resident processes are closed only on disable, uninstall, version replacement or app exit.

### Message format

Host and process talk over **single-line JSON-RPC 2.0 on stdin / stdout**, one message per line:

```text
host → plugin: {"jsonrpc":"2.0","id":"...","method":"tool.invoke","params":{"handler":"tools.echo","args":{...}}}
plugin → host: {"jsonrpc":"2.0","id":"...","result":{...}}
plugin → host: {"jsonrpc":"2.0","id":"host-1","method":"host.fs.read","params":{"path":"data://notes.md"}}
host → plugin: {"jsonrpc":"2.0","id":"host-1","result":{...}}
plugin → host: {"jsonrpc":"2.0","method":"plugin.event","params":{"name":"...","payload":...}}   (notification, no id)
```

The host sends only three `method` values to the plugin, all routed by `params.handler` into the process handlers table:

| method | Triggered by | `params.args` |
| --- | --- | --- |
| `tool.invoke` | AI tool calls; slot actions; session-source handlers; overlay messages; tip button callbacks; delegated execution | tool arguments / entry context / session-source request / `{overlayId, payload}` / delegation operation |
| `hook.invoke` | event dispatch | event payload |
| `ui.invoke` | slot action entries, session-source handlers, `sessionSource.follow` / `unfollow` | see each section |

The handler's return value is serialized as `result`; returning `undefined` yields `null` on the host side; a thrown error becomes `error`. Anything the process writes to stderr is forwarded to the app log; a handler may also return a `logs` array (≤ 50 lines, 500 characters each) to write log lines explicitly.

Of the notifications a plugin can send, only `plugin.event` is handled (forwarded to the plugin's open pages); others are ignored.

### Minimal runtime (plain Node, no SDK)

```js
const readline = require('readline');
const send = (msg) => process.stdout.write(JSON.stringify(msg) + '\n');

const handlers = {
  'tools.echo': async (args) => ({ message: `Hello, ${args.name || 'world'}!` }),
  'actions.sync': async () => ({ message: 'Synced' })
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

### Delegation handler protocol (no SDK)

A handler that executes delegated tools receives requests whose `operation` is `start` / `next` / `cancel`; response format: [Delegated tool execution](#delegated-tool-execution).

---

## Process-side host.* methods (87)

The process calls `{"jsonrpc":"2.0","id":"...","method":"host.xxx","params":{...}}`; the host replies with `result` or `error` (`error.code` is a stable code such as `PARAM_MISSING`, `PATH_DENIED`, `TOO_LARGE`, `PLUGIN_INACTIVE`). Method names correspond one-to-one with the SDK `HostMethodMap`, verified by `scripts/check-host-methods.mjs`.

### Files `host.fs.*` (11)

Paths are real absolute paths of the current execution environment: container paths in local mode (same as in the terminal), remote paths in SSH mode; `~` expands to home; bare relative paths attach to the workspace root; `data://` maps to the plugin's own data directory (cleared on uninstall). Per call: read ≤ 512 KiB, write ≤ 1 MiB, list ≤ 500 entries, path ≤ 1024 characters, protected roots cannot be modified.

| Method | Params | Returns |
| --- | --- | --- |
| `host.fs.read` | `path`, optional `offset` / `limit` (bytes) | `{ content, size, returned, nextOffset, truncated }`; without `limit`, a file over 512 KiB fails with `TOO_LARGE` |
| `host.fs.write` | `path`, `content` | `{ ok }` |
| `host.fs.append` | `path`, `content` | `{ ok }` |
| `host.fs.list` | `path` | directory entries |
| `host.fs.stat` | `path` | size, is-directory, mtime, … |
| `host.fs.mkdir` | `path` | `{ ok }` |
| `host.fs.delete` | `path` | `{ ok }` |
| `host.fs.rename` | `from`, `to` | `{ ok }` |
| `host.fs.copy` | `from`, `to`, `overwrite` (default false) | `{ ok }` |
| `host.fs.readBinary` | `path` | `{ base64, size }` |
| `host.fs.writeBinary` | `path`, `base64` | `{ ok }` |

### Shell and terminal (8)

| Method | Params | Returns / notes |
| --- | --- | --- |
| `host.bash` | `command` (≤ 4000 chars), `timeout` (seconds, default 30, max 300) | `{ output, exitCode, truncated }`; one-shot command in the current workspace |
| `host.terminal.run` | `command`, `title` (≤ 120) | `{ tabId, state }`; new tab in the shared terminal, survives page close |
| `host.terminal.poll` | `tabId`, `offset` | `{ output, offset, state, exitCode?, truncated }` |
| `host.terminal.write` | `tabId`, `text`, `appendNewline` (default true) | `{ ok }` |
| `host.terminal.stop` | `tabId` | sends Ctrl-C; closes the tab if it does not exit in time |
| `host.terminal.close` | `tabId` | closes the tab |
| `host.terminal.list` | — | tabs created by this plugin and their state |
| `host.shizuku.exec` | `command`, `timeout` (seconds, default 120) | `{ output, exitCode, truncated }`; requires `shizuku` declared and granted |

### SSH (2, requires `ssh` declared and granted)

| Method | Params | Returns |
| --- | --- | --- |
| `host.ssh.list` | — | servers the user configured: `[{ id, name }]` |
| `host.ssh.exec` | `serverId`, `command`, `timeout` (seconds, default 120) | `{ output, exitCode, truncated }`; dedicated connection, closed afterwards |

### Port mappings (3)

| Method | Params | Returns |
| --- | --- | --- |
| `host.ports.forward` | `requestedPort` (required), `targetHost` (default 127.0.0.1), `targetPort` (default = requestedPort) | `{ localPort }` |
| `host.ports.close` | `port` (the requestedPort) | `{ closed }` |
| `host.ports.list` | — | `[{ requestedPort, localPort }]` |

All mappings of a plugin are released when its process exits.

### Chat and sessions `host.chat.*` (17)

All scoped to the current workspace.

| Method | Params | Returns |
| --- | --- | --- |
| `host.chat.listSessions` | `includeSubagents` (default false), `limit` | `{ sessions: [...] }` |
| `host.chat.createSession` | `title?`, `mode?` | `{ session }` |
| `host.chat.listMessages` | `sessionId`, `limit`, `before` / `after` (timestamps, mutually exclusive) | `{ sessionId, messages, hasMore }` |
| `host.chat.sendMessage` | `sessionId`, `text` | `{ sessionId, accepted }`; actually sends a conversational turn |
| `host.chat.setDraft` | `sessionId?`, `text`, `append` (default false) | `{ accepted }` |
| `host.chat.stop` | `sessionId` | `{ accepted }` |
| `host.chat.openSession` | `sessionId` | navigates to the session |
| `host.chat.getSession` | `sessionId` | `{ session }` |
| `host.chat.renameSession` | `sessionId`, `title` | `{ ok, session }` |
| `host.chat.pinSession` | `sessionId`, `pinned` | `{ ok, session }` |
| `host.chat.deleteSession` | `sessionId` | `{ accepted }` |
| `host.chat.getRunState` | `sessionId` | `{ sessionId, run }` |
| `host.chat.waitForRun` | `sessionId`, `timeoutMs` | `{ sessionId, timedOut, run }` |
| `host.chat.listApprovals` | `sessionId` | `{ tool, question, plan }`, `null` when absent |
| `host.chat.resolveToolApproval` | `sessionId`, `requestId`, `choice` (`once` / `allow` / `always` / `reject` / `deny`) | `{ ok }`; `always` on a non-rememberable request fails with `NOT_REMEMBERABLE` |
| `host.chat.resolveQuestion` | `sessionId`, `requestId`, `answers: [{ question, selected: [...], customText? }]` | `{ ok }` |
| `host.chat.resolvePlanApproval` | `sessionId`, `requestId`, `choice` | `{ ok }` |

### Model handles `host.model.*` (7, requires `modelAccess`)

The plugin never sees API keys; requests go through the host adapter and count against the channel's usage. Each plugin may hold at most 16 handles and 8 concurrent streams; a `start` request is ≤ 3 Mi characters, and `read` returns at most 500 events per call with a maximum 20-second wait.

| Method | Params | Returns |
| --- | --- | --- |
| `host.model.listProviders` | — | `{ providers: [{ id, name, type, enabled, hasKey, isPlugin, isDefault, defaultModel, selectedModel, modelCount }] }`; no keys, URLs, custom headers or proxies |
| `host.model.listModels` | `providerId` | `{ providerId, models: [...], truncated? }`; offline |
| `host.model.create` | `providerId`, `model?`, `systemPrompt?`, `params?`, `name?` | `{ handle }`; `params` supports `temperature`, `maxOutputTokens`, `reasoningEffort` |
| `host.model.start` | `handleId`, `messages`, `tools?`, `systemPrompt?`, `params?` | `{ streamId }` |
| `host.model.read` | `streamId`, `cursor` (default 0), `maxEvents`, `waitMs` | `{ streamId, events, cursor, done, status?, final?, error? }`; event types `text` / `reasoning` / `retry` / `keySwitch` / `usage` |
| `host.model.cancel` | `streamId` | `{ ok }` |
| `host.model.close` | `handleId` | `{ ok }` |

### Plugin provider maintenance `host.providers.*` (5)

Only affects providers the calling plugin registered through `contributes.providers`.

| Method | Params | Notes |
| --- | --- | --- |
| `host.providers.listModels` | `providerId` | current model list of that provider |
| `host.providers.addModel` | `providerId`, `model`, `options.contextTokens?` | appends a model; duplicates succeed; auto-selected when none is selected |
| `host.providers.deleteModel` | `providerId`, `model` | deletes; falls back if the selected model was removed |
| `host.providers.setModelContext` | `providerId`, `model`, `contextTokens` | sets the context window |
| `host.providers.setApiKey` | `providerId`, `apiKey` | single key; empty string clears; stored encrypted, never echoed |

### Host tools (4)

| Method | Params | Notes |
| --- | --- | --- |
| `host.tools.list` | `includeSchema` (default false) | host AI tools and MCP server status (read-only) |
| `host.tools.execute` | `name`, `arguments`, `timeoutMs?`, session context | runs a built-in / MCP tool; `plugin__` tools and session-bound tools are not allowed; subject to the permission policy, suspends for user approval when needed. **The in-app browser is the built-in `browser` tool**: `arguments` looks like `{ "action": "navigate", "url": "https://example.com" }`; actions are `navigate` / `click` (`selector`) / `type` (`selector` + `text`) / `getText` / `screenshot` / `evaluate` (`script`) / `scroll` / `back` / `forward` / `reload`, returning a JSON text result; calls go through tool authorization in the current session exactly like the AI calling the `browser` tool itself |
| `host.tools.pending` | `sessionId` | pending approval requests initiated by this plugin: `{ approval }` |
| `host.tools.resolve` | `requestId`, `choice` | relays the user's choice (only for requests this plugin initiated) |

### Session source pushes `host.sessionSource.*` (6, requires `sessionSources`)

See [Session source protocol](#session-source-protocol).

### System capabilities (13)

| Method | Params | Notes |
| --- | --- | --- |
| `host.clipboard.read` | — | `{ text }` |
| `host.clipboard.write` | `text` | `{ ok }` |
| `host.share.text` | `text`, `title?` | system share, text |
| `host.share.image` | `path`, `title?` | share a workspace image (≤ 20 MiB) |
| `host.share.file` | `path`, `title?` | share a workspace file (≤ 20 MiB) |
| `host.ui.openUrl` | `url` (http / https) | **Opens in the system browser only**, never inside the app; to drive the in-app (sidebar) browser use `host.tools.execute` with the `browser` tool below |
| `host.webview.login` | `loginUrl`, `targetDomain` / `cookieName` / `timeoutMs` / `localStorageKeys` (or `url` + `cookieUrls`) | opens the login page in-app and captures that domain's cookies (incl. HttpOnly); requires user confirmation and a domain allowlist; cookies live in memory only and, once the login page closes, are cleared host by host under the target domain and its subdomains; cancel throws `LOGIN_CANCELED`; returns `{ url, finalUrl, cookies }` |
| `host.app.info` | — | `{ packageName, versionName, versionCode, sdkInt, languageTag }` |
| `host.app.isForeground` | — | boolean |
| `host.log` | `level`, `message`, `tag?` | writes to the app log |
| `host.notify` | `title`, `body`, `key?` | system notification; each plugin has its own tag and never overrides others |
| `host.tip` | `text`, `title?`, `action?: { label, handler }` | in-chat tip banner; bounded queue, one per plugin; the button invokes `handler` via `tool.invoke` |
| `host.http.request` | `url`, `method` (default GET), `headers?`, `body?`, `timeout` (seconds) | host-proxied HTTP; no redirects, no host credentials injected; response body capped at 1 MiB; a body without Content-Type is sent as `application/json`; returns `{ status, headers, body, truncated }` |

### In-app login `host.webview.login`

Opens the target site's login page inside the app and hands the site's cookies back to the plugin once the user has signed in, without leaving for the system browser. Use it when a plugin integrates a third-party service that needs an account (cloud drives, forums, model sites, etc.).

**Flow**

1. The plugin calls `host.webview.login`; the host first shows a confirmation dialog naming the plugin and the domain. The login page loads only after the user allows it.
2. The login page opens in-app, sharing the built-in browser's cookie store and theme, so there is no blank frame.
3. After signing in, the user taps "Save" in the top-right corner; the host reads the cookies for the current URL (including HttpOnly) and filters them again by the target domain.
4. The host returns `{ url, finalUrl, cookies }` (plus `localStorage` when `localStorageKeys` was declared); `cookies` is a `{ name: value }` object. These credentials live only in memory: never written to disk or logs.
5. After returning, cookies are cleared host by host for every host under the target domain and its subdomains that the login flow visited (host-only cookies on subdomains included), and site storage is cleared per origin; other sites logged in through the built-in browser are untouched.

System back or the close button → `CANCELLED`; exceeding `timeoutMs` → `TIMEOUT`; only one login request per plugin at a time, otherwise `REQUEST_EXISTS`.

**Parameters**

| Param | Required | Description |
| --- | --- | --- |
| `loginUrl` | yes (or legacy `url`) | Login page URL, must be http / https, and its host must equal `targetDomain` or be a subdomain of it |
| `targetDomain` | no | Domain used to decide login completion; only cookies of this domain and its subdomains are returned. Defaults to the first host in `cookieUrls`, then to the host of `loginUrl`. Legacy alias `cookieUrls` (array) |
| `cookieName` | no | Return only the cookie with this name; if it is requested but not found, the call fails so that "not logged in" is never treated as success |
| `timeoutMs` | no | Timeout in milliseconds, default 300000 (5 min), clamped to 10000 – 600000 |
| `localStorageKeys` | no | Array of strings, at most 10, each limited to letters, digits and `_ . : -` (≤ 64 chars). When set, tapping "Save" reads these `localStorage` keys inside the login page and returns them in the `localStorage` field. Use it for sites that keep credentials in localStorage instead of cookies (e.g. DeepSeek web's `userToken`) |

**Return**

| Field | Description |
| --- | --- |
| `url` | Final URL of the login page when "Save" was tapped |
| `finalUrl` | Same as `url`, kept for plugins that read this field name |
| `cookies` | `{ name: value }`, only cookies of the target domain and its subdomains |
| `localStorage` | Only present when `localStorageKeys` was passed: `{ key: value }` with just the declared keys that were read; on failure includes `__error` with the reason |

**Example**

```js
const r = await host.call('host.webview.login', {
  loginUrl: 'https://example.com/login',
  targetDomain: 'example.com',
  cookieName: 'session',
  timeoutMs: 180000
});
// r.cookies.session is the credential; pass it as a Cookie header in later host.http.request calls
```

**Where the cookies live and how the plugin uses them**

The host **does not store** the cookies. When "Save" is tapped, the host reads the current site's cookies from the login WebView's cookie manager, hands them to the plugin once inside the returned `cookies`, and, as soon as the login page closes, clears the cookies of every host under that domain (subdomains included) that the login flow visited. Therefore:

| Question | Answer |
| --- | --- |
| Does the host persist cookies to disk or the system cookie store | No. They are passed in memory to the caller only, never written to disk or logs |
| Will the built-in / sidebar browser be logged in afterwards | No. The login state is cleared host by host under that domain (subdomains included) after returning; the two are not shared |
| Is data the login page wrote to localStorage kept | Yes. Cookies and IndexedDB are cleared per domain, but the system WebView exposes no per-site API for clearing localStorage, so a plugin should avoid keeping credentials there |
| Are cookies attached automatically to later plugin requests | No. `host.http.request` injects no host credentials; the plugin must set the `Cookie` header itself |
| Where should the plugin keep them | Call `host.secrets.set` to store them in the plugin's own encrypted store (isolated by plugin ID) |

Recommended pattern: right after a successful login, serialize `cookies` into `host.secrets`; on every later request, read them back and build the header.

```js
// 1) Log in and persist to the plugin's private encrypted store
const r = await host.call('host.webview.login', {
  loginUrl: 'https://example.com/login',
  targetDomain: 'example.com',
  cookieName: 'session'
});
await host.call('host.secrets.set', {
  key: 'example_cookies',
  value: JSON.stringify(r.cookies)
});

// 2) Later requests: read back → build header → send
async function apiGet(path) {
  const { value } = await host.call('host.secrets.get', { key: 'example_cookies' });
  if (!value) throw new Error('not logged in');
  const cookieHeader = Object.entries(JSON.parse(value))
    .map(([k, v]) => `${k}=${v}`).join('; ');
  return host.call('host.http.request', {
    url: 'https://example.com' + path,
    headers: { Cookie: cookieHeader }
  });
}

// 3) On 401 / 403: drop the stale credential and run step 1 again
await host.call('host.secrets.delete', { key: 'example_cookies' });
```

::: tip Difference from `host.ui.openUrl`
`host.ui.openUrl` only opens a URL in the system browser and cannot read any cookies. Use this method when you need an in-app login and the resulting credential.
:::

### Secret store `host.secrets.*` (4)

Encrypted per-plugin key/value store, isolated by plugin ID.

| Method | Params | Returns |
| --- | --- | --- |
| `host.secrets.get` | `key` | `{ value }`, empty string when missing |
| `host.secrets.set` | `key`, `value` | `{ ok }` |
| `host.secrets.delete` | `key` | `{ ok }` |
| `host.secrets.list` | — | `{ keys: [...] }`, names only |

### Overlays `host.overlay.*` (4, requires `overlay` declared and granted)

| Method | Params | Notes |
| --- | --- | --- |
| `host.overlay.create` | `surface` (a surface id from the manifest), optional position / size | shows a declared overlay |
| `host.overlay.update` | `overlayId`, size / position | updates |
| `host.overlay.close` | `overlayId` or `surface` | closes |
| `host.overlay.postMessage` | `overlayId` or `surface`, `payload` | sends to the overlay page |

Messages from an overlay page come back to the process as the `overlay.message` handler.

### Native permission card `host.permissions.*` (2)

| Method | Params | Returns |
| --- | --- | --- |
| `host.permissions.request` | `title` (≤ 200), `operation` (object, ≤ 8000 chars; `kind` labels the card), `timeoutMs` (1 s – 10 min, default 2 min) | `{ decision }`: `allow` / `deny` / `cancel`; on timeout `reason: "timeout"` |
| `host.permissions.cancel` | `requestId` | cancels |

The app renders the card with the plugin's name on it; it is valid once, creates no permanent grant and cannot override DENY / PLAN for host tools; it is cancelled on workspace switch, session removal or plugin disable.

### MCP and diagnostics (2)

| Method | Notes |
| --- | --- |
| `host.mcp.status` | MCP server connection status |
| (`host.tools.list` already listed) | — |

---

## Page bridge (91 branches)

Plugin pages (slot `page`, `workspaceTools.pageFile`, `configPage`, overlay `page`) are loaded by the host WebView; assets are served only through the virtual domain:

- `https://appassets.androidplatform.net/plugin/` → plugin install directory;
- `https://appassets.androidplatform.net/__aicode/` → host UI assets;
- the local filesystem is never exposed.

Page CSP: scripts only from the package or inline; styles, images and fonts may use https; `connect-src` allows http / https; **iframes, objects and remote scripts are blocked**; page assets bypass the browser cache so a plugin update never keeps serving stale content.

### Including and calling

```html
<script src="/__aicode/aicode.js"></script>
<script src="/__aicode/vue.global.prod.js"></script>
<script src="/__aicode/aicode-ui-vue.js"></script>
<link rel="stylesheet" href="/__aicode/ui.css">
```

The host exposes `window.aiverse` and the alias `window.aicode` pointing at the same object (for older pages). Every method returns a Promise; the low-level entry is `window.aicode.call(method, params)`. Rejections carry an Error with a `code` identical to the process-side codes.

```js
const ctx = await window.aiverse.context();
await window.aiverse.toast('Synced');
const out = await window.aiverse.bash('ls -1', { timeout: 10 });
await window.aiverse.ui.openUrl('https://example.com');
window.aiverse.events.on((event) => console.log(event.name, event.payload));
```

### Host UI assets

| Asset | Purpose |
| --- | --- |
| `aicode.js` | page bridge script |
| `vue.global.prod.js` | global Vue build |
| `aicode-ui-vue.js` | host UI component library (load Vue first) |
| `ui.css` | host UI styles |
| `theme.css` | Virtual path `/__aicode/theme.css`: CSS variables generated live from the current theme (see the next section) |
| `eruda.min.js` | in-page debug console |
| `markdown/` | Markdown rendering assets |

### Page Styling and Theme Variables

After loading `ui.css`, the class set below gives pages the same look as the app's settings screens (sizes match the Compose components, so you do not have to invent indentation or box sizes):

| Layer | Class | Styles provided by the host |
| --- | --- | --- |
| Page root | `.aicode-page` | Column flex, min-height 100%, page background; **no padding of its own** |
| Header | `.aicode-page-header` / `.aicode-page-title` | Sticky, 64 high, title 22 (scales with font size), single line with ellipsis |
| Group | `.aicode-group` / `.aicode-group-header` | Column flex, group title 13 |
| Card | `.aicode-card` | Card surface, radius 14, no border, overflow clipped |
| List row | `.aicode-row` | Padding 11 vertical / 16 horizontal; icon 16, title 16, subtitle 14, divider inset 16 |
| Markdown | `.aicode-markdown` | Padding 12 vertical / 16 horizontal, font 14 × scale, line-height 1.6; `pre` padding 10, radius 8 |
| Forms | `.aicode-field` / `.aicode-input` / `.aicode-textarea` | Outlined inputs, 44 minimum touch target |

Because `.aicode-page` has no padding, wrap the content in your own container to decide the page indentation; the official samples all use:

```css
main {
  display: flex;
  flex-direction: column;
  gap: 12px;            /* spacing between groups */
  max-width: 860px;     /* limit body width and center on tablets / landscape */
  margin: 0 auto;
  padding: 12px 16px 36px;
}
```

Colors, spacing, radii and fonts all come from `/__aicode/theme.css`, which the host injects at page load (a virtual path generated live from the current theme, not a file in the package). It is written into `:root`; every variable exists under both the `--aiverse-*` prefix and the legacy `--aicode-*` prefix, and `aicode.js` re-applies them to the root element when the theme changes (light/dark, theme color, font scale):

| Category | Variables | Source |
| --- | --- | --- |
| Surfaces & text | `page-bg` `card-surface` `surface` `surface-variant` `on-surface` `on-surface-variant` `subtle-text` `subtle-border` | Current color scheme |
| Accent | `primary` `on-primary` `primary-container` `primary-soft` (12% alpha) `tertiary` `tertiary-soft` | Theme color |
| Semantic | `error` `success` `success-soft` `warning` `warning-soft` | Fixed semantic colors |
| Outline | `outline` `outline-soft` `text-field-border` `text-field-focused-bg` `text-field-disabled-border` `text-field-disabled-text` | Theme + input state |
| Spacing | `space-xs` 4 / `space-sm` 8 / `space-md` 12 / `space-lg` 16 / `space-xl` 24 | Fixed base values |
| Radius | `radius-xs` 4 / `radius-sm` 8 / `radius-md` 10 / `radius-md-large` 12 / `radius-lg` 14 / `radius-xl` 16 | Fixed base values |
| Other | `font-scale` (follows the app's font scale) `font-sans` `font-mono` `touch-target` 44 `switch-track` `switch-thumb` `dialog-surface` | — |

Use `var(--aiverse-space-md)` and `var(--aiverse-radius-lg)` instead of hard-coded pixels so the page follows the app's theme and density; only write literal numbers where a fixed value is genuinely intended (like `gap: 12px` in the sample).

### Page-only branches (7)

| Call | Notes |
| --- | --- |
| `aicode.context()` | `{ pluginId, pageId, slot?, sessionId?, path?, isDirectory?, selection?, language?, lineStart?, lineEnd?, version, languageTag, theme, workspaceName, contextKey, visible, home, workspace, dataDir }` |
| `aicode.toast(message)` | system toast |
| `aicode.ui.close()` | closes the current page |
| `aicode.ui.onBack(handler)` | registers a back handler; last registered runs first; returning `true` consumes the event |
| `aicode.ui.setOverlay(visible, rect)` | in-page fullscreen panel |
| `aicode.invoke(handler, args)` | calls a handler of the same plugin's process (`ui.invoke`); no cross-plugin calls |
| `aicode.fs.watch(path, recursive, handler)` / `aicode.fs.unwatch(id)` | subscribes to file changes inside the workspace; cancelled automatically when the page closes |

### The 84 capabilities shared with the process

Page namespaces map one-to-one to process methods with the same params, returns and limits. Under the `window.aiverse` / `window.aicode` object:

| Namespace | Methods |
| --- | --- |
| `aicode.app` | `info()`, `isForeground()` |
| `aicode.fs` | `read`, `write`, `append`, `list`, `stat`, `mkdir`, `delete`, `rename`, `copy`, `readBinary`, `writeBinary` |
| `bash(command, options)` | same as `host.bash` |
| `aicode.terminal` | `run`, `poll`, `write`, `stop`, `close`, `list` |
| `aicode.shizuku` | `exec(command, options)` |
| `aicode.ssh` | `list()`, `exec(options)` |
| `aicode.chat` | `listSessions`, `createSession`, `listMessages`, `sendMessage`, `setDraft`, `stop`, `openSession`, `getSession`, `renameSession`, `pinSession`, `deleteSession`, `getRunState`, `waitForRun`, `listApprovals`, `resolveToolApproval`, `resolveQuestion`, `resolvePlanApproval` |
| `aicode.model` | `listProviders`, `listModels`, `create`, `close`, `start`, `read`, `cancel`, plus the page-only convenience `stream` |
| `aicode.providers` | `listModels`, `addModel`, `deleteModel`, `setModelContext`, `setApiKey` |
| `aicode.sessionSource` | `setMessages`, `pushEvent` |
| `aicode.tools` | `list`, `execute`, `pending`, `resolve` |
| `aicode.mcp` | `status()` |
| `aicode.http` | `request(options)` |
| `aicode.clipboard` | `read()`, `write(text)` |
| `aicode.share` | `text(text, options)`, `image(path, options)`, `file(path, options)` |
| `aicode.secrets` | `get`, `set`, `delete`, `list` |
| `aicode.permissions` | `request(options)`, `cancel(requestId)` |
| `aicode.overlay` | `create`, `update`, `close`, `postMessage`, plus overlay-page-only `self()`, `moveBy(dx, dy)`, `resize(width, height, options)`, `setDragRegion(rect)`, `setVisibilityPolicy(policy)`, `onMessage(handler)` |
| `tip(options)` | in-chat tip banner |
| `aicode.call` | `call('webview.login', options)`; the SDK has no `aicode.webview` wrapper, so in-app login goes through the generic `call` |
| `aicode.log` | `write(level, message, options)` |
| `aicode.ui` | `openUrl(url)` |
| `applyTheme(variables)` | writes host theme variables onto `document.documentElement` |

Pages do **not** get port mappings (`host.ports.*` is process-only).

### Events

Events pushed by the process via the SDK `emit(name, payload)` (the `plugin.event` notification) are forwarded to the same plugin's open pages: `aicode.events.on(handler)` receives `{ name, payload }`. The host also pushes run-state (`chat.run.started` / `chat.run.finished`) and page-lifecycle (`ui.lifecycle`) events. Returns an unsubscribe function.

---

## Slots and entry rendering

`uiEntries[].slot` accepts exactly these 13 values:

| `slot` | Location | Accepts | Per plugin |
| --- | --- | --- | --- |
| `settings.general` | end of the "General" group in Settings | `page` only | 2 |
| `settings.ai` | end of the "AI config" group in Settings | `page` only | 2 |
| `settings.environment` | end of the "Runtime" group in Settings | `page` only | 2 |
| `settings.permissions` | end of the "Permissions & background" group in Settings | `page` only | 2 |
| `settings.data` | end of the "Data & diagnostics" group in Settings | `page` only | 2 |
| `settings.help` | end of the "Help & about" group in Settings | `page` only | 2 |
| `drawer.footer` | bottom of the sidebar, above Browser and Settings | `page` or `handler` | 2 |
| `chat.header.menu` | bottom of the chat top bar "More" menu | `page` or `handler` | 2 |
| `chat.welcome` | empty-state suggestion area of the chat | `page` or `handler` | 2 |
| `chat.session.menu` | session long-press menu | `page` or `handler` | 2 |
| `files.tree.menu` | file / directory long-press menu in the file tree | `handler` only | 2 |
| `editor.selection.menu` | floating menu after selecting text in the code editor | `handler` only | 2 |
| `backup.data` | "Choose data to export" on the backup page | data option only (`id` / `title` / `icon`) | 1 |

All 12 UI slots are wired into the host UI; entries appear only while the plugin is enabled, and ordering is decided by the host. Actions in `files.tree.menu` and `editor.selection.menu` receive context: the former `path` / `isDirectory`, the latter `selection` / `language` / `lineStart` / `lineEnd`.

`backup.data` is a data slot: manifest parsing and install validation support it, but the host currently has no export item to mount, so declaring it does not show anything on the backup page. Declaring it has two prerequisites: `contributes.backup` must be declared and the hooks must include `backup.export.before`.

---

## hooks: 18 events

Common payload fields for all hooks: `runId`, `sessionId`, `mode`, `scope`, `agentName` (may be null). Only the four `plugin.*` events carry `{ pluginId, version, ... }` and are **dispatched only to the plugin the event is about**.

### observe (14, default mode)

Dispatched asynchronously; the return value is only used for logging and never affects the main flow. Per-hook timeout 30 seconds.

| Event | When | Extra payload |
| --- | --- | --- |
| `app.started` | App process finished starting; resident plugins use it to initialize | `launchId`, `startedAt`, `appVersion`, `process` |
| `agent.run.started` | a conversation turn starts | `status`, `toolCalls`, `errorCode` |
| `agent.run.finished` | a turn ends (success / failure / cancel) | `status`, `toolCalls`, `errorCode` |
| `agent.request.started` | a model request is about to be sent | `requestId`, `messageCount`, `toolCount`, `estimatedInputTokens` |
| `agent.request.finished` | a model response ends | `requestId`, `status`, `inputTokens`, `outputTokens`, `toolCalls`, `durationMs`, `stopReason`, `errorCode` |
| `agent.tool.started` | a tool call starts executing | `callId`, `toolName` |
| `agent.tool.finished` | a tool call ends | `callId`, `toolName`, `status`, `durationMs` |
| `agent.compaction` | context was compacted | `compacted`, `estimatedInputTokens` |
| `plugin.installed` | install or version replacement finished | `pluginId`, `version`, `installedAt` |
| `plugin.enabled` | after enabling takes effect | `pluginId`, `version` |
| `plugin.disabled` | before disabling takes effect; awaited synchronously (≤ 10 s) | `pluginId`, `version` |
| `plugin.uninstalled` | before uninstalling; install and data directories still accessible; awaited synchronously (≤ 10 s) | `pluginId`, `version` |
| `backup.export.before` | before a full backup is written to the archive (requires `backup`, granted) | `dir` (`data://` path of the staging directory; write files to export there) |
| `backup.import.finished` | after a successful restore (requires `backup`, granted, and a non-empty section for this plugin) | `dir` (`data://` path of the staging directory), `files` (count), `stats` |

At most 8 hook RPCs run concurrently; a hook that fails 3 times in a row is circuit-broken for 60 seconds.

### transform (3, must declare `mode: "transform"` explicitly)

The host waits at the interception point; multiple hooks run sequentially and each receives the value rewritten by the previous one; malformed returns, timeouts or exceptions keep the current value.

| Event | Payload | May return | Timeout |
| --- | --- | --- | --- |
| `agent.tool.before` | `callId`, `toolName`, `arguments` | `{ decision: "allow" \| "deny", reason?, arguments?, delegate?: { handler } }` | 10 s each, 20 s total |
| `agent.tool.after` | `callId`, `toolName`, `status: "success"`, `data` | `{ data }` | 10 s each, 20 s total |
| `agent.http.before` | `url`, `method`, `headers`, `body` | `{ url?, headers?, body? }` | 3 s each, 5 s total |

- `agent.tool.before`: `deny` blocks execution; `arguments` rewrites the arguments (the full permission check runs again afterwards); `delegate` hands execution to the plugin (next section). `reason` ≤ 500 characters.
- `agent.http.before` fires on every actual send (retries and key switches may repeat it); keep it idempotent. Sensitive headers appear only as the placeholder `{{Token}}`; the host restores the real value only if the plugin returns the placeholder untouched and the URL still targets the original origin. Returned `url` ≤ 4096, `headers` ≤ 64 entries with values ≤ 8192, `body` ≤ 4 MiB.
- The returned JSON as a whole is ≤ 256 KiB and only whitelisted fields are accepted.

### review (1, must be `mode: "review"`)

| Event | Payload | May return | Timeout |
| --- | --- | --- | --- |
| `agent.permission.review` | `callId`, `toolName`, `arguments`, `appForeground` | `{ decision: "allow" \| "deny" \| "pass", reason? }` | 5 minutes |

Runs only after the host decides the user must confirm (ASK) and before the dialog; plugins are asked in order, `allow` / `deny` take effect immediately, `pass` moves to the next plugin, and if all pass the UI dialog is shown. A plugin **cannot review its own tools**.

---

## Delegated tool execution

Returning `delegate: { handler: "tools.remote" }` from `agent.tool.before` lets the plugin execute that tool call itself. The before handler only chooses the executor and must not run the tool; the host collects the final arguments, re-runs the permission and mode checks, and only then calls that handler with `tool.invoke`, bounded by the original tool's permission scope — PLAN / DENY are never widened. The first valid delegation is bound to its plugin, version and handler; later hooks may still rewrite arguments or deny but cannot take over execution. Delegation preserves the original tool card, progress and started / finished notifications, and creates no local file-modification checkpoint.

The executing handler receives:

| `operation` | Fields |
| --- | --- |
| `start` | `executionId`, `runId`, `callId`, `toolName`, `arguments` (final) |
| `next` | `executionId`, `runId`, `callId`, `toolName` |
| `cancel` | same as `next` |

Responses must echo the same `executionId`, with `type`:

```json
{ "executionId": "...", "type": "progress", "chunk": "Reading…" }
{ "executionId": "...", "type": "pending" }
{ "executionId": "...", "type": "completed", "data": { ... } }
{ "executionId": "...", "type": "error", "message": "..." }
```

Constraints: `next` long-polls for about 25 seconds with a 35-second per-RPC cap; the same `executionId` must not be started twice or read concurrently; a progress chunk is ≤ 64 Ki characters; the host's overall cap is 30 minutes, and after an exception or cancellation it waits at most 2 seconds before sending `cancel`; a finished execution id is retained in-process for 31 minutes to reject duplicate starts. Plugin disable, update, execution error, timeout or cancellation never falls back to the local tool.

With the SDK, wrap the handler in `toolDelegate`: an async generator that `yield`s progress text, `return`s the final JSON and throws on failure; cancellable network requests or subprocesses should observe `signal`.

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

## Session source protocol

The host calls the handler names declared in `sessionSources[].handlers` via `ui.invoke`, with a 60-second timeout (20 seconds for `refresh`).

### Host → plugin

| Handler | `args` | Plugin should return |
| --- | --- | --- |
| `listSessions` | `sourceId`, `offset: 0`, `limit: 200` | `{ sessions: [{ sessionId, title, status?, running?, updatedAt?, hostName?, workspaceTitle?, group?, capabilities?, providerId?, model?, executionMode? }], errors?: [{ message }] }` |
| `readSession` | `sourceId`, `sessionId`, `cursor?`, `maxMessages` (1–100) | `{ sessionId, title?, status?, hasMore?, messages: [{ id, role?, createdAt?, status?, blocks: [...] }] }` |
| `sendMessage` | `sourceId`, `sessionId`, `message` (≤ 32000), `operationId` (idempotency key) | any JSON, meaning accepted |
| `interruptSession` | `sourceId`, `sessionId` | any JSON |
| `createSession` | plugin-defined | any JSON |
| `refresh` | `sourceId` | return immediately, then push asynchronously with `host.sessionSource.setSessions` |
| `sessionSource.follow` | `sessionId` | called when live-following starts; push deltas afterwards with `pushEvent` |
| `sessionSource.unfollow` | `sessionId` | called when leaving the session |

`sessionSource.follow` / `unfollow` are not declared in the manifest; the host calls process handlers by these literal names. If unimplemented they are silently skipped and the host falls back to polling.

Message blocks `blocks[].type`: `text` (`text`), `reasoning` (`text`), `tool` (`name`, `callId`, `status`, `input`, `output`), `attachment` (`kind`, `name`, `mimeType`, `path`), `notice` (`text`); unknown types are treated as `text`.

### Plugin → host (`host.sessionSource.*`)

| Method | Params |
| --- | --- |
| `setSessions` | `sourceId`, `sessions` (≤ 1000, fields as above) |
| `setLoading` | `sourceId`, `loading` |
| `setError` | `sourceId`, `error` (string or object, ≤ 1000) |
| `setThinking` | `sourceId`, `sessionId`, `visible`, `text?` (≤ 200) |
| `setMessages` | `sourceId`, `sessionId`, `page: { messages: [...], hasMore? }`, `revision?` |
| `pushEvent` | `sourceId`, `sessionId`, `type`: `message` \| `turn-end` \| `tool-start` \| `tool-output` \| `tool-end` (`tool-*` require `callId`) |

---

## Packaging, install, sideloading and dependencies

### Packaging

```bash
cd demo-kit
zip -r ../demo-kit-1.0.0.zip .          # note the trailing .
python3 -c "import shutil; shutil.make_archive('../demo-kit-1.0.0', 'zip', '.')"
```

`plugin.json` must sit directly at the archive root; if opening the zip shows `demo-kit/plugin.json`, you nested one level too deep. Exclude `node_modules`, `.git`, `.venv`, build caches and local test data.

### Install

"Settings → Plugins → + (top right)" imports a `.zip`: extract and validate → install preview (lists every contribution and authorization) → confirm → written to `plugins/<id>/`. A new version with the same `id` replaces the old one; disabling only turns capabilities off and keeps data; uninstalling removes the plugin directory and `plugins/data/<id>/` (i.e. `data://`).

### Developer sideloading

1. "Settings → Plugins → settings icon (top right)" → enable "Developer sideloading";
2. Put the project directory in the container at `~/.aiverse/plugin-dev/<project>/` (host side: `filesDir/aiverse/plugin-dev/`, always on the device); each directory must contain `plugin.json`. In local mode you can simply let the AI create the project in this directory;
3. Back on the plugins page, open the "Developing" tab and tap "Install" or "Reload"; saving files reloads automatically, pull to refresh rescans.

Sideloading skips `.git`, `node_modules`, `.venv`, `__pycache__`, `.idea` and only accepts regular files; the package limit is 2000 files / 64 MiB, but installation is still subject to the install limits above. Sideloaded plugins do not participate in online updates. In remote SSH mode the directory lives on the remote server.

### Preparing dependencies

When `runtime.dependencies` is declared, "Prepare dependencies" appears in the plugin detail. The host runs a fixed command (never plugin-supplied) inside the local container, in the plugin install directory:

| tool | Command |
| --- | --- |
| `npm` | `npm ci` if `package-lock.json` exists, otherwise `npm install --no-audit --no-fund` |
| `pip` | `python3 -m venv .venv && .venv/bin/pip install --disable-pip-version-check -r <file>` |

When the dependency file changes (by digest) it must be prepared again; if the container lacks node / npm or python3 / venv the UI points to the terminal's environment setup. `node_modules` and `.venv` stay inside the plugin directory so the process can use them directly.

---

## Store, index and updates

### Index sources

Store index URLs can be added in plugin settings (multiple allowed); the default is `https://raw.githubusercontent.com/yhdmgf/aiverserules/main/index.json`. The index is fetched directly without a mirror; `index.json` ≤ 2 MiB, `schema_version` must be 1, ≤ 5000 entries, `id` unique and valid.

| Entry field | Constraint |
| --- | --- |
| `id` | valid plugin ID |
| `name` / `description` | localized text, ≤ 120 / 2000 |
| `author` | regex `^[\p{L}][\p{L}\p{N}_-]{0,31}$`, Chinese allowed; **must equal the first segment of `id`** |
| `repository` | `https` with host `github.com` |
| `version` | valid semver, no `v` prefix |
| `min_app_version` | valid semver; when higher than the current app version the store marks the entry "Incompatible" and refuses to install |
| `logo` / `homepage` | must be `https` |
| `icon` | optional, built-in icon name |
| `license` | optional |
| `tags` | ≤ 4, no duplicates, from `provider` / `tool` / `skill` / `agent` / `mcp` / `ui` / `integration` / `other` |
| `package_url` | optional, direct package URL |

The "official" mark is decided by whether `author` is on the official allowlist, not by a tag.

### Download and install

If the entry has `package_url` it is downloaded directly; otherwise the host tries two layers in order: first it looks for `{id}_{version}.zip` among the repository's release assets via the GitHub Releases API (this covers the AiCode plugin ecosystem's publishing style, whatever the tag format), and only if that misses does it fall back to the **`packages/` directory on the `main` branch** via the Contents API (when the entry has no `version`, the highest `{id}_*.zip`). Package downloads are accelerated through the mirror prefix configured in the plugin store: the CDN node by default, falling back to a backup mirror then direct access; leave the mirror blank to connect directly. Archives are ≤ 16 MiB. Before installing, the manifest `publisher` must equal the entry `author`, and the manifest `repository` must match the entry; otherwise the install is refused.

### Uploading to the store

The upload button on the in-app store page: pick a `.zip` → on first upload, fill in the "author name" (required, then reused) → anonymous `multipart/form-data` POST (`file` + `uploader`) to `https://api.aivapp.cn/upload` for review. The rest happens on the store server: manual review → written to the repository `packages/{id}_{version}.zip` and `index.json` on the `main` branch. The first segment of `id` in the file name must be the author name and must not start with `aiverse`.

### Updates

On app start the host silently checks all installed plugins (per source; a failing source is skipped). When upgrades are found, a "N plugin updates available" banner appears at the bottom of the chat; the "Installed" tab offers "Update all", which serially downloads → previews → validates → installs each, and a single failure does not block the rest. Online updates rely on the `version` changing, so always bump it. After the store index changes, pull to refresh.

---

## Build toolchain and SDK

### In-repo tooling

```bash
cd plugins
npm install
node build.mjs                      # build all samples: runtime → dist/main.js, src/pages/*.vue → pages/*.html
node build.mjs --plugin capability-demo
node build.mjs --watch
npm run typecheck:plugins
npm run check:host-methods          # host host.* ↔ SDK HostMethodMap
npm run check:page-bridge           # page bridge branches ↔ page SDK types
npm run check:manifests             # sample manifests ↔ schema
```

`plugins/template/` is a minimal TypeScript template (one echo tool + one config page); `plugins/schema/plugin.schema.json` is for editor validation of `plugin.json`.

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

| Export | Purpose |
| --- | --- |
| `definePlugin({ handlers })` | starts the stdin loop and routes `tool.invoke` / `hook.invoke` / `ui.invoke` by `params.handler`; once per process |
| `hostCall(method, params)` | calls a host method; params and return type inferred from `HostMethodMap` |
| `emit(name, payload)` | pushes an event to the same plugin's open pages (`plugin.event`) |
| `log(message)` | writes to stderr, forwarded to the app log |
| `permissions.request(options)` / `cancel(requestId)` | native permission card |
| `sessionSource.setMessages(options)` / `pushEvent(options)` | session source pushes |
| `toolDelegate(generator)` | wraps a delegated-execution handler |

The SDK covers the process side only; page-side types come from `@jieapi/plugin-sdk/page` and `@jieapi/plugin-sdk/page/vue`.

---

## Sample plugins

| Directory | Contributions | Demonstrates |
| --- | --- | --- |
| `community.demo-kit` | skills, agents, hooks, tools, workspaceTools | minimal declarative kit + project snapshot page |
| `capability-demo` | tools, uiEntries, shizuku, configPage | tool schemas, settings page, Shizuku |
| `ui-gallery` | uiEntries, configPage | host UI component library usage |
| `dev-tools` | workspaceTools | project tools drawer: build APK, clear cache |
| `memory-manager` | uiEntries | memory panel inside Settings |
| `chat-bridge` | uiEntries, hooks | page ↔ process events |
| `background-approval` | overlay, hooks | overlay + permission review |
| `backup-helper` | backup, hooks, uiEntries | backup events and `backup.data` |
| `provider-demo` | providers, hooks, tools, configPage | resident process running a local OpenAI-compatible service |
| `external-api` | tools, configPage | tool calling an external API |
| `ssh-manager` | hooks, uiEntries, tools | connects servers on `app.started` and exposes tools |
| `team-chat` | modelAccess, uiEntries | group chat using the user's providers |

### Online plugin repository: let the AI copy a ready-made package

The sample sources above live in `plugins/samples/` of the AiVerse repository, while **the packages actually distributed by the plugin store** live in a separate repository, [yhdmgf/aiverseRules](https://github.com/yhdmgf/aiverserules):

| Content | Location |
| --- | --- |
| Store index (JSON with each plugin's `id` / `version` / `package_url`) | `https://raw.githubusercontent.com/yhdmgf/aiverserules/main/index.json` (a CDN prefix can be configured in the plugin store mirror setting for mainland China) |
| Packaged plugin zips | the repository's `packages/` directory, e.g. `aiverse.dev-tools_1.1.1.zip` |
| Plugin icons | the repository's `icons/` directory |

A package is exactly what gets installed on the phone (`plugin.json` at the root), so its structure is more direct than the source repository and works well for "unzip one, adapt it". In the local container's terminal, or by asking the AI directly:

```bash
# 1. Fetch the index and pick the plugin closest to what you want
curl -L https://cdn.gh-proxy.org/https://raw.githubusercontent.com/yhdmgf/aiverserules/main/index.json

# 2. Download and unzip into the dev directory (dev-tools here); the folder name is up to you
mkdir -p ~/.aiverse/plugin-dev/my-plugin && cd ~/.aiverse/plugin-dev/my-plugin
curl -L -o pkg.zip https://cdn.gh-proxy.org/https://raw.githubusercontent.com/yhdmgf/aiverserules/main/packages/aiverse.dev-tools_1.1.1.zip
unzip -o pkg.zip && rm pkg.zip

# 3. Change id / name / version in plugin.json (the id must differ from the original), then edit main.js and pages as needed
```

After saving, open "Settings → Plugins → Dev" and tap "Reload" (see [Developer sideloading](#developer-sideloading)). Note: the runtime inside a package is a build artifact (`main.js` compiled from TypeScript / Vue); editing it directly works, but for source-level changes use the `plugins/template/` template and rebuild with `node build.mjs`.

To browse everything at once you can also clone the repository: `git clone https://github.com/yhdmgf/aiverserules`.

---

## Troubleshooting

| Symptom | Common cause |
| --- | --- |
| No `plugin.json` at the archive root | the zip has an extra nested directory |
| `UNSUPPORTED_FIELD` / `UNSUPPORTED_CONTRIBUTION` | a key in the manifest does not exist; the host never ignores unknown fields |
| `FIELD_MISSING: runtime` | tools / hooks / sessionSources present, or a uiEntry has a handler, but no `runtime` |
| `FIELD_INVALID: contributes` | `contributes` written but all 16 items empty |
| `FIELD_INVALID: *.mode` | hook `mode` does not match the event's mode |
| `FIELD_MISSING: contributes.backup` | `backup.*` events or the `backup.data` slot declared without `backup` |
| `FIELD_MISSING: contributes.hooks` | `backup.data` declared without a `backup.export.before` hook |
| `FIELD_INVALID: uiEntries[i]` | `page` / `handler` not exactly one; `settings.*` with a handler; an action slot with `page`; `backup.data` with page / handler / confirm |
| `FIELD_INVALID: uiEntries[i].slot` | more than 2 entries in one slot (1 for `backup.data`) |
| `API_INCOMPATIBLE` | the `pluginApi` range does not include `1.0.0` |
| `FILE_MISSING` | a referenced file does not exist or is outside the package; check case |
| `CONTENT_INVALID` | empty skill / agent body; agent declares `provider` / `model`; schema root is not `type: object`; MCP file has no server; file over its type limit |
| `PLUGIN_RUNTIME_UNAVAILABLE` | container not installed / initialized; initialize it from "Terminal" first |
| `METHOD_UNKNOWN` | a nonexistent `host.*` was called; reconcile with `npm run check:host-methods` |
| `MODEL_ACCESS_NOT_DECLARED` / `SHIZUKU_NOT_DECLARED` / `SSH_NOT_DECLARED` / `OVERLAY_NOT_DECLARED` | the corresponding authorization declaration is missing |
| `SHIZUKU_NOT_READY` / `SHIZUKU_NOT_AUTHORIZED` / `SSH_NOT_AUTHORIZED` / `OVERLAY_DENIED` / `OVERLAY_SYSTEM_PERMISSION_MISSING` | not granted in the plugin detail, or a system precondition is missing (Shizuku not running, no overlay permission) |
| `TOO_LARGE` / `PATH_DENIED` / `PATH_INVALID` | file over the read/write limit, attempt to modify a root, illegal path segment |
| `TOOL_NOT_ALLOWED` | `plugin__` tool or session-bound tool invoked via `tools.execute` |
| `REPOSITORY_MISMATCH` / publisher check failed | store entry and packaged manifest disagree on `repository` / `author` |

Logs: process start, call failures, hook timeouts and circuit breaks, overlay failures all land in the app log — search the plugin ID or `Plugin` under "Settings → Logs". Handlers can return `logs` to write entries explicitly. After editing `plugin.json`, reload or re-import; the host does not watch installed plugins' manifests.
