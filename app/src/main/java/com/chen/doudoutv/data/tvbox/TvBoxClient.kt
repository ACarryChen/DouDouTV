package com.chen.doudoutv.data.tvbox

import android.content.Context
import android.util.Log
import com.chen.doudoutv.core.LogGate
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONArray
import org.json.JSONObject
import java.util.concurrent.TimeUnit

/**
 * TVBox 客户端。
 *
 * 只处理 TVBox 配置 JSON（形如 {"sites":[...],"spider":"..."}）里的
 * type=3 Spider 爬虫站点：爬虫逻辑封装在 spider JAR 里，运行时由 [SpiderLoader]
 * DexClassLoader 加载 + 反射调用 Spider 基类的标准方法（homeContent /
 * categoryContent / searchContent / detailContent / playerContent）。
 */
class TvBoxClient(
    endpoint: String,
    context: Context? = null
) {

    /** 用户可能只填了 192.168.1.2:8080 或 example.com/api.php/provide/vod/，这里自动补协议 */
    private val base: String = normalizeEndpoint(endpoint)

    /**
     * 全局共享的 HTTP 客户端。
     * 之前每个 TvBoxClient 都 new 一个 OkHttpClient，而 Repository 每次操作（切线路、拉分类、
     * 开详情）都会 new TvBoxClient —— 等于每条请求都重新建连接池/线程池、重新 TCP+TLS 握手。
     * 改成进程级单例后，配置下载也能复用连接。
     */
    private val http: OkHttpClient = sharedHttp

    /** 判定构建类型用（见 [com.chen.doudoutv.core.LogGate]），只保留 applicationContext */
    private val appContext: Context? = context?.applicationContext.also {
        Companion.appContext = it
    }

    /** Spider 加载器（type 3 需要 Android Context；进程级单例，整个 App 只初始化一次） */
    private val spiderLoader: SpiderLoader? = context?.applicationContext?.let {
        SpiderLoader.init(it)
        SpiderLoader
    }

    /** 配置根级别的 spider URL（type 3 共用同一个 JAR） */
    private var configSpiderUrl: String = ""

    /** type 3 spider 站点列表 */
    private var spiderSites: List<SpiderSite> = emptyList()

    /** 解析并缓存好的站点（线路）列表，供 UI 展示线路切换 */
    private var cachedSites: List<TvBoxSite>? = null

    data class Vod(
        val vodId: String,
        val name: String,
        val pic: String,
        val remarks: String,
        val year: Int,
        val area: String,
        val typeName: String,
        val content: String,
        val score: Double,
        /** vod_actor 原文：逗号/顿号分隔的姓名，协议不含演员头像 */
        val actors: String = "",
        /** vod_director 原文，同上 */
        val directors: String = "",
        /** 来自 TVBox 配置时，标记所属站点，保证 remoteId 不冲突 */
        val siteKey: String = "",
        val siteName: String = "",
        /** CatVod 目录入口标记：folder/cate/type_flag=1 */
        val isFolder: Boolean = false,
        /** 解析后的播放源列表：源名 → 剧集列表 */
        var playSources: List<PlaySource> = emptyList()
    )

    data class PlaySource(val name: String, val episodes: List<Episode>)
    data class Episode(val name: String, val url: String)

    /**
     * 站点信息（线路）。由 [availableSites] 从 TVBox 配置解析后暴露给 UI 做线路切换。
     */
    data class TvBoxSite(
        val key: String,
        val name: String,
        val api: String = "",
        val ext: Any? = null,
        /** 配置 searchable：1 参与搜索（缺省），0/2 不参与 */
        val searchable: Boolean = true,
        /** 配置 quickSearch：1 支持快速搜索（缺省），0 不支持 */
        val quickSearch: Boolean = true
    )

    /**
     * 站点首页结果。对应 TVBox spider homeContent 的标准结构：
     *   {"class":[{type_id,type_name}...], "filters":{...}, "list":[{vod_id,...}...]}
     * 注意：很多 4K / 网盘类线路首页 list 为空、只有 class —— 这时分类就是全部内容入口，
     * 不能把「list 空」当成站点失败。
     */
    data class SiteHomeResult(
        val vods: List<Vod>,
        val categories: List<CatVodResultParser.ClassItem> = emptyList(),
        /** 源站下发的筛选条件（typeId → 组列表）；空表示该线路不支持筛选 */
        val filters: Map<String, List<CatVodResultParser.FilterGroup>> = emptyMap()
    )

    private data class SpiderSite(
        val key: String,
        val name: String,
        val api: String,
        val ext: Any?,
        val searchable: Boolean = true,
        val quickSearch: Boolean = true,
        /** 站点级请求头（UA/Referer 等），解析结果没有同名头时兜底合并（对齐 FongMi SiteApi） */
        val header: Map<String, String> = emptyMap()
    )

    companion object {
        /** 默认 UA：部分采集站按 UA 区分线路/限速 */
        private const val DEFAULT_UA = "okhttp/3.12.0"

        /** 配置缓存有效期：10 分钟。配置只在用户新增/修改/删除来源时才变化 */
        private const val CONFIG_TTL_MS = 10 * 60 * 1000L

        /** 进程级共享 HTTP 客户端（连接池复用，避免每次操作重新握手） */
        private val sharedHttp = OkHttpClient.Builder()
            .connectTimeout(10, TimeUnit.SECONDS)
            .readTimeout(20, TimeUnit.SECONDS)
            .callTimeout(25, TimeUnit.SECONDS)
            .build()

        private data class ConfigEntry(val json: JSONObject, val at: Long)
        private val configCache = java.util.concurrent.ConcurrentHashMap<String, ConfigEntry>()
        private val siteListCache = java.util.concurrent.ConcurrentHashMap<String, List<TvBoxSite>>()

        /**
         * 配置地址 → spider 包地址（进程级）。
         * 播放页每次都是 new TvBoxClient，实例里没有配置信息；有了这张表，
         * 冷启动播放直链时不用先下载整份配置就能判断 spider 是否已加载。
         */
        private val spiderUrlByBase = java.util.concurrent.ConcurrentHashMap<String, String>()

        /** 直链解析超时：超过就回退原地址，不让慢 spider 拖住本来就能播的直链 */
        private const val DIRECT_RESOLVE_TIMEOUT_MS = 8_000L

        /** 首页 homeContent 为空时的一次短暂重试间隔：壳 Init 已完成，不需要 2s/4s/8s 三轮等待 */
        private const val HOME_RETRY_DELAY_MS = 1_500L

        /** 直链解析的独立协程作用域：超时后可以不等待阻塞中的反射调用直接返回 */
        private val directCallScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

        /**
         * 网盘分享页 + CDN 直链域名：
         * - 分享页（pan.quark.cn / alipan.com / pan.baidu.com 等）：必须 spider 解析拿真实播放地址
         * - CDN 直链（quarkcdn.com / baidupcs.com 等）：源站有时直接返回解析后的直链，
         *   但网盘直链有效期极短（夸克几小时、阿里 48h），过期就是 404，
         *   所以也要当成「非永久直链」处理：每次播放前走 refreshCloudShareUris 重新拉详情
         *   拿新分享页 → spider 重新解析出新直链。
         */
        private val CLOUD_SHARE_HOSTS = listOf(
            // 分享页域名
            "pan.quark.cn", "my.quark.cn", "drive.uc.cn",
            "alipan.com", "pan.baidu.com", "yun.baidu.com", "pan.xunlei.com",
            // CDN 直链域名（解析后返回的 mp4 托管域名）
            "quarkcdn.com", "alipanfs.net", "baidupcs.com",
            "bcebos.com", "xunleivip.com", "uculive.com"
        )

        /** 是否网盘分享页 URL（http(s) 且 host 命中网盘域名）：是 http 但不是直链 */
        fun isCloudShareUrl(url: String): Boolean {
            val lower = url.lowercase()
            if (!lower.startsWith("http://") && !lower.startsWith("https://")) return false
            val host = lower.substringAfter("://").substringBefore("/")
            return CLOUD_SHARE_HOSTS.any { host == it || host.endsWith(".$it") }
        }

        /** 地址归一化：补协议 + 中文域名转 punycode */
        internal fun normalizeEndpoint(raw: String): String =
            toPunycode(
                raw.trim().let {
                    if (it.startsWith("http://", true) || it.startsWith("https://", true)) it else "http://$it"
                }
            )

        /** 来源新增/修改/删除后清掉缓存，下次重新拉配置 */
        /** live 配置解析缓存命中后自动回填到 LiveSourcePrefs 需要的全局 context */
        private var appContext: Context? = null

        fun invalidateConfig(endpoint: String) {
            val key = normalizeEndpoint(endpoint)
            configCache.remove(key)
            siteListCache.remove(key)
            spiderUrlByBase.remove(key)
        }

        /**
         * 整份配置 JSON（进程级缓存，带 TTL）。
         * 之前 homeContent / availableSites / detail / resolvePlayUrl 每处都重新下载一次整包配置，
         * 多仓配置动辄几百 KB~几 MB，在电视上一次解析就是几百毫秒起步。
         */
        private fun configOf(base: String): JSONObject? {
            configCache[base]?.let {
                if (System.currentTimeMillis() - it.at < CONFIG_TTL_MS) return it.json
            }
            val json = fetchRaw(base) ?: return null
            configCache[base] = ConfigEntry(json, System.currentTimeMillis())
            // 自动提取配置里的 live 字段 —— 有就存到 LiveSourcePrefs（用户没手动配过直播源时自动生效）
            liveUrlOf(json)?.let { liveUrl ->
                appContext?.let { ctx ->
                    com.chen.doudoutv.core.LiveSourcePrefs.saveTvBoxLiveUrl(ctx, liveUrl)
                }
            }
            return json
        }

        /**
         * 从 TVBox 配置里挖直播源地址。
         * 支持两种常见写法："live": "http://.../live.txt" 和 "live": {"url":"...","api":"...","jar":"..."}。
         * 直播页首次进入时主动调它（配置缓存命中也能拿），不依赖配置下载时机。
         */
        fun extractLive(endpoint: String): String? = extractLives(endpoint).firstOrNull()

        /**
         * live 字段里的全部直播地址。
         * 三种常见写法都吃："live": "http://.../live.txt"、"live": {"url":"..."}、
         * "live": ["http://a.txt","http://b.txt",...]（数组里多个源全取出，不再只认第一个）。
         */
        fun extractLives(endpoint: String): List<String> = extractLiveEntries(endpoint).map { it.second }

        /**
         * 直播源条目（名称, 地址），覆盖两种配置形态：
         * - `live` 字段：字符串 / {"url"} / 数组（无名字，统一叫「TVBox 直播」）
         * - 顶层 `lives` 数组：TVBox 标准写法 [{"name":"xx","type":1,"url":"..."}]，带各自名字
         */
        fun extractLiveEntries(endpoint: String): List<Pair<String, String>> =
            runCatching { configOf(normalizeEndpoint(endpoint)) }.getOrNull()?.let { json ->
                val fromLive = liveUrlsOf(json).map { "TVBox 直播" to it }
                val fromLives = optLives(json)
                (fromLive + fromLives).distinctBy { it.second }
            } ?: emptyList()

        /** 顶层 lives 数组：[{name, type, url}] —— TVBox 标准的直播列表写法 */
        private fun optLives(json: JSONObject): List<Pair<String, String>> {
            val lives = json.opt("lives") ?: return emptyList()
            if (lives !is JSONArray) return emptyList()
            return (0 until lives.length()).mapNotNull { i ->
                val item = lives.opt(i) as? JSONObject ?: return@mapNotNull null
                val url = item.optString("url").trim().takeIf { it.isNotBlank() } ?: return@mapNotNull null
                val name = item.optString("name").trim().takeIf { it.isNotBlank() } ?: "TVBox 直播"
                name to url
            }
        }

        /** live 字段 → 纯地址；字符串直接用，对象取 url 子字段 */
        private fun liveUrlOf(json: JSONObject): String? = liveUrlsOf(json).firstOrNull()

        /** live 字段 → 全部纯地址（String / JSONObject / JSONArray 三种形态） */
        private fun liveUrlsOf(json: JSONObject): List<String> = when (val live = json.opt("live")) {
            is String -> listOfNotNull(live.trim().takeIf { it.isNotBlank() })
            is JSONObject -> listOfNotNull(live.optString("url").trim().takeIf { it.isNotBlank() })
            is JSONArray -> (0 until live.length()).mapNotNull { i ->
                when (val v = live.opt(i)) {
                    is String -> v.trim().takeIf { it.isNotBlank() }
                    is JSONObject -> v.optString("url").trim().takeIf { it.isNotBlank() }
                    else -> null
                }
            }
            else -> emptyList()
        }

        private fun fetchRaw(url: String): JSONObject? = runCatching {
            val request = Request.Builder()
                .url(url)
                .header("User-Agent", DEFAULT_UA)
                .get()
                .build()
            sharedHttp.newCall(request).execute().use { response ->
                val body = response.body?.string().orEmpty()
                if (body.isBlank()) null else parseConfigJson(body)
            }
        }.getOrNull()

        /**
         * 中文域名（IDN）→ punycode。
         * 饭太硬等源常是中文域名（如 www.饭太硬.cc），OkHttp 无法解析中文 host，
         * 直接请求还会被服务器以 400 拒绝。这里把 host 段转成 xn-- 编码。
         */
        fun toPunycode(raw: String): String {
            val url = raw.trim()
            if (url.isBlank()) return url
            return try {
                val uri = java.net.URI(url)
                val host = uri.host ?: return url
                val ascii = java.net.IDN.toASCII(host)
                if (ascii == host) url
                else {
                    // 只替换 host 段：重新拼 scheme://asciiHost[:port]/path[?query]
                    val scheme = uri.scheme + "://"
                    val port = uri.port.takeIf { it > 0 }?.let { ":$it" }.orEmpty()
                    val rest = url.substringAfter(host).let { r ->
                        val slash = r.indexOf('/')
                        if (slash >= 0) r.substring(slash) else ""
                    }
                    scheme + ascii + port + rest
                }
            } catch (e: Exception) {
                url
            }
        }

        /**
         * 反爬伪装响应解析。
         * 饭太硬等源对 okhttp UA 返回 JPEG 图片，图片末尾（FFD9 之后）嵌入
         * Base64 编码的 TVBox 配置 JSON。此函数从图片字节里提取并解码。
         * 若 body 本身是合法 JSON 则直接解析。
         */
        fun parseConfigJson(body: String): JSONObject? {
            // 直接就是 JSON
            runCatching { return JSONObject(body) }.getOrNull()

            // 伪装：JPEG/BMP 图片末尾嵌入 Base64。Base64 解码后可能是明文 JSON
            // 或 gzip/zlib 压缩的 JSON（饭太硬当前是明文 base64）。
            val b64Candidate = extractBase64FromBinary(body)
            if (b64Candidate != null) {
                runCatching {
                    val bytes = android.util.Base64.decode(b64Candidate, android.util.Base64.DEFAULT)
                    // 先试明文
                    runCatching { JSONObject(String(bytes, Charsets.UTF_8)) }.getOrNull()?.let { return it }
                    // 再试 gzip
                    runCatching {
                        val gz = java.util.zip.GZIPInputStream(bytes.inputStream()).readBytes()
                        JSONObject(String(gz, Charsets.UTF_8))
                    }.getOrNull()?.let { return it }
                    // 最后试 zlib
                    runCatching {
                        val inflater = java.util.zip.Inflater()
                        val out = java.io.ByteArrayOutputStream()
                        val inflaterStream = java.util.zip.InflaterInputStream(bytes.inputStream(), inflater)
                        inflaterStream.copyTo(out)
                        JSONObject(String(out.toByteArray(), Charsets.UTF_8))
                    }.getOrNull()?.let { return it }
                }
            }
            return null
        }

        /** 从二进制文本里提取最长的 Base64 片段（图片元数据里的杂字符会被过滤掉） */
        private fun extractBase64FromBinary(text: String): String? {
            // 用正则找连续 base64 字符段（长度 >= 64 才可能是真 payload）
            val matcher = Regex("[A-Za-z0-9+/]{32,}={0,2}").findAll(text)
            var best: String? = null
            for (m in matcher) {
                val candidate = m.value
                if (best == null || candidate.length > best.length) best = candidate
            }
            return best
        }

        /** CatVodResultParser 可调用的 URL 归一化（顶级函数，无 origin 上下文做相对 → 绝对转换） */
        internal fun AbsoluteUrl(raw: String): String {
            val url = raw.trim()
            return when {
                url.isBlank() -> ""
                url.startsWith("http://") || url.startsWith("https://") -> url
                url.startsWith("//") -> "https:$url"
                else -> url
            }
        }
    }

    // ---------- HTTP ----------

    /** 当前地址的整份配置（进程级缓存，10 分钟内只下载解析一次） */
    private fun baseConfig(): JSONObject? = configOf(base)

    /**
     * 首页列表：从 TVBox 配置的 spider 站点聚合第一页内容。
     */
    suspend fun homeContent(limit: Int = 100): List<Vod> = withContext(Dispatchers.IO) {
        val configRoot = baseConfig()?.takeIf { it.has("sites") } ?: return@withContext emptyList()
        val spSites = parseSpiderSites(configRoot)
        if (spSites.isEmpty()) return@withContext emptyList()

        rememberSpiderUrl(configRoot.optString("spider"))
        if (configSpiderUrl.isBlank()) {
            throw IllegalStateException("TVBox 配置缺少 spider 字段，无法加载爬虫")
        }
        spiderSites = spSites
        if (spiderLoader == null) return@withContext emptyList()

        val merged = LinkedHashMap<String, Vod>()
        loadSpiderHome(spSites, merged)
        merged.values.take(limit).toList()
    }

    /**
     * 只把 spider 包准备到能调用（JAR 落盘 → 壳 Init → 起本地代理），不请求任何站点数据。
     *
     * 加密壳的 Init 是纯本地计算（实测电视上要二十多秒），首页/分类/详情都得先过这一步。
     * 放在刷新链路里等 = 用户白等一轮，所以给启动预热用：跑完后 SpiderLoader 的进程级缓存命中，
     * 后续 homeContent / detail 直接复用，不会再触发一次壳初始化。
     */
    suspend fun prepareSpider(): Boolean = withContext(Dispatchers.IO) {
        val loader = spiderLoader ?: return@withContext false
        if (configSpiderUrl.isBlank()) {
            val root = baseConfig() ?: return@withContext false
            rememberSpiderUrl(root.optString("spider"))
        }
        if (configSpiderUrl.isBlank()) return@withContext false
        runCatching { loader.ensureLoaded(configSpiderUrl) }.isSuccess
    }

    /**
     * 当前配置的 spider 站点（线路）列表。
     * 结果缓存，重复调用不会重复请求。
     */
    suspend fun availableSites(): List<TvBoxSite> = withContext(Dispatchers.IO) {
        cachedSites?.let { return@withContext it }
        siteListCache[base]?.let { cachedSites = it; return@withContext it }
        val raw = baseConfig()
            ?: throw IllegalStateException("无法下载 TVBox 配置，请检查地址与网络")
        val sites = parseSpiderSites(raw).map {
            TvBoxSite(it.key, it.name, it.api, it.ext, it.searchable, it.quickSearch)
        }
        if (sites.isEmpty()) {
            throw IllegalStateException("配置里没有可用的 spider 站点（需要 spider 字段与 type=3 站点）")
        }
        cachedSites = sites
        siteListCache[base] = sites
        sites
    }

    /**
     * 只拉某个站点（线路）的首页列表。
     * 用户切换线路时按需调用，避免每次都聚合全部站点。
     * 返回影片列表 + 该线路 homeContent 的分类（class 数组），供 UI 按动态分区展示。
     */
    suspend fun siteHome(site: TvBoxSite, limit: Int = 100): SiteHomeResult = withContext(Dispatchers.IO) {
        if (configSpiderUrl.isBlank()) {
            rememberSpiderUrl(baseConfig()?.optString("spider").orEmpty())
        }
        if (configSpiderUrl.isBlank()) {
            throw IllegalStateException("TVBox 配置缺少 spider 字段，无法加载爬虫")
        }
        val merged = LinkedHashMap<String, Vod>()
        val homeData = try {
            loadSpiderHome(
                listOf(SpiderSite(site.key, site.name, site.api, site.ext, site.searchable, site.quickSearch)),
                merged,
                // 单线路首页（双端轮播的数据源）：推荐位优先，对齐 FongMi 的合并口径
                preferHomeVideo = true
            )
        } catch (e: Exception) {
            // 不再吞异常：把壳初始化/爬虫调用的真实原因透出到 UI（否则切线路静默失败、内容不变）
            throw IllegalStateException("站点「${site.name}」爬取失败：${e.message ?: e.javaClass.simpleName}")
        }
        SiteHomeResult(merged.values.take(limit).toList(), homeData.categories, homeData.filters)
    }

    /**
     * 站点分类内容（对应 TVBox 点分类后调 categoryContent 的分页）。
     * [extend] 为筛选面板选中值（组 key → 取值 v），空则等同不带筛选。
     */
    suspend fun categoryContent(
        site: TvBoxSite,
        typeId: String,
        page: Int = 1,
        extend: Map<String, String> = emptyMap()
    ): List<Vod> =
        withContext(Dispatchers.IO) {
            val loader = spiderLoader ?: return@withContext emptyList()
            if (configSpiderUrl.isBlank()) {
                rememberSpiderUrl(baseConfig()?.optString("spider").orEmpty())
            }
            if (configSpiderUrl.isBlank()) return@withContext emptyList()
            val loaderKey = runCatching { loader.ensureLoaded(configSpiderUrl) }.getOrNull()
                ?: return@withContext emptyList()
            val proxy = loader.getSpider(loaderKey, site.api, site.ext) ?: return@withContext emptyList()
            val json = proxy.categoryContent(
                typeId, page.toString(), filter = true,
                extend = if (extend.isEmpty()) null else extend
            )
                ?: return@withContext emptyList()
            CatVodResultParser.parseVodList(json, site.key, site.name)
        }

    /**
     * 分类列表（聚合网盘源专用）。某些聚合源（觅盘/盘搜等）的 searchContent 返回
     * vodId=quark/xunlei/alixxx 这类网盘类型入口而非真实影片，点进详情页 detailContent
     * 返回空。此时用这个方法调 categoryContent，typeId 就是那个分类入口 vodId，
     * spider 会返回该网盘类型下的真实影片列表（vodId 是网盘分享页 URL）。
     */
    suspend fun categoryList(
        siteKey: String,
        typeId: String,
        page: Int = 1
    ): List<Vod> = withContext(Dispatchers.IO) {
        val root = baseConfig()
        val spSites = root?.let { parseSpiderSites(it) } ?: spiderSites
        if (spSites.isEmpty()) return@withContext emptyList()
        val cleanKey = siteKey.replace(":", "")
        val site = spSites.firstOrNull { cleanKey.isBlank() || it.key == cleanKey || it.key.startsWith(cleanKey) || cleanKey.startsWith(it.key) }
            ?: return@withContext emptyList()
        categoryContent(
            TvBoxSite(site.key, site.name, site.api, site.ext, site.searchable, site.quickSearch),
            typeId, page
        )
    }

    /**
     * 远程搜索：调 Spider 的 searchContent 接口，直接在源站搜索。
     * 跟本地 DB 搜索互补——本地搜已入库的，远程搜配置里的 spider 站点。
     *
     * @param site 目标站点
     * @param keyword 关键词（支持中文片名/演员/题材，也支持拼音首字母但 Guard 内部不一定认）
     * @param quick 是否快速搜索（CatVod 协议语义，true 时 Guard 可能只返回前 10 条）
     */
    suspend fun search(site: TvBoxSite, keyword: String, quick: Boolean = false): List<Vod> =
        withContext(Dispatchers.IO) {
            val kw = keyword.trim()
            if (kw.isBlank()) return@withContext emptyList()
            val loader = spiderLoader ?: return@withContext emptyList()
            if (configSpiderUrl.isBlank()) {
                rememberSpiderUrl(baseConfig()?.optString("spider").orEmpty())
            }
            if (configSpiderUrl.isBlank()) return@withContext emptyList()
            // 关键：只查缓存，不调 ensureLoaded（那会触发 Go 代理初始化）
            val loaderKey = loader.cachedLoaderKeyOrNull(configSpiderUrl)
                ?: return@withContext emptyList()
            val proxy = loader.getSpider(loaderKey, site.api, site.ext)
                ?: return@withContext emptyList()
            val json = runCatching { proxy.searchContent(kw, quick) }.getOrNull()
                ?: return@withContext emptyList()
            CatVodResultParser.parseVodList(json, site.key, site.name)
        }

    /** 单线路 homeContent 聚合结果：分类 + 筛选条件 */
    private data class SpiderHomeData(
        val categories: List<CatVodResultParser.ClassItem>,
        val filters: Map<String, List<CatVodResultParser.FilterGroup>>
    )

    /** type 3 spider 站点首页聚合；返回各站点 homeContent 的 class（分类）与 filters（筛选）。
     *  [preferHomeVideo] 为 true 时（对齐 FongMi SiteApi.homeContent 的合并口径），
     *  每个站点会再调一次 spider 的 homeVideoContent（推荐位），返回非空就覆盖
     *  homeContent 的影片列表；class/filters 始终取自 homeContent。 */
    private suspend fun loadSpiderHome(
        sites: List<SpiderSite>,
        merged: LinkedHashMap<String, Vod>,
        preferHomeVideo: Boolean = false
    ): SpiderHomeData = withContext(Dispatchers.IO) {
        val loader = spiderLoader ?: throw IllegalStateException("缺少 Android Context，无法加载爬虫")
        val loaderKey = try {
            loader.ensureLoaded(configSpiderUrl)
        } catch (e: Exception) {
            throw IllegalStateException("加载 spider 包失败：${e.message ?: e.javaClass.simpleName}")
        }

        // 先串行取实例：首次会触发壳内 Guard 初始化，并发创建实例没有收益，还容易压垮 JSVM
        val reasons = ArrayList<String>()
        val proxies = ArrayList<Pair<SpiderSite, SpiderProxy>>()
        for (site in sites.take(4)) {
            val proxy = loader.getSpider(loaderKey, site.api, site.ext) ?: run {
                reasons += "${site.name}: ${loader.lastError}"
                // 爬虫类加载不出来 = 这个 spider 包的解密产物没找到，
                // 后面几个站点用的是同一个 jar、同一份 classpath，必然同样加载不出来。
                // 继续试只是白白重复扫盘 + 建 classloader（每个都要几百毫秒到几秒），
                // 用户看到的就是「加完源一直转圈」。这里直接收手，把真因报上去。
                if (loader.lastError.contains("找不到爬虫类")) {
                    throw IllegalStateException(
                        "该配置的加密壳未能解密，找不到爬虫类（${site.name}）：" +
                            "spider 包解密后没有落盘，站点内容无法加载"
                    )
                }
                null
            } ?: continue
            proxies += site to proxy
        }
        if (proxies.isEmpty()) {
            throw IllegalStateException(
                if (reasons.isEmpty()) "该配置的爬虫站点没有返回任何影片"
                else "爬虫站点均无数据：${reasons.take(3).joinToString("；")}"
            )
        }

        // 站点之间并发请求：原来是串行 + 每站最多 2s/4s/8s 递增重试，
        // 4 个站点最坏要等近一分钟；并发后总耗时约等于最慢的那个站点。
        // 单个站点异常只影响它自己，不取消其他站点的请求。
        val results = coroutineScope {
            proxies.map { (site, proxy) ->
                async {
                    runCatching { fetchSiteHome(site, proxy) }.getOrElse { e ->
                        Log.w("SpiderProxy", "${site.name} homeContent 异常：${e.message}")
                        SiteHomeFetch(site, null, null)
                    }
                }
            }.awaitAll()
        }

        val categories = ArrayList<CatVodResultParser.ClassItem>()
        val filters = LinkedHashMap<String, List<CatVodResultParser.FilterGroup>>()
        for (result in results) {
            val json = result.json
            if (json.isNullOrEmpty()) {
                reasons += "${result.site.name}: homeContent 返回空"
                continue
            }
            // 分类（class）：即使 list 为空、只有分类，站点也「有数据」，UI 可按分类分区浏览
            val siteCategories = CatVodResultParser.parseClasses(json)
            categories += siteCategories
            // 筛选（filters）：按 typeId 合并，已有该分类的站点不覆盖
            CatVodResultParser.parseFilters(json).forEach { (tid, gs) -> filters.putIfAbsent(tid, gs) }
            var list = CatVodResultParser.parseVodList(json, result.site.key, result.site.name)
            if (list.isEmpty() && siteCategories.isEmpty()) reasons += "${result.site.name}: homeContent 无影片"
            // FongMi 口径：spider 的 homeVideoContent（推荐位）非空 → 覆盖 homeContent 的影片列表。
            // 推荐位是源站编辑专门挑的内容；接口不存在/失败/返回空时维持 homeContent 的 list 不动。
            if (preferHomeVideo) {
                val recJson = result.proxy?.let { runCatching { it.homeVideoContent() }.getOrNull() }
                if (!recJson.isNullOrBlank()) {
                    val recommended = CatVodResultParser.parseVodList(recJson, result.site.key, result.site.name)
                    if (recommended.isNotEmpty()) {
                        // 推荐位命中要留痕：日志确认 homeVideoContent 真的被调到、
                        // 覆盖了多少条（tag 与 timedCall 的失败日志同为 SpiderProxy）
                        Log.i("SpiderProxy", "${result.site.name} homeVideoContent 推荐位命中 ${recommended.size} 条，覆盖 homeContent 影片列表")
                        list = recommended
                    } else {
                        Log.i("SpiderProxy", "${result.site.name} homeVideoContent 返回 list 为空，维持 homeContent 影片列表")
                    }
                } else {
                    Log.i("SpiderProxy", "${result.site.name} homeVideoContent 未实现或返回空，维持 homeContent 影片列表")
                }
            }
            list.forEach { merged["${result.site.key}:${it.vodId}"] = it }
        }

        // 只有 list 和 class 都为空才判失败；有分类就足够支撑 UI 展示了
        if (merged.isEmpty() && categories.isEmpty()) {
            throw IllegalStateException(
                if (reasons.isEmpty()) "该配置的爬虫站点没有返回任何影片"
                else "爬虫站点均无数据：${reasons.take(3).joinToString("；")}"
            )
        }
        SpiderHomeData(categories, filters)
    }

    private data class SiteHomeFetch(val site: SpiderSite, val json: String?, val proxy: SpiderProxy?)

    /**
     * 单个站点的 homeContent（为空时重试一次）。
     * 壳 Init/LocalServer 已在 [loadSpiderHome] 里就绪，这里只留 1.5s 缓冲，
     * 不再用 2s/4s/8s 三轮递增重试 —— 那是首页刷新慢的主要来源。
     */
    private suspend fun fetchSiteHome(site: SpiderSite, proxy: SpiderProxy): SiteHomeFetch {
        var json = proxy.homeContent(filter = true)
        if (json.isNullOrEmpty()) {
            delay(HOME_RETRY_DELAY_MS)
            json = proxy.homeContent(filter = true)
        }
        return SiteHomeFetch(site, json, proxy)
    }

    /**
     * 取详情：拿回播放地址列表（这是实际能播的关键）。
     * @param siteKey 来自 TVBox 配置的站点 key；空表示在所有 spider 站点里逐个尝试
     */
    suspend fun detail(vodId: String, siteKey: String = ""): Vod? = withContext(Dispatchers.IO) {
        val root = baseConfig()
        val spSites = root?.let { parseSpiderSites(it) } ?: spiderSites
        if (spSites.isEmpty()) return@withContext null
        if (configSpiderUrl.isBlank() && root != null) {
            rememberSpiderUrl(root.optString("spider"))
        }

        // siteKey 可能带线路后缀（如 "趣盘:https"），也可能没带冒号（如 "趣盘https"）；
        // SpiderSite.key 已经过 replace(":", "")。用去冒号后的干净 key 做 startsWith 匹配，
        // 既兼容新旧格式，也能处理站点内部分类重名的边缘情况。
        val cleanKey = siteKey.replace(":", "")
        val primary = if (cleanKey.isNotBlank()) {
            spSites.filter { it.key.startsWith(cleanKey) || cleanKey.startsWith(it.key) }
                .ifEmpty { spSites } // 一个都对不上时退化为全量（只走一轮，避免之前只找空列表）
        } else {
            spSites
        }
        Log.e("SpiderProxy", "detail siteKey=$siteKey cleanKey=$cleanKey primarySize=${primary.size}")
        for (site in primary) {
            val direct = fetchSpiderDetail(site, vodId)
            if (direct != null) {
                if (direct.playSources.isNotEmpty()) return@withContext direct
                val homeVod = fetchHomeFallback(site, vodId)
                if (homeVod != null && homeVod.playSources.isNotEmpty()) return@withContext homeVod
                return@withContext direct
            }
            // detailContent 返回 null：先尝试 homeContent 补
            fetchHomeFallback(site, vodId)?.let { return@withContext it }
        }
        null
    }

    private suspend fun fetchSpiderDetail(site: SpiderSite, vodId: String): Vod? {
        val loader = spiderLoader ?: run {
            Log.e("SpiderProxy", "detail(${site.name})：缺少 Android Context，跳过")
            return null
        }
        if (configSpiderUrl.isBlank()) {
            Log.e("SpiderProxy", "detail(${site.name})：配置缺少 spider 字段")
            return null
        }
        val loaderKey = runCatching { loader.ensureLoaded(configSpiderUrl) }.getOrNull() ?: run {
            Log.e("SpiderProxy", "detail(${site.name})：spider 包加载失败")
            return null
        }
        val proxy = loader.getSpider(loaderKey, site.api, site.ext) ?: run {
            Log.e("SpiderProxy", "detail(${site.name}) getSpider 失败：${loader.lastError}")
            return null
        }
        val json = proxy.detailContent(listOf(vodId)) ?: run {
            Log.e("SpiderProxy", "detail(${site.name}) detailContent 返回空")
            return null
        }
        val vod = CatVodResultParser.parseDetail(json, site.key, site.name) ?: run {
            Log.e("SpiderProxy", "detail(${site.name}) parseDetail 失败")
            return null
        }
        if (vod.playSources.isEmpty()) {
            Log.e("SpiderProxy", "detail(${site.name}) 解析成功但 playSources 为空")
        }
        return vod
    }

    /**
     * detailContent 返回空或 playSources 为空时的回退：调同站点的 homeContent，
     * 在返回的频道列表里找 vodId 完全匹配的那条（直播源/网盘源的 homeContent 通常就带完整 playSources）。
     * 找不到或 homeContent 本身返回空时返回 null，不阻塞 detail() 继续尝试下一个站点。
     */
    private suspend fun fetchHomeFallback(site: SpiderSite, vodId: String): Vod? {
        val loader = spiderLoader ?: return null
        if (configSpiderUrl.isBlank()) return null
        val loaderKey = runCatching { loader.ensureLoaded(configSpiderUrl) }.getOrNull() ?: return null
        val proxy = loader.getSpider(loaderKey, site.api, site.ext) ?: return null
        val json = runCatching { proxy.homeContent(false) }.getOrNull() ?: return null
        val list = runCatching { CatVodResultParser.parseVodList(json, site.key, site.name) }.getOrNull() ?: return null
        if (list.isEmpty()) return null
        // 先精确匹配，再用 endsWith 兜底（某些 spider detailContent 传的 URL vodId 和 homeContent 返回的略差）
        val match = list.firstOrNull { it.vodId == vodId }
            ?: list.firstOrNull { vodId.endsWith(it.vodId) || it.vodId.endsWith(vodId) }
        if (match == null) {
            Log.w("SpiderProxy", "homeFallback(${site.name}) homeContent 返回 ${list.size} 条，无匹配项")
            return null
        }
        if (match.playSources.isEmpty()) {
            Log.w("SpiderProxy", "homeFallback(${site.name}) 命中条目但 playSources 仍为空")
            return null
        }
        Log.w("SpiderProxy", "homeFallback(${site.name}) 命中条目，playSources.size=${match.playSources.size}")
        return match
    }

    /**
     * 协议自带的跳过区间（playerContent 的 skips 数组一项）。
     * 协议里 from/to 是秒，这里统一转毫秒存着，播放器直接用。
     */
    data class VodSkip(
        val name: String,
        val fromMs: Long,
        val toMs: Long
    )

    /** playerContent 解析结果：视频直链 + 所需 HTTP 请求头 */
    data class ResolvedPlayUrl(
        val url: String,
        val headers: Map<String, String> = emptyMap(),
        /** playerContent 返回的 parse 标记：0 = 可直接播放，1 = 需要网页解析 */
        val parse: Int = 0,
        /** 需要网页解析（parse/jx = 1，或返回地址本身是网页）：当前版本不支持 */
        val needsWebParse: Boolean = false,
        /** playerContent 返回的 skips 跳过区间（片头/片尾），通常为空 */
        val skips: List<VodSkip> = emptyList()
    )

    /**
     * 解析播放地址（对应 CatVod 的 playerContent）：直链与网盘地址统一先问 spider
     * （补 Cookie/Referer 头、识别网页解析线路），与 FongMi 行为一致。三点保护：
     *  1. 真直链 + 本进程未加载过 spider（如「继续观看」冷启动）→ 直接返回原地址，
     *     不为本来能播的链接下载/解密 JAR、起代理；
     *  2. 真直链解析超时/异常/空 → 回退原地址；
     *  3. 网盘 scheme 与分享页 URL 必须解析成功，失败保留原始错误（这两类原地址播不了，
     *     回退只会掩盖失败，对齐 FongMi 不做兜底）。
     * 「直链」按 http 前缀判定，网盘分享页除外（是 http 但播不了，必须走完整解析）。
     *
     * @param playSource 播放源名称（vod_play_from，作 playerContent 的 flag）
     * @param rawUrl     线路原始地址（云盘 scheme 或 http(s) 直链，作 id）
     * @return 解析结果（URL + headers + parse 标记）；云盘解析失败或需网页解析时抛异常
     */
    suspend fun resolvePlayUrl(
        siteKey: String,
        playSource: String,
        rawUrl: String
    ): ResolvedPlayUrl = withContext(Dispatchers.IO) {
        // 网盘分享页虽是 http，但不是直链：回退原地址只会把分享页喂给播放器，必须走完整解析
        val isDirect = rawUrl.startsWith("http://", true) && !isCloudShareUrl(rawUrl)

        // 冷启动保护：spider 从未加载过时，直链不需要（也不值得）走解析
        if (isDirect) {
            val loadedKey = knownSpiderUrl().takeIf { it.isNotBlank() }
                ?.let { spiderLoader?.cachedLoaderKeyOrNull(it) }
            if (spiderLoader == null || loadedKey == null) {
                return@withContext ResolvedPlayUrl(rawUrl)
            }
        }

        val resolved = if (isDirect) {
            runCatching { doResolvePlayUrl(siteKey, playSource, rawUrl, direct = true) }
                .getOrElse {
                    Log.w("SpiderProxy", "playerContent($playSource) 直链解析失败，回退原地址：${it.message}")
                    return@withContext ResolvedPlayUrl(rawUrl)
                }
        } else {
            doResolvePlayUrl(siteKey, playSource, rawUrl, direct = false)
        }

        when {
            // 直链场景：只有原地址本身就是网页时才拒绝，避免误伤被 spider 误标 parse=1 的可播直链
            resolved.needsWebParse && isDirect && !isWebPageUrl(rawUrl) -> {
                Log.w("SpiderProxy", "playerContent($playSource) 标记需要网页解析，但原地址像直链，回退原地址")
                ResolvedPlayUrl(rawUrl)
            }
            resolved.needsWebParse -> throw IllegalStateException(
                "该线路需要网页解析（spider 标记 parse/jx=1 或地址是网页），当前版本不支持，请切换其他线路"
            )
            else -> resolved
        }
    }

    /** 真正调用 playerContent：取站点 → 加载 spider → 解析返回 JSON */
    private suspend fun doResolvePlayUrl(
        siteKey: String,
        playSource: String,
        rawUrl: String,
        direct: Boolean
    ): ResolvedPlayUrl {
        val root = baseConfig()
        val spSites = root?.let { parseSpiderSites(it) } ?: spiderSites
        if (configSpiderUrl.isBlank()) {
            rememberSpiderUrl(root?.optString("spider").orEmpty())
        }
        if (configSpiderUrl.isBlank()) throw IllegalStateException("spider 配置缺失")

        // 与 detail() 同样的逻辑：siteKey 可能带 :http/:https 后缀，配置里的 key 已经过 replace(":","")
        val cleanKey = siteKey.replace(":", "")
        val site = if (cleanKey.isNotBlank()) {
            spSites.firstOrNull {
                it.key == cleanKey || it.key.startsWith(cleanKey) || cleanKey.startsWith(it.key)
            }
        } else {
            spSites.firstOrNull()
        } ?: throw IllegalStateException("未找到 spider 站点：$siteKey (cleanKey=$cleanKey)")

        val loader = spiderLoader ?: throw IllegalStateException("SpiderLoader 不可用")
        val loaderKey = runCatching { loader.ensureLoaded(configSpiderUrl) }.getOrNull()
            ?: throw IllegalStateException("spider JAR 加载失败")
        val proxy = loader.getSpider(loaderKey, site.api, site.ext)
            ?: throw IllegalStateException("spider 实例创建失败：${site.api}")

        // CatVod 约定 vipFlags 传配置根级 flags（如 youku/qq 等 VIP 平台名），
        // spider 普遍按 vipFlags.contains(flag) 决定走不走 VIP 解析。
        // 配置没写 flags 就必须传空列表：把「播放源名」当 vipFlags 会让 spider 误判成 VIP 线路。
        val flags = configFlags(root)

        val json = (if (direct) playerContentWithTimeout(proxy, playSource, rawUrl, flags)
        else proxy.playerContent(playSource, rawUrl, flags))
            ?: throw IllegalStateException("playerContent 返回空")

        logPlayerContentResult(playSource, flags, json)
        val parsed = parsePlayerContentResult(json)
        // 对齐 FongMi SiteApi：站点级 header（UA/Referer 等）合并进播放请求，解析结果同名头优先
        val resolved = if (site.header.isEmpty()) parsed
        else parsed.copy(headers = site.header + parsed.headers)
        // 分两行打，避免 logcat 单行截断看不到 URL。
        // 用 W 级：这台电视 ROM 吞掉 app 的 D 级日志，播放链路取证只能靠 W 才抓得到。
        // 地址按构建类型脱敏：debug 包保留全文，正式包只留 host 与路径尾（见 LogGate）。
        Log.w("SpiderProxy", "playerContent($playSource) → ${LogGate.url(appContext, resolved.url)}")
        Log.w(
            "SpiderProxy",
            "playerContent($playSource) → headers=${resolved.headers.keys} parse=${resolved.parse}"
        )
        return resolved
    }

    /**
     * 直链场景的 playerContent 带超时调用。
     *
     * SpiderProxy.playerContent 内部是阻塞反射调用（自身最多等 30s），协程超时打断不了它，
     * 所以放到独立作用域里 await：到点就放弃等待、回退原地址，慢 spider 不会拖住本来就能播的直链。
     */
    private suspend fun playerContentWithTimeout(
        proxy: SpiderProxy,
        flag: String,
        id: String,
        flags: List<String>
    ): String? {
        val call = directCallScope.async { proxy.playerContent(flag, id, flags) }
        val json = withTimeoutOrNull(DIRECT_RESOLVE_TIMEOUT_MS) { call.await() }
        if (json == null) {
            call.cancel()
            Log.w("SpiderProxy", "playerContent($flag) 直链解析超过 ${DIRECT_RESOLVE_TIMEOUT_MS}ms，回退原地址")
        }
        return json
    }

    /** 记录配置里的 spider 地址（同时写进程级表，供其他 TvBoxClient 实例快速判断 spider 是否已加载） */
    private fun rememberSpiderUrl(raw: String) {
        if (raw.isBlank()) return
        val resolved = resolveSpiderUrl(raw)
        configSpiderUrl = resolved
        spiderUrlByBase[base] = resolved
    }

    /**
     * 配置里的 spider 允许写相对路径（如 lmw 源的 "./lmw.jar;md5;xxx"），
     * 按 TVBox 语义相对配置文件所在目录解析。不解析的话，无协议的地址
     * 会让 OkHttp 直接抛错，整个来源都加载不出来。
     */
    private fun resolveSpiderUrl(raw: String): String {
        val parts = raw.trim().split(';')
        val first = parts.firstOrNull()?.trim().orEmpty()
        if (first.isBlank() || first.startsWith("http://", true) || first.startsWith("https://", true)) return raw
        if (!base.startsWith("http", true)) return raw
        val noQuery = base.substringBefore('?')
        val schemeEnd = noQuery.indexOf("://")
        val pathStart = if (schemeEnd < 0) -1 else noQuery.indexOf('/', schemeEnd + 3)
        if (pathStart < 0) return raw
        val origin = noQuery.take(pathStart)
        val url = if (first.startsWith("/")) origin + first
        else "$origin${noQuery.substring(pathStart).substringBeforeLast("/", "")}/${first.removePrefix("./")}"
        return (listOf(url) + parts.drop(1)).joinToString(";")
    }

    /** 当前配置的 spider 地址：本实例没读过配置时回落到进程级缓存，可能为空 */
    private fun knownSpiderUrl(): String = configSpiderUrl.ifBlank { spiderUrlByBase[base].orEmpty() }

    /**
     * 配置根级 flags（playerContent 的 vipFlags）。
     * 兼容数组写法 ["youku","qq"] 与逗号分隔字符串写法 "youku,qq"。
     */
    private fun configFlags(root: JSONObject?): List<String> {
        return when (val raw = root?.opt("flags")) {
            is JSONArray -> (0 until raw.length())
                .map { raw.optString(it).trim() }
                .filter { it.isNotBlank() }
            is String -> raw.split(',').map { it.trim() }.filter { it.isNotBlank() }
            else -> emptyList()
        }
    }

    /** 粗判网页地址：去掉 query/fragment 后以网页后缀结尾（真实视频直链不会这样） */
    private fun isWebPageUrl(url: String): Boolean {
        val path = url.substringBefore('?').substringBefore('#').lowercase()
        return path.endsWith(".html") || path.endsWith(".htm") || path.endsWith(".shtml")
    }

    /**
     * 记录 playerContent 原始返回的「形状」，用于定位「返回了 msg 却没有 url」这类失败。
     * 只打字段名、parse/jx、url 的 host 与长度、msg 摘要；header 里是 Cookie/api_key，绝不打印。
     */
    private fun logPlayerContentResult(flag: String, flags: List<String>, json: String) {
        val brief = runCatching {
            val obj = JSONObject(json)
            val keys = obj.keys().asSequence().joinToString(",")
            val msg = (obj.optString("msg").takeIf { it.isNotBlank() }
                ?: obj.optString("message")).take(300)
            val url = obj.optString("url")
            val host = if (url.startsWith("http://") || url.startsWith("https://")) {
                runCatching { android.net.Uri.parse(url).host }.getOrNull()
            } else null
            "keys=[$keys] parse=${obj.optInt("parse", 0)} jx=${obj.optInt("jx", 0)} " +
                "urlLen=${url.length} urlHost=$host msg=$msg"
        }.getOrElse { "非 JSON，长度=${json.length}" }
        Log.w("SpiderProxy", "playerContent($flag) ← flags=$flags $brief")
    }

    /**
     * 解析 playerContent 返回的 JSON，提取真实视频 URL、请求头与解析标记。
     *
     * 标准格式：{"parse":0,"url":"https://...","header":"{\"Cookie\":\"...\"}"}
     * parse=1 或 jx=1 表示 url 只是网页/待解析地址，需要再走网页解析（parse API / jx API）
     * 才能拿到视频直链；本 App 未集成解析服务，由调用方给出明确提示。
     * header 可能是 JSON 对象，也可能是 JSON 字符串（需二次解析）。
     * 错误格式：{"list":[],"msg":"[quark](auth) 还没有配置夸克 Cookie...","parse":0}
     *
     * 特殊处理：部分 spider 的 playerContent 返回的 url 指向本地 Go 代理
     * （形如 http://127.0.0.1:<port>/kaiser?url=<CDN_URL>），而 Go 代理的 /kaiser
     * 端点不支持 HTTP Range 请求，ExoPlayer 播放时会 EOF。
     * 此时从 url 参数提取真实 CDN 直链直接播放，CDN 原生支持 Range。
     *
     * @throws IllegalStateException 解析失败（含 spider 返回的错误信息）
     */
    private fun parsePlayerContentResult(json: String): ResolvedPlayUrl {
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
        val url = unwrapLocalProxyUrl(if (playUrl.isBlank()) rawUrl else playUrl + rawUrl)
        val needsWebParse = parse == 1 || jx == 1 || isWebPageUrl(url)
        return ResolvedPlayUrl(url, headers, parse, needsWebParse, parseSkips(obj))
    }

    /**
     * 解析 playerContent 的 skips 数组（CatVod 约定）：
     * [{"name":"片头","from":0,"to":90}, ...]，from/to 单位是秒。
     * 没有该字段或格式不对时返回空列表，不影响播放。
     */
    private fun parseSkips(obj: JSONObject): List<VodSkip> {
        val arr = obj.optJSONArray("skips") ?: return emptyList()
        val out = ArrayList<VodSkip>()
        for (i in 0 until arr.length()) {
            val o = arr.optJSONObject(i) ?: continue
            val from = o.optLong("from", -1L)
            val to = o.optLong("to", -1L)
            if (from < 0 || to <= from) continue
            out.add(VodSkip(o.optString("name", "片头"), from * 1000L, to * 1000L))
        }
        return out
    }

    /**
     * 本地代理转发地址（http://127.0.0.1:port/xxx?url=<CDN_URL>）一律原样播，不解包。
     *
     * 解包等于绕开壳里的 Go 多线程代理自己单连接直下：金山云那条夸克边缘按单连接限速
     * （实测 105~128KB/s，同片同边缘 OK影视 16 连接约 3.2MB/s），只有并发能破。
     * 缓存这一层若探测失败会自行 exclude 退回裸 OkHttp，见 StreamSpaceDataSource。
     */
    private fun unwrapLocalProxyUrl(url: String): String {
        if (!url.startsWith("http://127.0.0.1:") && !url.startsWith("http://localhost:")) {
            return url
        }
        return runCatching {
            val uri = android.net.Uri.parse(url)
            val cdnUrl = uri.getQueryParameter("url")
            if (cdnUrl.isNullOrBlank()) {
                // 本地代理形态但没带 url 参数：拿不到真实直链，只能整条经 127.0.0.1 中转，留痕。
                Log.w("SpiderProxy", "本地代理地址无 url 参数，播放器将直连 127.0.0.1：$url")
                url
            } else if (android.net.Uri.parse(cdnUrl).path?.let {
                    it.endsWith(".m3u8", true) || it.endsWith(".m3u", true)
                } == true
            ) {
                // 播放列表不解包（对齐 FongMi：代理地址原样播）：m3u8 正文里的分片地址
                // 通常已被代理改写成继续走代理（分片要靠代理补签名/Cookie），
                // 换成 CDN 直链拉列表会丢这层改写，分片 403/404。
                Log.w("SpiderProxy", "播放列表地址，保留本地代理转发：$cdnUrl")
                url
            } else {
                Log.w(
                    "SpiderProxy",
                    "保留本地代理转发（多线程下载）：${uri.host}:${uri.port}${uri.path} → " +
                        android.net.Uri.parse(cdnUrl).host
                )
                url
            }
        }.getOrDefault(url)
    }

    /**
     * 解析 playerContent 返回的 header 字段。
     * header 可能是 JSONObject，也可能是 JSON 字符串（夸克等网盘通常返回字符串形式）。
     */
    private fun parseHeaders(headerAny: Any?): Map<String, String> {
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

    // ---------- 内部 ----------

    /** 配置 JSON 里的 type=3（Spider）站点 */
    private fun parseSpiderSites(root: JSONObject): List<SpiderSite> {
        val arr = root.optJSONArray("sites") ?: return emptyList()
        val out = ArrayList<SpiderSite>()
        for (i in 0 until arr.length()) {
            val o = arr.optJSONObject(i) ?: continue
            if (o.optString("type") != "3") continue
            val api = o.optString("api").trim()
            if (api.isBlank()) continue
            val rawKey = o.optString("key").ifBlank { o.optString("name") }.ifBlank { "spider$i" }
            val name = o.optString("name").ifBlank { rawKey }
            val ext = o.opt("ext")
            val header = when (val h = o.opt("header")) {
                is JSONObject -> parseHeaders(h.toString())
                is String -> parseHeaders(h)
                else -> emptyMap()
            }
            out += SpiderSite(
                key = rawKey.replace(":", ""),
                name = name,
                api = api,
                ext = ext,
                searchable = optFlag(o, "searchable"),
                quickSearch = optFlag(o, "quickSearch"),
                header = header
            )
        }
        return out.distinctBy { it.key }
    }

    /**
     * 解析站点的布尔开关（searchable / quickSearch）。
     * 兼容 1/0、true/false、"1"/"0" 三种写法；缺省与 CatVod 一致按开启处理。
     */
    private fun optFlag(o: JSONObject, name: String): Boolean = when (val v = o.opt(name)) {
        null, JSONObject.NULL -> true
        is Boolean -> v
        is Number -> v.toInt() == 1
        is String -> v.trim().let { it == "1" || it.equals("true", ignoreCase = true) }
        else -> true
    }
}

/** 极简 HTML 清理，用于接口返回的简介字段 */
object HtmlText {
    private val tag = Regex("<[^>]+>")
    private val spaces = Regex("\\s{2,}")
    private val entities = mapOf(
        "&nbsp;" to " ", "&amp;" to "&", "&lt;" to "<", "&gt;" to ">", "&quot;" to "\""
    )

    fun strip(input: String): String {
        var s = input.replace(tag, " ")
        entities.forEach { (k, v) -> s = s.replace(k, v) }
        return s.replace(spaces, " ").trim()
    }
}
