package com.chen.doudoutv.data.tvbox

import org.json.JSONArray
import org.json.JSONObject

/**
 * playerContent 的纯解析层：不碰 Android API、不持有连接、不读全局配置。
 *
 * 之所以从 TvBoxClient 里搬出来：spider 的返回形态千奇百怪（url 可能是数组、
 * header 可能是对象也可能是字符串、错误信息藏在 msg/message 里、skips 单位是秒），
 * 每一条分支都对应过一次线上「点了播放没反应」的排查。这些判断是纯文本处理，
 * 放进单测才能在不连真机、不装 spider 的情况下把回归拦住。
 */
internal object TvBoxPlayerContent {

    /** 跳过区间，单位毫秒（spider 给的是秒，这里统一换算好） */
    data class Skip(val name: String, val fromMs: Long, val toMs: Long)

    /** 解析结果：直链 + 请求头 + 解析标记 + 跳过区间 */
    data class Parsed(
        val url: String,
        val headers: Map<String, String> = emptyMap(),
        val parse: Int = 0,
        val needsWebParse: Boolean = false,
        val skips: List<Skip> = emptyList()
    )

    fun parse(json: String, unwrapProxy: (String) -> String = { it }): Parsed {
        val obj = JSONObject(json)
        val parse = obj.optInt("parse", 0)
        val jx = obj.optInt("jx", 0)
        // 对齐 FongMi UrlAdapter：url 可能是多画质数组，取第一个可播地址
        val rawUrl = when (val u = obj.opt("url")) {
            is JSONArray -> (0 until u.length()).map { u.optString(it) }.firstOrNull { it.isNotBlank() }
            else -> u?.toString()
        }?.takeIf { it.isNotBlank() }
        if (rawUrl == null) {
            val msg = obj.optString("msg").takeIf { it.isNotBlank() }
                ?: obj.optString("message").takeIf { it.isNotBlank() }
                ?: "playerContent 未返回视频地址"
            throw IllegalStateException(msg)
        }
        val headers = parseHeaders(obj.opt("header"))
        // 对齐 FongMi Result.getRealUrl()：playUrl 是拼在地址前面的前缀（代理/鉴权入口）
        val playUrl = obj.optString("playUrl")
        val url = unwrapProxy(if (playUrl.isBlank()) rawUrl else playUrl + rawUrl)
        val needsWebParse = parse == 1 || jx == 1 || isWebAddress(url)
        return Parsed(url, headers, parse, needsWebParse, parseSkipsOf(obj))
    }

    fun parseSkipsOf(obj: JSONObject): List<Skip> {
        val arr = obj.optJSONArray("skips") ?: return emptyList()
        val out = ArrayList<Skip>()
        for (i in 0 until arr.length()) {
            val o = arr.optJSONObject(i) ?: continue
            val from = o.optLong("from", -1L)
            val to = o.optLong("to", -1L)
            if (from < 0 || to <= from) continue
            out.add(Skip(o.optString("name", "片头"), from * 1000L, to * 1000L))
        }
        return out
    }

    fun parseHeaders(headerAny: Any?): Map<String, String> {
        if (headerAny == null) return emptyMap()
        return runCatching {
            val headerObj = when (headerAny) {
                is JSONObject -> headerAny
                is String -> if (headerAny.isNotBlank()) JSONObject(headerAny) else return emptyMap()
                else -> return emptyMap()
            }
            val out = mutableMapOf<String, String>()
            val keys = headerObj.keys()
            while (keys.hasNext()) {
                val k = keys.next()
                out[k] = headerObj.optString(k)
            }
            out
        }.getOrDefault(emptyMap())
    }

    fun isWebAddress(url: String): Boolean {
        val path = url.substringBefore('?').substringBefore('#').lowercase()
        return path.endsWith(".html") || path.endsWith(".htm") || path.endsWith(".shtml")
    }
}