package com.aiverse.feature.plugins.domain

import java.net.URI

/**
 * 插件应用内登录（`webview.login`）关闭时按 host 精确清理 Cookie 的纯业务规则。
 *
 * 背景（issue #433）：登录页 Cookie 与浏览器共用默认 `CookieManager`，不能整盘
 * `removeAllCookies`，只能按 host 精确清理本次登录写入的条目。此前只枚举
 * `loginUrl` 与 `https://<targetDomain>/` 两个 URL 可见的 Cookie 名并置空，
 * 而**子域上的 host-only cookie 不在这两个 URL 的可见集合里**，导致第二次登录
 * 仍能读回上一轮的会话 Cookie（如 `bce-sessionid`）。
 *
 * 为什么 host-only 与 domain cookie 必须分别删（Chromium 语义，见
 * `net/cookies/cookie_util.cc::GetCookieDomainWithString`）：
 * - 删除指令**不带 `Domain=`** → 只命中 host-only cookie；若写成 `Domain=host`，
 *   会被规范化为 `.host`（domain cookie），反而删不掉 host-only 条目；
 * - 删除指令**带 `Domain=`** → 只命中 domain cookie，同样删不掉同名的 host-only。
 *
 * 因此调用方需要先用 [parseCookieInfo] 解析 `getCookieInfo` 的每一行，用
 * [scopedHost] / [isDomainInScope] 做越界判定，再用 [deletionFor] 生成精确指令；
 * 拿不到 `getCookieInfo` 时退回 [fallbackDeletions] 的候选指令集合。
 *
 * 纯函数、不碰 Android 的 `CookieManager`、不依赖 Android 运行时（仅用
 * `java.net.URI`，不用 `android.net.Uri`，因为单测 `isReturnDefaultValues = true`
 * 会让 `Uri.parse()` 静默返回 null 造成假绿），便于单测。
 */
internal object PluginLoginCookieScope {

    /** path 属性缺省值。 */
    private const val DEFAULT_PATH = "/"

    /** scheme 白名单：只处理 http / https。 */
    private const val SCHEME_HTTP = "http"
    private const val SCHEME_HTTPS = "https"

    /** `getCookieInfo` 一行的解析结果；[domain] 保留前导点（有前导点即 domain cookie）。 */
    data class CookieInfo(val name: String, val domain: String?, val path: String)

    /** host 是否等于 targetDomain 或为其子域；按 `.` 边界比较，防 eviltarget.com 误判；空值一律 false。 */
    fun isInScope(host: String?, targetDomain: String): Boolean {
        val h = normalizeHost(host) ?: return false
        val t = normalizeHost(targetDomain) ?: return false
        // 用 "." 前缀比较，避免 "evilbce.baidu.com".endsWith("bce.baidu.com") 这类后缀欺骗
        return h == t || h.endsWith(".$t")
    }

    /** 从 URL 取 in-scope 的小写 host；非 http/https、无 host、越界、非法串一律 null。 */
    fun scopedHost(url: String?, targetDomain: String): String? {
        val raw = url?.trim().orEmpty()
        if (raw.isEmpty()) return null
        val uri = runCatching { URI(raw) }.getOrNull() ?: return null
        val scheme = uri.scheme?.trim()?.lowercase()
        if (scheme != SCHEME_HTTP && scheme != SCHEME_HTTPS) return null
        val host = normalizeHost(uri.host) ?: return null
        return host.takeIf { isInScope(it, targetDomain) }
    }

    /** 解析一行 getCookieInfo 输出；name 为空或异常返回 null。path 缺省为 "/"。 */
    fun parseCookieInfo(line: String): CookieInfo? {
        val text = line.trim()
        if (text.isEmpty()) return null
        val segments = text.split(';')
        // 首段是 name=value，按第一个 '=' 切分，value 允许含 '='
        val head = segments.first().trim()
        val eq = head.indexOf('=')
        if (eq <= 0) return null
        val name = head.substring(0, eq).trim()
        if (name.isEmpty()) return null
        var domain: String? = null
        var path: String? = null
        for (i in 1 until segments.size) {
            val segment = segments[i].trim()
            if (segment.isEmpty()) continue
            val idx = segment.indexOf('=')
            // secure / httponly 等无 '=' 的属性段忽略；expires / samesite 有 '=' 但不是我们关心的键
            if (idx <= 0) continue
            val key = segment.substring(0, idx).trim()
            val value = segment.substring(idx + 1).trim()
            if (value.isEmpty()) continue
            when {
                key.equals("domain", ignoreCase = true) -> domain = value
                key.equals("path", ignoreCase = true) -> path = value
            }
        }
        return CookieInfo(name = name, domain = domain, path = path ?: DEFAULT_PATH)
    }

    /**
     * cookie 的 domain 去前导点后是否仍 in-scope（防 `Domain=.baidu.com` 越界）；
     * domain 为 null 时返回 true（host-only 由调用方用 host 判定）。
     */
    fun isDomainInScope(domain: String?, targetDomain: String): Boolean {
        val d = domain?.trim()?.removePrefix(".")?.let { normalizeHost(it) }
        if (d.isNullOrEmpty()) return true
        return isInScope(d, targetDomain)
    }

    /** 精确删除指令；host 或 domain 越界返回 null。host-only 不带 Domain，domain cookie 保留 Domain。 */
    fun deletionFor(info: CookieInfo, host: String, targetDomain: String): String? {
        if (info.name.isBlank()) return null
        if (!isInScope(host, targetDomain)) return null
        val path = info.path.takeIf { it.isNotBlank() } ?: DEFAULT_PATH
        val domain = info.domain?.trim()
        // host-only（无 domain 属性，或 domain 不带前导点、或只剩一个点）：不能带 Domain=，
        // 否则会被规范化成 ".host" 的 domain cookie，命中不到 host-only 条目
        if (domain == null || !domain.startsWith(".") || domain.trimStart('.').isEmpty()) {
            return "${info.name}=; Max-Age=0; Path=$path"
        }
        // domain cookie：必须保留 Domain=，且不能越出 targetDomain
        if (!isDomainInScope(domain, targetDomain)) return null
        return "${info.name}=; Max-Age=0; Path=$path; Domain=$domain"
    }

    /** 降级删除指令候选：host-only 变体 + host 到 targetDomain 各级父域的 Domain 变体（不越界）。 */
    fun fallbackDeletions(host: String, targetDomain: String, name: String): List<String> {
        val h = normalizeHost(host) ?: return emptyList()
        val t = normalizeHost(targetDomain) ?: return emptyList()
        if (name.isBlank()) return emptyList()
        if (!isInScope(h, t)) return emptyList()
        // LinkedHashSet 去重保序
        val out = LinkedHashSet<String>()
        out.add("$name=; Max-Age=0; Path=$DEFAULT_PATH")
        var current = h
        while (true) {
            out.add("$name=; Max-Age=0; Path=$DEFAULT_PATH; Domain=$current")
            // 剥到 targetDomain 为止（含 targetDomain，不含其父域）
            if (current == t) break
            val dot = current.indexOf('.')
            if (dot < 0) break
            current = current.substring(dot + 1)
            if (!isInScope(current, t)) break
        }
        return out.toList()
    }

    /** 小写、去首尾空白与尾部点；空串返回 null。 */
    private fun normalizeHost(value: String?): String? {
        val text = value?.trim()?.lowercase()?.trimEnd('.') ?: return null
        return text.takeIf { it.isNotEmpty() }
    }
}
