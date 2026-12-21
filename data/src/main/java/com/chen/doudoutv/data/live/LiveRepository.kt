package com.chen.doudoutv.data.live

import com.fongmi.android.tv.api.LiveApi
import com.fongmi.android.tv.api.parser.LiveParser
import com.fongmi.android.tv.bean.Channel
import com.fongmi.android.tv.bean.Group
import com.fongmi.android.tv.bean.Live
import okhttp3.OkHttpClient
import okhttp3.Request
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit

/**
 * 直播数据仓库：底层复用 FongMi LiveApi/LiveParser，但【清单下载】自己管超时。
 *
 * 为什么不直接用 FongMi 的 OkHttp.client()？
 *   它只有 connectTimeout=30s + readTimeout=30s，没有 callTimeout。
 *   withTimeoutOrNull(8s) 对 OkHttp Call.execute() 完全无效——协程 cancel 穿不透阻塞调用，
 *   于是用户看到「直播页转几十秒才弹源选择器」：OkHttp 等满 connectTimeout(30s) + readTimeout(30s)
 *   才真正返回，期间 Dispatchers.IO 线程池被占着，后续请求排队。
 *
 * 缓存策略（对齐 FongMi LiveConfig 单例字段缓存）：
 *   · 每次 parse() 先查内存缓存，命中且 TTL 内直接返回
 *   · 未命中 → 自己的 OkHttpClient（callTimeout=6s）拉清单 + LiveApi.parse 解析 → 写入缓存
 *   · TTL = 2 小时：清单频道一天内稳定，2h 覆盖切源 / 重进页 / 后台恢复
 *   · 主动刷新：clearCache(url) 立即失效
 */
object LiveRepository {

    private data class CacheEntry(val live: Live, val ts: Long)

    private fun cacheKey(url: String, spider: String) = "$url|$spider"

    /** 内存缓存（和 FongMi LiveConfig.lives 字段性质相同） */
    private val cache = ConcurrentHashMap<String, CacheEntry>()

    /** 缓存有效期：2 小时 */
    private const val TTL_MS = 2 * 60 * 60 * 1000L

    /**
     * 清单下载专用 OkHttpClient：callTimeout=6s 硬上限，
     * 比 FongMi OkHttp.client() 的 connectTimeout(30s)+readTimeout(30s) 严格得多。
     *
     * callTimeout 是 OkHttp 8.4+ 的硬超时——覆盖 DNS → 建连 → 发送 → 全部读完，
     * 到点直接 shutdown connection，底层中断阻塞的 Call.execute()。
     * 这样清单源站失效时 6s 必然返回，不会让 UI 转几十秒。
     */
    private val listClient: OkHttpClient by lazy {
        OkHttpClient.Builder()
            .connectTimeout(3, TimeUnit.SECONDS)
            .readTimeout(3, TimeUnit.SECONDS)
            .callTimeout(6, TimeUnit.SECONDS)   // 硬上限：到点直接打断 Call.execute()
            .followRedirects(true)
            .followSslRedirects(true)
            .build()
    }

    fun isCached(url: String, spider: String = ""): Boolean {
        val entry = cache[cacheKey(url, spider)] ?: return false
        if (System.currentTimeMillis() - entry.ts > TTL_MS) {
            cache.remove(cacheKey(url, spider))
            return false
        }
        return entry.live.groups.any { it.channel.isNotEmpty() }
    }

    fun clearCache(url: String? = null, spider: String = "") {
        if (url == null) cache.clear()
        else cache.remove(cacheKey(url, spider))
    }

    /**
     * 从一个直播源 URL 解析出完整的 Live 对象（包含所有 Group + Channel）。
     *
     * 流程：
     *   1. 查内存缓存 → 命中 TTL 内直接返回（主查，不切 IO）
     *   2. 未命中 → 自己的 listClient.callTimeout=6s 拉清单文本
     *   3. LiveApi.parse 解析 m3u8/txt/json 结构
     *   4. 空分组 → 视为失败抛异常
     *   5. 写入缓存 + 返回
     */
    suspend fun parse(url: String, spider: String = ""): Live {
        val key = cacheKey(url, spider)
        val now = System.currentTimeMillis()

        // 缓存命中：主线程查 ConcurrentHashMap，不切 IO
        cache[key]?.let { entry ->
            if (now - entry.ts <= TTL_MS && entry.live.groups.any { it.channel.isNotEmpty() }) {
                return entry.live
            }
            cache.remove(key)
        }

        // 未命中：自己拉清单 + 解析 + 重试
        return kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
            val live = runCatching {
                parseFromNetwork(url, spider)
            }.getOrElse { firstErr ->
                // 第一次失败 → 500ms 后重试一次（OkHttp callTimeout=6s 已兜底，这里只兜偶发网络抖动）
                kotlinx.coroutines.delay(500)
                try {
                    parseFromNetwork(url, spider)
                } catch (_: Exception) {
                    throw firstErr
                }
            }
            cache[key] = CacheEntry(live, System.currentTimeMillis())
            live
        }
    }

    /**
     * 下载清单文本 + LiveApi.parse 解析。
     *
     * 分两条路径：
     *   · spider 不为空 → TVBox spider liveContent()（走 FongMi OkHttp，无法替换；
     *     但 LiveApi.parse 内部 LiveParser.start 会先检查 live.groups 是否为空，
     *     spider 路径 live 有 api/jar/url，会调 spider.liveContent 拿文本后解析）
     *   · 纯 URL        → 自己的 listClient（callTimeout=6s）拉清单文本，
     *     直接喂给 LiveParser.text() 解析，完全绕开 FongMi OkHttp.client()
     */
    private fun parseFromNetwork(url: String, spider: String): Live {
        val live = if (spider.isNotBlank()) {
            Live().apply {
                name = "TVBox"
                api = spider
                jar = spider
                this.url = url
            }
        } else {
            Live("Custom", url)
        }

        if (spider.isNotBlank()) {
            // TVBox spider 路径：走 LiveApi.parse，内部 LiveParser.start → spider.liveContent()
            LiveApi.parse(live)
        } else {
            // 纯 URL：自己拉清单文本（callTimeout=6s 硬上限），直接喂给 LiveParser.text 解析
            val text = downloadListText(url)
            LiveParser.text(live, text)
        }

        if (live.groups.isEmpty()) error("直播源不可用，没有解析到任何频道")
        return live
    }

    /**
     * 自己拉清单文本：callTimeout=6s 硬上限。
     * 成功返回文本，失败抛异常让上层 retry/降级处理。
     */
    private fun downloadListText(url: String): String {
        val request = Request.Builder().url(url).build()
        listClient.newCall(request).execute().use { response ->
            if (!response.isSuccessful) error("HTTP ${response.code}")
            return response.body?.string() ?: error("空响应")
        }
    }

    fun stats(live: Live): Pair<Int, Int> {
        val groups = live.groups
        val channels = groups.sumOf { it.channel.size }
        return groups.size to channels
    }

    fun merge(lives: List<Live>): Live? {
        val merged = Live("Live", "")
        for (live in lives) {
            for (g in live.groups) {
                if (g.channel.isEmpty()) continue
                val target = merged.groups.find { it.name == g.name }
                    ?: Group(g.name).also { merged.groups.add(it) }
                for (ch in g.channel) target.add(ch)
            }
        }
        return merged.takeIf { merged.groups.any { it.channel.isNotEmpty() } }
    }
}

fun Live.allGroups(): List<Group> = groups.filter { it.channel.isNotEmpty() }

fun Group.allChannels(): List<Channel> = channel
