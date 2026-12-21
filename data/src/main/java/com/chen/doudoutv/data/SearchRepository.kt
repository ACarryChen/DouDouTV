package com.chen.doudoutv.data

import android.content.Context
import com.chen.doudoutv.core.Prefs
import com.chen.doudoutv.data.db.AppDatabase
import com.chen.doudoutv.data.db.HotTitleEntity
import com.chen.doudoutv.data.db.toPinyinInitials
import com.chen.doudoutv.data.douban.DoubanClient
import com.chen.doudoutv.data.model.MediaEntity
import com.chen.doudoutv.data.model.MediaKind
import com.chen.doudoutv.data.model.SourceEntity
import com.chen.doudoutv.data.model.SourceKind
import com.chen.doudoutv.data.tvbox.TvBoxClient
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

/** 远程搜索结果缓存：关键词（小写归一）→ (原始命中, 写入时刻)，LRU 最多 16 个关键词。 */
internal class SearchResultCache {
    private val cache = object :
        java.util.LinkedHashMap<String, Pair<List<Pair<TvBoxClient.Vod, SourceEntity>>, Long>>(16, 0.75f, true) {
        override fun removeEldestEntry(
            eldest: MutableMap.MutableEntry<String, Pair<List<Pair<TvBoxClient.Vod, SourceEntity>>, Long>>
        ) = size > 16
    }

    fun get(key: String, now: Long, ttlMs: Long): Pair<List<Pair<TvBoxClient.Vod, SourceEntity>>, Long>? =
        synchronized(cache) {
            val hit = cache[key]
            if (hit != null && now - hit.second > ttlMs) {
                cache.remove(key)
                null
            } else hit
        }

    fun put(key: String, value: Pair<List<Pair<TvBoxClient.Vod, SourceEntity>>, Long>) {
        synchronized(cache) { cache[key] = value }
    }

    fun clear() {
        synchronized(cache) { cache.clear() }
    }
}

/**
 * 搜索：本地库搜索、拼音联想、豆瓣热门榜索引、TVBox 远程搜索与临时结果落库。
 * 本地搜索只覆盖「当前首页来源 + 全部 Emby 源」；远程搜索只打当前首页 TVBox 来源，不启动多个壳。
 */
class SearchRepository internal constructor(
    private val context: Context,
    db: AppDatabase,
    private val hits: RemoteHitStore,
    private val ingest: MediaIngest,
    private val cache: SearchResultCache
) {

    private val mediaDao = db.mediaDao()
    private val hotDao = db.hotTitleDao()
    private val sourceDao = db.sourceDao()

    /**
     * 本地搜索只覆盖「当前首页来源 + 全部 Emby 源」：Emby 是本地库查询，不碰加密壳；
     * 其余 TVBox 来源的已入库条目不参与搜索页搜索，避免为搜索启动多个加密壳互相抢占全局代理。
     * [homeSourceId] 为空时只保留 Emby 条目。
     */
    suspend fun search(keyword: String, homeSourceId: Long? = null): List<MediaEntity> =
        mediaDao.search(keyword, keyword).filter { row ->
            // 范围过滤：首页来源（含其已入库 TVBox 条目）或 Emby 条目，其余 TVBox 来源排除
            if (row.sourceId != homeSourceId && !row.remoteId.startsWith("emby:")) return@filter false
            // 已入库的 TVBox 条目同样按线路屏蔽过滤；读时过滤而非删库，取消屏蔽即恢复
            !row.remoteId.startsWith("tvbox:") ||
                !Prefs.isLineHidden(row.sourceId, parseTvBoxKey(row.sourceId, row.remoteId).first)
        }

    /** 拼音联想：输入 "tthr" → 返回 ["偷天换日", "偷天换日2", ...] 最多 10 条 */
    suspend fun pinyinSuggest(input: String): List<String> {
        val q = input.trim().lowercase()
        if (q.isBlank()) return emptyList()
        if (q.none { it in 'a'..'z' }) return mediaDao.search(q, q).map { it.title }.distinct().take(10)
        val local = mediaDao.pinyinSuggest("$q%")
        // 本地库里没有的片（尤其是没同步进媒体库的热门片）用豆瓣热门榜补足
        val hot = runCatching { hotDao.byPrefix("$q%", 20) }.getOrDefault(emptyList())
        return (local + hot).distinct().take(10)
    }

    /**
     * 刷新豆瓣热门榜联想索引（搜索页进入时调用）。
     *
     * 24 小时内直接复用本地缓存不联网；拉取失败时保留旧数据，返回 false。
     * @return true 表示榜单已更新，UI 需要重新查一次联想
     */
    suspend fun refreshHotSuggestions(force: Boolean = false): Boolean = withContext(Dispatchers.IO) {
        val last = runCatching { hotDao.lastUpdated() }.getOrNull() ?: 0L
        val fresh = last > 0L && System.currentTimeMillis() - last < HOT_SUGGEST_TTL_MS
        if (!force && fresh) return@withContext false

        val hot = runCatching { DoubanClient().hotTitles() }.getOrDefault(emptyList())
        if (hot.isEmpty()) return@withContext false

        val now = System.currentTimeMillis()
        runCatching {
            hotDao.replaceAll(
                hot.distinctBy { it.title }.mapIndexed { index, item ->
                    HotTitleEntity(
                        title = item.title,
                        pinyinInitials = item.title.toPinyinInitials(),
                        kind = item.kind,
                        rank = index,
                        updatedAt = now
                    )
                }
            )
        }.isSuccess
    }

    /**
     * 一次性重建拼音索引。
     *
     * 老版本首字母是 Unicode 区间估算出来的（「兰」被算成 b），
     * 换成 TinyPinyin 后要把库里已有片名重算一遍，否则老数据仍然搜不到。
     * 用 Prefs.pinyinVersion 记录，只跑一次。
     */
    suspend fun reindexPinyinIfNeeded() = withContext(Dispatchers.IO) {
        if (Prefs.pinyinVersion >= PINYIN_VERSION) return@withContext
        runCatching {
            mediaDao.distinctTitles().forEach { title ->
                mediaDao.updatePinyinByTitle(title, title.toPinyinInitials())
            }
            hotDao.distinctTitles().forEach { title ->
                hotDao.updatePinyinByTitle(title, title.toPinyinInitials())
            }
            Prefs.pinyinVersion = PINYIN_VERSION
        }
    }

    /**
     * TVBox 远程搜索：只搜「当前首页来源」这一个 TVBox 源（[homeSourceId]），遍历它的全部线路站点，
     * 并发调 Guard.searchContent()。其余 TVBox 来源不启动壳 —— 进程级全局代理只有一个 invoker，
     * 多壳并发 Init 会互相抢占代理（表现为切到 A 源却起了 B 源的壳、冷启动壳解不出 dex）。
     * Emby 源走本地搜索（见 [search]），不在这里。返回的 Vod 不入库，直接转临时 MediaEntity 展示；
     * 命中会缓存在内存里，用户点进详情时再落库换成真实 id。
     * 再过滤一遍 —— 标题必须包含整串关键词（或拼音首字母包含），而不是按单字命中。
     *
     * 流式返回：哪个站点先搜完，[onPartial] 就先把当前已命中结果抛给 UI 上屏，
     * 不等慢站；所有站点共用一个 [SEARCH_DEADLINE_MS] 截止时间。
     */
    suspend fun tvBoxRemoteSearch(
        keyword: String,
        homeSourceId: Long? = null,
        onPartial: (suspend (List<MediaEntity>) -> Unit)? = null
    ): List<MediaEntity> = withContext(Dispatchers.IO) {
        val kw = keyword.trim()
        if (kw.isBlank()) return@withContext emptyList()
        hits.clearRemote()

        // 同一关键词的结果直接走内存缓存（重复搜索、从详情返回再搜都不再打网络）。
        // 缓存键带首页来源：切到另一个来源同词再搜要重打网络，不能复用上一个来源的命中。
        val cacheKey = "$homeSourceId:${kw.lowercase()}"
        val cached = cache.get(cacheKey, System.currentTimeMillis(), SEARCH_CACHE_TTL_MS)?.first
        if (cached != null) {
            // 缓存存原始命中，屏蔽在读时过滤：取消屏蔽后同一份缓存立即恢复，不用重打网络。
            // 排序与快照路径同口径，保证首搜与缓存复搜的顺序一致
            return@withContext toRemoteEntities(
                cached.filter { (vod, source) -> !Prefs.isLineHidden(source.id, vod.siteKey) }
                    .filter { (vod, _) -> ingest.isVodValid(vod) }
                    .sortedByDescending { (vod, _) -> searchScore(vod.name, kw.lowercase()) }
            )
        }

        // 只取当前首页这一个 TVBox 来源；homeSourceId 为空或不是 TVBox 时不搜远程
        val tvboxSources = sourceDao.getEnabled().filter { it.kind == SourceKind.TVBOX && it.id == homeSourceId }
        if (tvboxSources.isEmpty()) return@withContext emptyList()

        val lower = kw.lowercase()
        // 同一条命中在同一轮搜索里始终用同一个负 id，流式追加时 UI 的 key 不会跳变
        val idByKey = HashMap<String, Long>()
        val collected = LinkedHashMap<String, Pair<TvBoxClient.Vod, SourceEntity>>()

        // 完整关键词过滤 + 相关性排序，生成当前已命中集合的快照
        fun snapshot(): List<MediaEntity> = collected.values
            .filter { (vod, _) ->
                vod.name.lowercase().contains(lower) || vod.name.toPinyinInitials().contains(lower)
            }
            .filter { (vod, _) -> ingest.isVodValid(vod) }
            .sortedByDescending { (vod, _) -> searchScore(vod.name, lower) }
            .map { (vod, source) ->
                val key = "${source.id}:${vod.siteKey}:${vod.vodId}"
                val id = idByKey.getOrPut(key) { -(idByKey.size + 1).toLong() }
                hits.putRemote(id, RemoteHit(source, vod))
                MediaEntity(
                    id = id,
                    sourceId = 0L,
                    uri = "",
                    remoteId = "remote:${source.id}:${vod.siteKey}:${vod.vodId}",
                    title = vod.name,
                    kind = MediaKind.MOVIE,
                    year = vod.year,
                    posterUrl = vod.pic,
                    genres = vod.typeName,
                    overview = vod.content,
                    sourceName = source.name,
                    // 线路（站点）名：搜索页在来源下面按线路再分一层，全靠它
                    playSource = vod.siteName.ifBlank { vod.siteKey },
                    // 远程结果也计算拼音（方便再搜）
                    pinyinInitials = vod.name.toPinyinInitials()
                )
            }

        // 每个 (source, site) 一个子协程，谁先搜完谁先投递到 Channel：
        // 快的站点几百毫秒就能出结果，不再被慢站点拖住。
        val batches = Channel<List<Pair<TvBoxClient.Vod, SourceEntity>>>(Channel.UNLIMITED)
        val jobs = tvboxSources.flatMap { source ->
            runCatching {
                val client = TvBoxClient(source.location, context)
                // searchable 是配置给站点的「不参与搜索」开关，跳过省一轮请求。
                // quickSearch 不能当过滤条件：quickSearch:0 只是不支持快速搜索，
                // 慢速搜索（quick=false）照样能搜 —— 以前把它也跳掉，
                // 很多源一半的线路在搜索结果里永远不出现。
                client.availableSites()
                    .filter { it.searchable && !Prefs.isLineHidden(source.id, it.key) }
                    .map { site ->
                        launch {
                            val hits = runCatching { client.search(site, kw, quick = site.quickSearch) }
                                .getOrDefault(emptyList())
                                .take(REMOTE_RESULT_LIMIT)
                                .map { it to source }
                            runCatching { batches.send(hits) }
                        }
                    }
            }.getOrDefault(emptyList())
        }

        val deadline = System.currentTimeMillis() + SEARCH_DEADLINE_MS
        while (true) {
            val remain = deadline - System.currentTimeMillis()
            if (remain <= 0) break
            val batch = withTimeoutOrNull(remain) { batches.receive() } ?: break
            var added = false
            for ((vod, source) in batch) {
                val key = "${source.id}:${vod.siteKey}:${vod.vodId}"
                if (!collected.containsKey(key)) {
                    collected[key] = vod to source
                    added = true
                }
            }
            if (added) {
                val partial = snapshot()
                if (partial.isNotEmpty()) onPartial?.invoke(partial)
            }
        }
        // 截止后仍在跑的站点要显式取消 —— withContext 返回前会等所有子协程结束
        jobs.forEach { if (it.isActive) it.cancel() }
        batches.close()

        val matched = collected.values.toList()
        cache.put(cacheKey, matched to System.currentTimeMillis())
        snapshot()
    }

    /** 相关性打分：标题完全一致 3 分、包含关键词 2 分、拼音首字母包含 1 分、其他 0 分 */
    private fun searchScore(title: String, lowerKeyword: String): Int {
        val lower = title.lowercase()
        return when {
            lower == lowerKeyword -> 3
            lower.contains(lowerKeyword) -> 2
            title.toPinyinInitials().contains(lowerKeyword) -> 1
            else -> 0
        }
    }

    /** 原始命中 → 临时 MediaEntity（负 id），并登记到 hits 供详情页落库 */
    private fun toRemoteEntities(hitList: List<Pair<TvBoxClient.Vod, SourceEntity>>): List<MediaEntity> =
        hitList.mapIndexed { index, (vod, source) ->
            val id = -(index + 1).toLong()  // 负数 id = 远程临时结果
            hits.putRemote(id, RemoteHit(source, vod))
            MediaEntity(
                id = id,
                sourceId = 0L,
                uri = "",
                remoteId = "remote:${source.id}:${vod.siteKey}:${vod.vodId}",
                title = vod.name,
                kind = MediaKind.MOVIE,
                year = vod.year,
                posterUrl = vod.pic,
                genres = vod.typeName,
                overview = vod.content,
                sourceName = source.name,
                actors = vod.actors,
                directors = vod.directors,
                remarks = vod.remarks,
                // 线路（站点）名：搜索页在来源下面按线路再分一层，全靠它
                playSource = vod.siteName.ifBlank { vod.siteKey },
                // 远程结果也计算拼音（方便再搜）
                pinyinInitials = vod.name.toPinyinInitials()
            )
        }

    /**
     * 把远程临时结果落库，返回真实 DB id。
     * 搜索结果的负 id 只是内存里的临时标识，直接拿它进详情会查不到 →「条目不存在」。
     */
    suspend fun materializeRemote(mediaId: Long): Long? = withContext(Dispatchers.IO) {
        hits.materialize(mediaId, ingest)
    }

    private companion object {
        /** 拼音算法版本：TinyPinyin 为 1，改动算法时 +1 触发一次性重建 */
        const val PINYIN_VERSION = 1

        /** 热门榜联想缓存有效期：24 小时 */
        const val HOT_SUGGEST_TTL_MS = 24 * 60 * 60 * 1000L

        /** 远程搜索单站条数上限：聚合网盘源单线路可能有上百条命中，提至 200 保证不截长尾 */
        const val REMOTE_RESULT_LIMIT = 200

        /** 远程搜索整批截止时间（毫秒）：冷启动壳解 dex 要几秒，10 秒内慢站还没跑完就被掐，
         *  提升到 25 秒让首次搜索也能拿全量；并发跑 25 秒 UI 会通过 onPartial 流式上屏，
         *  不是整批干等，用户感知不到延迟 */
        const val SEARCH_DEADLINE_MS = 25000L

        /** 搜索结果缓存有效期（毫秒）：超时后同词重搜走网络重新拉取 */
        const val SEARCH_CACHE_TTL_MS = 10 * 60 * 1000L
    }
}
