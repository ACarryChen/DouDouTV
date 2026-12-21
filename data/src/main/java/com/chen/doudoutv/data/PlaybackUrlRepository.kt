package com.chen.doudoutv.data

import android.content.Context
import com.chen.doudoutv.core.VideoCache
import com.chen.doudoutv.data.db.AppDatabase
import com.chen.doudoutv.data.db.toPinyinInitials
import com.chen.doudoutv.data.model.MediaEntity
import com.chen.doudoutv.data.model.SourceKind
import com.chen.doudoutv.data.tvbox.TvBoxClient
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * TVBox 播放地址解析：直链走 spider，云盘分享页额外处理令牌过期。
 * 解析结果按「分集 id|uri」缓存两小时，命中则切集省掉刷令牌 + 问 spider 两跳。
 */
class PlaybackUrlRepository(
    private val context: Context,
    db: AppDatabase
) {

    private val sourceDao = db.sourceDao()
    private val mediaDao = db.mediaDao()

    /**
     * 解析 TVBox 播放地址。云盘地址（scheme/分享页）与 http(s) 直链统一走 spider；
     * 直链解析失败/超时由 [TvBoxClient.resolvePlayUrl] 内部回退原地址。
     * 云盘额外处理令牌过期：分集 uri 里的分享令牌过期/源站重新分享后整剧 404，
     * 先按需刷新详情换新令牌，仍失败再强刷一次重试。
     *
     * @param forceRefresh true=播放端报了死链（404/403/412）：丢解析缓存 + 跳过刷新防抖强拉详情
     * @return 解析结果（URL + headers）；非 TVBox 来源原样返回 uri。
     */
    suspend fun resolveTvBoxPlayUrl(
        episode: MediaEntity,
        forceRefresh: Boolean = false
    ): TvBoxClient.ResolvedPlayUrl =
        withContext(Dispatchers.IO) {
            val key = "${episode.id}|${episode.uri}"
            if (forceRefresh) RESOLVED_URLS.remove(key)
            val cached = if (forceRefresh) null else RESOLVED_URLS[key]?.takeIf {
                System.currentTimeMillis() - it.at < RESOLVED_URL_TTL_MS
            }?.let {
                it.value
            }
            val resolved = cached ?: run {
                val fresh = resolveTvBoxPlayUrlUncached(episode, forceRefresh)
                if (RESOLVED_URLS.size >= RESOLVED_URL_MAX) {
                    RESOLVED_URLS.entries.removeAll { System.currentTimeMillis() - it.value.at >= RESOLVED_URL_TTL_MS }
                    if (RESOLVED_URLS.size >= RESOLVED_URL_MAX) RESOLVED_URLS.clear()
                }
                RESOLVED_URLS[key] = CachedPlayUrl(fresh, System.currentTimeMillis())
                fresh
            }
            // 磁盘缓存的 key 要跨会话稳定：签名直链每次解析都换 token，不能当 key。
            // 用「来源 + 库里唯一的 remoteId」；m3u8 与非 TVBox 来源由 VideoCache.bind 自己挡掉。
            if (episode.seriesKey.startsWith("tvbox:")) {
                VideoCache.bind(resolved.url, "tvbox:${episode.sourceId}:${episode.remoteId}")
            }
            resolved
        }

    private suspend fun resolveTvBoxPlayUrlUncached(
        episode: MediaEntity,
        forceRefresh: Boolean = false
    ): TvBoxClient.ResolvedPlayUrl = withContext(Dispatchers.IO) {
        val source = sourceDao.get(episode.sourceId)
            ?: return@withContext TvBoxClient.ResolvedPlayUrl(episode.uri)
        if (source.kind != SourceKind.TVBOX) return@withContext TvBoxClient.ResolvedPlayUrl(episode.uri)

        // episode.seriesKey = tvbox:sourceId:siteKey:vodId
        val (siteKey, _) = parseTvBoxKey(episode.sourceId, episode.seriesKey)
        val client = TvBoxClient(source.location, context)

        // 直链没有时效问题，照旧一次解析；网盘分享页虽是 http 但不是直链，走下面的云盘流程
        if (episode.uri.startsWith("http://") || episode.uri.startsWith("https://")) {
            if (!TvBoxClient.isCloudShareUrl(episode.uri)) {
                return@withContext client.resolvePlayUrl(siteKey, episode.playSource, episode.uri)
            }
        }

        val current = refreshCloudShareUris(episode, client, siteKey, force = forceRefresh) ?: episode
        try {
            client.resolvePlayUrl(siteKey, current.playSource, current.uri)
        } catch (e: Exception) {
            // 刷新被防抖挡下（刚刷过）或详情拉取失败时也得再试一次，
            // 否则缓存窗口内同一个坏 id 会一直被判死
            val retried = refreshCloudShareUris(episode, client, siteKey, force = true)
            if (retried != null) {
                client.resolvePlayUrl(siteKey, retried.playSource, retried.uri)
            } else {
                client.resolvePlayUrl(siteKey, current.playSource, current.uri)
            }
        }
    }

    /**
     * 用最新详情覆盖该剧同一条云盘线路的全部分集 uri。
     *
     * 只改 uri，不动行 id 与播放进度；普通直链分集不碰，
     * 但网盘分享页（pan.quark.cn/s/xxx 这类 http 链接）要一起换——
     * 源站重新分享后旧分享页会整剧失效，必须跟 scheme 行一样刷成新链接。
     *
     * @param force true 表示解析刚失败、怀疑令牌已失效，跳过时间窗口
     * @return 当前分集的最新副本；没刷新（还在窗口内/拉取失败/线路已不存在）时返回 null
     */
    private suspend fun refreshCloudShareUris(
        episode: MediaEntity,
        client: TvBoxClient,
        siteKey: String,
        force: Boolean
    ): MediaEntity? {
        val now = System.currentTimeMillis()
        val lastRefresh = CLOUD_REFRESH_AT[episode.seriesKey] ?: 0L
        if (!force) {
            val newest = maxOf(episode.addedAt, lastRefresh)
            if (now - newest < CLOUD_URI_TTL_MS) return null
        }
        // force 不设窗口：刚刷新就失败的 id 不能再用，必须换一个新的

        val (_, vodId) = parseTvBoxKey(episode.sourceId, episode.seriesKey)
        if (vodId.isBlank()) return null
        val detail = runCatching { client.detail(vodId, siteKey) }.getOrNull() ?: return null
        CLOUD_REFRESH_AT[episode.seriesKey] = now

        val line = detail.playSources.firstOrNull { it.name == episode.playSource } ?: return null
        val rows = mediaDao.episodesBySource(episode.seriesKey, episode.playSource)
        if (rows.isEmpty()) return null

        // 源会改分集名（换体积标注、去掉【分享标记】、换扩展名），全等匹配太脆：
        // 全名 → 归一化核心名（唯一时）→ 集号（唯一时）→ 数量一致时按下标兜底，逐级降级
        val byName = line.episodes.groupBy { it.name }.mapValues { it.value.first() }
        val byCore = line.episodes.groupBy { cloudNameCore(it.name) }
            .filterValues { it.size == 1 }
            .mapValues { it.value.first() }
        val byNumber = line.episodes
            .mapNotNull { ep -> cloudEpisodeNumber(ep.name)?.let { it to ep } }
            .groupBy { it.first }
            .filterValues { it.size == 1 }
            .mapValues { it.value.first().second }
        val byIndex = rows.size == line.episodes.size

        val updates = ArrayList<MediaEntity>(rows.size)
        val unmatched = ArrayList<String>(2)
        var freshUri: String? = null
        for ((index, row) in rows.withIndex()) {
            // 普通直链跳过；网盘分享页虽是 http 但会整剧失效，要一起刷成新链接
            if (row.uri.startsWith("http") && !TvBoxClient.isCloudShareUrl(row.uri)) continue
            val bySourceName = byName[row.title]
                ?: byCore[cloudNameCore(row.title)]
                ?: cloudEpisodeNumber(row.title)?.let { byNumber[it] }
            val hit = bySourceName ?: if (byIndex) line.episodes.getOrNull(index) else null
            if (hit == null) {
                unmatched += row.title
                continue
            }
            // 按名字命中时把新名也写回去，详情页显示的就是源当前的名字；
            // 按下标兜底时名字可能真不一样，只换地址，别改标题
            val next = if (bySourceName != null) {
                row.copy(uri = hit.url, title = hit.name, pinyinInitials = hit.name.toPinyinInitials())
            } else {
                row.copy(uri = hit.url)
            }
            if (next.uri != row.uri || next.title != row.title) updates += next
            if (row.id == episode.id) freshUri = hit.url
        }
        if (unmatched.isNotEmpty()) {
        }
        if (updates.isNotEmpty()) {
            mediaDao.updateAll(updates)
        }
        return freshUri?.let { episode.copy(uri = it) }
    }

    /** 分集名归一化：去掉【分享标记】、[体积] 前缀、扩展名与空白，用于源改名后的兜底匹配 */
    private fun cloudNameCore(name: String): String = name
        .replace(Regex("【[^】]*】"), "")
        .replace(Regex("\\[[^\\]]*]"), "")
        .replace(Regex("\\.[A-Za-z0-9]{2,5}$"), "")
        .replace(Regex("\\s+"), "")
        .lowercase()

    /**
     * 从分集名里猜集号（E01 / EP01 / 第01集 / 01集 / 20 1080P），猜不出返回 null。
     * 必须在去掉空格之前匹配：「20 1080P」里 20 后面紧跟空格才是集号，
     * 直接取自数字会贪婪成 201。
     */
    private fun cloudEpisodeNumber(name: String): Int? {
        val base = name
            .replace(Regex("【[^】]*】"), "")
            .replace(Regex("\\[[^\\]]*]"), "")
            .trim()
        val m = Regex("^(?:ep?|第)?(\\d{1,3})(?:集)?(?=[\\s.\\-_（(]|$)", RegexOption.IGNORE_CASE)
            .find(base) ?: return null
        return m.groupValues[1].toIntOrNull()?.takeIf { it in 1..999 }
    }

    /** 预热出来的直链 + 解析时刻 */
    private data class CachedPlayUrl(val value: TvBoxClient.ResolvedPlayUrl, val at: Long)

    private companion object {
        /**
         * 云盘分享令牌的刷新间隔：每 12 小时重新拉一次源站详情换新分享页链接。
         * 网盘分享 token 实际有效期 24-72h，12h 留足安全余量；
         * 真过期时还有被动死链重试层兜住（播放中收到 404 会强制跳过窗口重刷）。
         */
        const val CLOUD_URI_TTL_MS = 12 * 60 * 60 * 1000L

        /**
         * 云盘分享令牌的保守有效期：入库超过这个时长就重新拉一次详情换新令牌
         */
        const val cloudUriTtlMs = CLOUD_URI_TTL_MS

        /**
         * 预热直链的复用窗口：2 小时。
         * 网盘 CDN 直链签名实际有效期 4-12h，2h 足够覆盖看一整部剧的切集需求，
         * 不用每次切集都等 spider 重新解析 8 秒；真过期时有被动死链重试层兜底。
         */
        const val RESOLVED_URL_TTL_MS = 2 * 60 * 60 * 1000L

        /**
         * 「分集 id|uri」→ 已解析直链。
         * 进程级：预取跑在当前播放器里，读它的是切集后的新起播路径；
         * key 带上 uri，分享令牌一换新，旧条目自然落空。
         */
        val RESOLVED_URLS = java.util.concurrent.ConcurrentHashMap<String, CachedPlayUrl>()

        /** 追剧会一集攒一条（每条带签名 URL 和 Cookie），先给个够一晚用完的上限，超了就丢过期的 */
        const val RESOLVED_URL_MAX = 64

        /**
         * seriesKey → 上次刷新 uri 的时间。
         * 必须是进程级：播放器每开一个 Activity 都会 new 一个 Repository，
         * 放实例字段会导致连播时每集都先拉一次详情。
         */
        val CLOUD_REFRESH_AT = java.util.concurrent.ConcurrentHashMap<String, Long>()
    }
}
