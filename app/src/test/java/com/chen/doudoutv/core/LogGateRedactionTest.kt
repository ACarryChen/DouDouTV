package com.chen.doudoutv.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * LogGate 的脱敏规则。
 *
 * 正式包里直链的 query 一律不能进 logcat：签名、ptoken、api_key 都在 query 上，
 * 一旦泄漏，任何拿到日志的人都能直接播走这个资源。
 */
class LogGateRedactionTest {

    @Test
    fun `signed query never reaches the log`() {
        val out = LogGate.redact(
            "https://cdn.example.com/video/abc.m3u8?sign=deadbeef&ptoken=secret&api_key=k3y"
        )
        assertFalse("query 整段都不该出现: $out", out.contains("sign="))
        assertFalse(out.contains("deadbeef"))
        assertFalse(out.contains("ptoken"))
        assertFalse(out.contains("api_key"))
        assertTrue("host 要保留，否则没法排查: $out", out.contains("host=cdn.example.com"))
    }

    @Test
    fun `url without query keeps host and path tail`() {
        val out = LogGate.redact("https://emby.example.com/Videos/123/stream.mkv")
        assertTrue(out.contains("host=emby.example.com"))
        assertTrue(out.contains("stream.mkv"))
        assertFalse(out.contains("?"))
    }

    @Test
    fun `scheme-less spider address does not crash`() {
        // spider 返回的地址不保证是合法 URL，这里只要求按文本切、不抛异常
        val out = LogGate.redact("quark://abc123?sign=x")
        assertFalse(out.contains("sign=x"))
        assertTrue(out.startsWith("host="))
    }

    @Test
    fun `empty address is safe`() {
        assertEquals("host= …（签名参数已隐去）", LogGate.redact(""))
    }
}