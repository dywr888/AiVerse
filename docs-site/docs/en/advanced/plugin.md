# Plugin Development

This document is derived from the current AiVerse source (`feature/plugins/`) and describes the **`plugin.json` manifest + JSON-RPC process protocol + page bridge** plugin system. Every number, field name, limit and behaviour below comes from the host implementation. The host validates the manifest against a whitelist: one misspelled field rejects the whole package, so check each item carefully.

::: tip Conventions
Code and identifiers are in English. "Host" means the AiVerse app itself; "process" means the Node / Python child process started by the plugin's `runtime`; "page" means an HTML file inside the plugin package, loaded by the host WebView.
:::

## At a Glance

| Item | Count | Notes |
| --- | --- | --- |
| Keys allowed at the top level of `plugin.json` | 15 | Includes optional `$schema`, `configPage`, `styleTokens`, `icon` |
| Keys allowed in `contributes` | 16 | 9 arrays + 5 authorization objects + `styleTokens` + `configPage` |
| Host slots (`slot`) | 13 | 12 UI slots + 1 data slot |
| Hook events | 18 | 14 observe, 3 transform, 1 review |
| Process-side `host.*` methods | 87 | Issued by the plugin process over stdout |
| Page bridge branches | 91 | 84 capabilities shared with the process side + 7 page-only |
| Style token fields | 20 | 6 radius, 5 opacity, 1 size, 1 shadow, 7 colors |
| Bundled sample plugins | 12 | `plugins/samples/` |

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

## Reading Path

| Stage | What to read |
| --- | --- |
| Get it running | [Getting Started](plugin-start.md)<br>package layout, install limits, packaging & sideloading, store updates and troubleshooting |
| Write the manifest | [Manifest Fields & Contribution Types](plugin-manifest.md)<br>[Contributions & Authorization Declarations](plugin-contributions.md) |
| Wire up the runtime | [Runtime Protocol & Delegated Execution](plugin-runtime.md)<br>[Process-side host.* API](plugin-host-api.md)<br>[Page Bridge & Slot Entries](plugin-page.md) |
| Specific capabilities | [Lifecycle Hooks](plugin-hooks.md)<br>[External Session Source Protocol](plugin-session.md)<br>[Toolchain, SDK & Sample Plugins](plugin-sdk.md) |

## Capability Index

| Goal | Declaration / API | Reference |
| --- | --- | --- |
| Add rules, review roles or external tool services | `skills`, `agents`, `mcp` | [Contributions & Authorization Declarations](plugin-contributions.md) |
| Let the AI call plugin logic | `tools` + `runtime` | [Runtime Process Protocol](plugin-runtime.md)<br>[Process-side host.* API](plugin-host-api.md) |
| Observe runs, intercept requests, review on behalf, or extend backup | `hooks`, `backup` + `runtime` | [Lifecycle Hooks](plugin-hooks.md) |
| Add workspace tools, settings pages, menu actions or a config page | `workspaceTools`, `uiEntries`, `configPage` | [Page Bridge & Slot Entries](plugin-page.md) |
| Read/write files, run commands, manage sessions, store secrets or make network requests | process `host.*` / page bridge | [Process-side host.* API](plugin-host-api.md)<br>[Page Bridge & Slot Entries](plugin-page.md) |
| Use themes, components, plugin events and file watching | `aicode-*`, `events`, `fs.watch` | [Page Bridge & Slot Entries](plugin-page.md) |
| Call configured models directly and orchestrate tool loops | `modelAccess` + `model.*` | [Process-side host.* API](plugin-host-api.md) |
| Create floating windows outside the app | `overlay` | [Contributions & Authorization Declarations](plugin-contributions.md) |
| Run Android commands or connect OpenAI-compatible services | `shizuku`, `providers` | [Contributions & Authorization Declarations](plugin-contributions.md) |
| Connect external session lists and history messages | `sessionSources` + `runtime` | [External Session Source Protocol](plugin-session.md) |

## Trust & Authorization

- Once enabled, all declared capabilities of the plugin take effect together; the plugin process has file, network and command capabilities inside the container, and pages can also operate the current execution environment through the host bridge.
- Sending messages to a session consumes tokens as usual and goes through the host's mode and tool permission checks; model handle requests count against the corresponding provider quota.
- Shizuku, system overlay, backup and restore events require separate authorization in the plugin details.
- Review handlers can approve pending calls, and HTTP hooks can read and rewrite request bodies; see [Lifecycle Hooks](plugin-hooks.md) for the exact boundaries.

## Sample Plugins

The repository's `plugins/samples/` directory provides sample plugins to read through. The packages actually distributed by the plugin store live in [yhdmgf/aiverseRules](https://github.com/yhdmgf/aiverserules). For setup steps and troubleshooting, see [Getting Started](plugin-start.md).
