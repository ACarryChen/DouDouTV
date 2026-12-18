package com.chen.doudoutv.data.tvbox

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * playerContent 的解析约定。
 *
 * 这些用例全部来自真实 spider 的返回形态：url 可能是数组、header 可能是对象也可能是
 * 字符串、失败时把原因写在 msg/message 里、skips 的单位是秒。任何一条改坏，用户
 * 看到的就是「点了播放没反应」，而且只有真机能复现——所以放在这里守住。
 */
class TvBoxPlayerContentTest {

    @Test
    fun `plain direct url stays untouched`() {
        val out = TvBoxPlayerContent.parse(
            """{"parse":0,"url":"https://cdn.example.com/a.m3u8"}"""
        )
        assertEquals("https://cdn.example.com/a.m3u8", out.url)
        assertEquals(0, out.parse)
        assertFalse(out.needsWebParse)
        assertTrue(out.headers.isEmpty())
        assertTrue(out.skips.isEmpty())
    }

    @Test
    fun `url array picks the first playable address`() {
        val out = TvBoxPlayerContent.parse(
            """{"url":["","https://a.example.com/1.m3u8","https://a.example.com/2.m3u8"]}"""
        )
        assertEquals("https://a.example.com/1.m3u8", out.url)
    }

    @Test
    fun `playUrl prefix is concatenated like FongMi`() {
        val out = TvBoxPlayerContent.parse(
            """{"url":"https://cdn.example.com/a.mp4","playUrl":"https://proxy.example.com/go?u="}"""
        )
        assertEquals("https://proxy.example.com/go?u=https://cdn.example.com/a.mp4", out.url)
    }

    @Test
    fun `missing url surfaces spider message`() {
        val e = assertThrows(IllegalStateException::class.java) {
            TvBoxPlayerContent.parse("""{"list":[],"msg":"[quark] 还没有配置夸克 Cookie","parse":0}""")
        }
        assertEquals("[quark] 还没有配置夸克 Cookie", e.message)
    }

    @Test
    fun `message field is used when msg is absent`() {
        val e = assertThrows(IllegalStateException::class.java) {
            TvBoxPlayerContent.parse("""{"message":"线路已失效"}""")
        }
        assertEquals("线路已失效", e.message)
    }

    @Test
    fun `empty url falls back to a readable error`() {
        val e = assertThrows(IllegalStateException::class.java) {
            TvBoxPlayerContent.parse("""{"url":"   "}""")
        }
        assertTrue(e.message!!.isNotBlank())
    }

    @Test
    fun `header as json string is parsed`() {
        val out = TvBoxPlayerContent.parse(
            """{"url":"https://cdn.example.com/a.mp4","header":"{\"Cookie\":\"sid=1\",\"Referer\":\"https://x\"}"}"""
        )
        assertEquals("sid=1", out.headers["Cookie"])
        assertEquals("https://x", out.headers["Referer"])
    }

    @Test
    fun `header as json object is parsed`() {
        val out = TvBoxPlayerContent.parse(
            """{"url":"https://cdn.example.com/a.mp4","header":{"User-Agent":"okhttp","Cookie":"sid=2"}}"""
        )
        assertEquals("okhttp", out.headers["User-Agent"])
        assertEquals("sid=2", out.headers["Cookie"])
    }

    @Test
    fun `broken header does not kill playback`() {
        val out = TvBoxPlayerContent.parse(
            """{"url":"https://cdn.example.com/a.mp4","header":"not-a-json"}"""
        )
        assertTrue(out.headers.isEmpty())
        assertEquals("https://cdn.example.com/a.mp4", out.url)
    }

    @Test
    fun `parse flag marks the url as needing web parsing`() {
        assertTrue(TvBoxPlayerContent.parse("""{"parse":1,"url":"https://v.qq.com/x/cover/1"}""").needsWebParse)
        assertTrue(TvBoxPlayerContent.parse("""{"jx":1,"url":"https://v.qq.com/x/cover/1"}""").needsWebParse)
    }

    @Test
    fun `html address is treated as a web page`() {
        assertTrue(TvBoxPlayerContent.isWebAddress("https://a.example.com/play/index.HTML?x=1"))
        assertTrue(TvBoxPlayerContent.isWebAddress("https://a.example.com/p.shtml#t"))
        assertFalse(TvBoxPlayerContent.isWebAddress("https://a.example.com/a.m3u8"))
    }

    @Test
    fun `skips are converted from seconds to milliseconds`() {
        val out = TvBoxPlayerContent.parse(
            """{"url":"https://cdn.example.com/a.mp4","skips":[{"name":"片头","from":0,"to":90},{"name":"片尾","from":2400,"to":2520}]}"""
        )
        assertEquals(2, out.skips.size)
        assertEquals("片头", out.skips[0].name)
        assertEquals(0L, out.skips[0].fromMs)
        assertEquals(90_000L, out.skips[0].toMs)
        assertEquals(2_520_000L, out.skips[1].toMs)
    }

    @Test
    fun `invalid skips are dropped`() {
        val out = TvBoxPlayerContent.parse(
            """{"url":"https://cdn.example.com/a.mp4","skips":[{"from":10,"to":5},{"from":-1,"to":30},{"from":0,"to":0}]}"""
        )
        assertTrue(out.skips.isEmpty())
    }

    @Test
    fun `skip without name gets a default label`() {
        val out = TvBoxPlayerContent.parse(
            """{"url":"https://cdn.example.com/a.mp4","skips":[{"from":0,"to":60}]}"""
        )
        assertEquals(1, out.skips.size)
        assertTrue(out.skips[0].name.isNotBlank())
    }

    @Test
    fun `proxy unwrap hook is applied to the final url`() {
        var seen: String? = null
        val out = TvBoxPlayerContent.parse(
            """{"url":"http://127.0.0.1:9978/proxy?url=https://cdn.example.com/a.mp4"}"""
        ) { raw ->
            seen = raw
            "https://cdn.example.com/a.mp4"
        }
        assertEquals("https://cdn.example.com/a.mp4", out.url)
        assertTrue(seen!!.startsWith("http://127.0.0.1:9978/proxy"))
    }
}