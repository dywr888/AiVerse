package com.aiverse.feature.plugins.domain

import com.aiverse.feature.plugins.domain.PluginLoginCookieScope.CookieInfo
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * [PluginLoginCookieScope] 的作用域判定、`getCookieInfo` 行解析与删除指令生成。
 *
 * 重点回归 issue #433：子域上的 host-only cookie 必须用**不带 `Domain=`** 的指令删除，
 * 带上 `Domain=host` 会被规范化为 `.host` 的 domain cookie，反而删不掉。
 */
class PluginLoginCookieScopeTest {

    private val target = "bce.baidu.com"

    // ---------- isInScope ----------

    @Test
    fun `isInScope matches itself`() {
        assertTrue("targetDomain 自身应命中", PluginLoginCookieScope.isInScope("bce.baidu.com", target))
    }

    @Test
    fun `isInScope matches subdomain`() {
        assertTrue("子域应命中", PluginLoginCookieScope.isInScope("console.bce.baidu.com", target))
        assertTrue("多级子域应命中", PluginLoginCookieScope.isInScope("a.b.bce.baidu.com", target))
    }

    @Test
    fun `isInScope rejects sibling domain`() {
        assertFalse("兄弟域不应命中", PluginLoginCookieScope.isInScope("bce2.baidu.com", target))
    }

    @Test
    fun `isInScope rejects suffix spoofing`() {
        assertFalse(
            "拼接前缀的伪子域不应命中",
            PluginLoginCookieScope.isInScope("evilbce.baidu.com", target)
        )
        assertFalse(
            "把 targetDomain 夹在中间的伪域不应命中",
            PluginLoginCookieScope.isInScope("bce.baidu.com.evil.com", target)
        )
    }

    @Test
    fun `isInScope rejects blank input`() {
        assertFalse("host 为 null 应返回 false", PluginLoginCookieScope.isInScope(null, target))
        assertFalse("host 为空串应返回 false", PluginLoginCookieScope.isInScope("", target))
        assertFalse("targetDomain 为空串应返回 false", PluginLoginCookieScope.isInScope("bce.baidu.com", ""))
    }

    @Test
    fun `isInScope is case insensitive`() {
        assertTrue(
            "大小写不应影响命中",
            PluginLoginCookieScope.isInScope("Console.BCE.Baidu.COM", target)
        )
    }

    // ---------- scopedHost ----------

    @Test
    fun `scopedHost accepts target and subdomain`() {
        assertEquals(
            "登录页子域应解析为小写 host",
            "console.bce.baidu.com",
            PluginLoginCookieScope.scopedHost("https://console.bce.baidu.com/", target)
        )
        assertEquals(
            "targetDomain 自身应解析成功",
            target,
            PluginLoginCookieScope.scopedHost("https://bce.baidu.com/login", target)
        )
    }

    @Test
    fun `scopedHost rejects non http schemes`() {
        assertNull("about:blank 不应解析出 host", PluginLoginCookieScope.scopedHost("about:blank", target))
        assertNull(
            "data URL 不应解析出 host",
            PluginLoginCookieScope.scopedHost("data:text/html,x", target)
        )
        assertNull("ftp 不应解析出 host", PluginLoginCookieScope.scopedHost("ftp://bce.baidu.com/x", target))
    }

    @Test
    fun `scopedHost rejects missing host`() {
        assertNull("无 host 的 URL 应返回 null", PluginLoginCookieScope.scopedHost("https:///login", target))
        assertNull("空串应返回 null", PluginLoginCookieScope.scopedHost("", target))
        assertNull("null 应返回 null", PluginLoginCookieScope.scopedHost(null, target))
        assertNull("非法 URL 应返回 null", PluginLoginCookieScope.scopedHost("https://a b/", target))
    }

    @Test
    fun `scopedHost rejects out of scope host`() {
        assertNull(
            "越界域应返回 null",
            PluginLoginCookieScope.scopedHost("https://evil.com/login", target)
        )
    }

    @Test
    fun `scopedHost lowercases and drops port`() {
        assertEquals(
            "大写 host 与端口都应被归一化",
            "console.bce.baidu.com",
            PluginLoginCookieScope.scopedHost("https://Console.BCE.Baidu.COM:8443/login", target)
        )
    }

    @Test
    fun `scopedHost rejects suffix spoofed url`() {
        assertNull(
            "把 targetDomain 夹在中间的 URL 不应解析出 host",
            PluginLoginCookieScope.scopedHost("https://bce.baidu.com.evil.com/login", target)
        )
        assertNull(
            "拼接前缀的伪子域 URL 不应解析出 host",
            PluginLoginCookieScope.scopedHost("https://evilbce.baidu.com/login", target)
        )
    }

    // ---------- parseCookieInfo ----------

    @Test
    fun `parseCookieInfo keeps leading dot for domain cookie`() {
        val info = PluginLoginCookieScope.parseCookieInfo(
            "bce-sessionid=abc; domain=.baidu.com; path=/; " +
                "expires=Wed, 09 Jun 2021 10:18:14 GMT; secure; httponly; samesite=lax"
        )
        assertEquals("应解析出 cookie 名", "bce-sessionid", info?.name)
        assertEquals("domain cookie 应保留前导点", ".baidu.com", info?.domain)
        assertEquals("应解析出 path", "/", info?.path)
    }

    @Test
    fun `parseCookieInfo keeps host only domain without dot`() {
        val info = PluginLoginCookieScope.parseCookieInfo(
            "sid=xyz; domain=console.bce.baidu.com; path=/; httponly"
        )
        assertEquals("host-only cookie 的 domain 不带前导点", "console.bce.baidu.com", info?.domain)
    }

    @Test
    fun `parseCookieInfo ignores attribute segments without value`() {
        val info = PluginLoginCookieScope.parseCookieInfo("sid=xyz; secure; httponly; path=/login")
        assertEquals("无等号的属性段应被忽略", "sid", info?.name)
        assertNull("没有 domain 段时应为 null", info?.domain)
        assertEquals("非根 path 应保留", "/login", info?.path)
    }

    @Test
    fun `parseCookieInfo keeps value containing equals`() {
        // 首段按第一个 '=' 切分，value 里再出现 '=' 不应弄丢后面的属性段
        val info = PluginLoginCookieScope.parseCookieInfo("token=ab=cd==; domain=.baidu.com; path=/x")
        assertEquals("value 含等号时 cookie 名仍应正确", "token", info?.name)
        assertEquals("value 含等号时 domain 仍应解析出来", ".baidu.com", info?.domain)
        assertEquals("value 含等号时 path 仍应解析出来", "/x", info?.path)
    }

    @Test
    fun `parseCookieInfo defaults path to root`() {
        val info = PluginLoginCookieScope.parseCookieInfo("sid=xyz; domain=.baidu.com")
        assertEquals("缺 path 时默认根路径", "/", info?.path)
    }

    @Test
    fun `parseCookieInfo returns null on invalid line`() {
        assertNull("空行应返回 null", PluginLoginCookieScope.parseCookieInfo(""))
        assertNull("无等号的行应返回 null", PluginLoginCookieScope.parseCookieInfo("secure"))
        assertNull("名为空的行应返回 null", PluginLoginCookieScope.parseCookieInfo("=value; path=/"))
    }

    // ---------- deletionFor ----------

    @Test
    fun `deletionFor host only omits domain`() {
        val info = CookieInfo(name = "bce-sessionid", domain = null, path = "/")
        assertEquals(
            "host-only cookie 的删除指令不能带 Domain=，否则删不掉",
            "bce-sessionid=; Max-Age=0; Path=/",
            PluginLoginCookieScope.deletionFor(info, "console.bce.baidu.com", target)
        )
        val noDot = CookieInfo(name = "sid", domain = "console.bce.baidu.com", path = "/")
        assertEquals(
            "domain 无前导点同样视为 host-only，不带 Domain=",
            "sid=; Max-Age=0; Path=/",
            PluginLoginCookieScope.deletionFor(noDot, "console.bce.baidu.com", target)
        )
    }

    @Test
    fun `deletionFor domain cookie keeps domain`() {
        val info = CookieInfo(name = "sid", domain = ".bce.baidu.com", path = "/")
        assertEquals(
            "domain cookie 的删除指令必须保留 Domain=",
            "sid=; Max-Age=0; Path=/; Domain=.bce.baidu.com",
            PluginLoginCookieScope.deletionFor(info, "console.bce.baidu.com", target)
        )
    }

    @Test
    fun `deletionFor keeps non root path`() {
        val info = CookieInfo(name = "sid", domain = null, path = "/console")
        assertEquals(
            "非根 path 应原样保留",
            "sid=; Max-Age=0; Path=/console",
            PluginLoginCookieScope.deletionFor(info, "console.bce.baidu.com", target)
        )
    }

    @Test
    fun `deletionFor returns null for out of scope domain`() {
        val outOfScopeDomain = CookieInfo(name = "sid", domain = ".baidu.com", path = "/")
        assertNull(
            "Domain 越出 targetDomain 时不应生成指令",
            PluginLoginCookieScope.deletionFor(outOfScopeDomain, "console.bce.baidu.com", target)
        )
        val inScopeDomain = CookieInfo(name = "sid", domain = ".bce.baidu.com", path = "/")
        assertNull(
            "host 越界时不应生成指令",
            PluginLoginCookieScope.deletionFor(inScopeDomain, "evil.com", target)
        )
    }

    @Test
    fun `deletionFor defaults blank path to root`() {
        val blankPath = CookieInfo(name = "sid", domain = null, path = "  ")
        assertEquals(
            "path 为空时应回退到根路径",
            "sid=; Max-Age=0; Path=/",
            PluginLoginCookieScope.deletionFor(blankPath, target, target)
        )
    }

    @Test
    fun `deletionFor returns null for blank name`() {
        val blankName = CookieInfo(name = " ", domain = null, path = "/")
        assertNull(
            "name 为空时不应生成删除指令",
            PluginLoginCookieScope.deletionFor(blankName, target, target)
        )
    }

    // ---------- fallbackDeletions ----------

    @Test
    fun `fallbackDeletions covers host and parents down to target`() {
        val list = PluginLoginCookieScope.fallbackDeletions("a.b.bce.baidu.com", target, "sid")
        assertEquals(
            "应覆盖 host-only 变体与 host 到 targetDomain 的各级父域，不含更上层父域",
            listOf(
                "sid=; Max-Age=0; Path=/",
                "sid=; Max-Age=0; Path=/; Domain=a.b.bce.baidu.com",
                "sid=; Max-Age=0; Path=/; Domain=b.bce.baidu.com",
                "sid=; Max-Age=0; Path=/; Domain=bce.baidu.com"
            ),
            list
        )
    }

    @Test
    fun `fallbackDeletions stops at target domain`() {
        val list = PluginLoginCookieScope.fallbackDeletions(target, target, "sid")
        assertEquals(
            "host 等于 targetDomain 时只有两条，不生成 baidu.com 变体",
            listOf(
                "sid=; Max-Age=0; Path=/",
                "sid=; Max-Age=0; Path=/; Domain=bce.baidu.com"
            ),
            list
        )
        assertFalse(
            "不应包含更上层父域",
            list.any { it.contains("Domain=baidu.com") }
        )
    }

    @Test
    fun `fallbackDeletions dedupes and keeps order`() {
        val list = PluginLoginCookieScope.fallbackDeletions("console.bce.baidu.com", target, "sid")
        assertEquals("候选指令不应重复", list.distinct(), list)
        assertEquals(
            "host-only 变体应排在最前",
            "sid=; Max-Age=0; Path=/",
            list.first()
        )
    }

    @Test
    fun `fallbackDeletions returns empty for out of scope host`() {
        assertTrue(
            "越界 host 应返回空列表",
            PluginLoginCookieScope.fallbackDeletions("evil.com", target, "sid").isEmpty()
        )
        assertTrue(
            "空 name 应返回空列表",
            PluginLoginCookieScope.fallbackDeletions("console.bce.baidu.com", target, "  ").isEmpty()
        )
    }
}
