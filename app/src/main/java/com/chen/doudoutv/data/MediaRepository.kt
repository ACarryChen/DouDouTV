package com.chen.doudoutv.data

import android.content.Context
import android.os.SystemClock
import android.util.Log
import androidx.room.withTransaction
import com.chen.doudoutv.DouDouTvApp
import com.chen.doudoutv.data.db.AppDatabase
import com.chen.doudoutv.data.db.HotTitleEntity
import com.chen.doudoutv.data.db.ScrapedMetaEntity
import com.chen.doudoutv.data.db.toPinyinInitials
import com.chen.doudoutv.data.douban.DoubanClient
import com.chen.doudoutv.data.emby.EmbyClient
import com.chen.doudoutv.data.emby.EmbyMediaCache
import com.chen.doudoutv.data.format.FormatProbe
import com.chen.doudoutv.data.model.MediaEntity
import com.chen.doudoutv.data.model.MediaKind
import com.chen.doudoutv.data.model.SourceEntity
import com.chen.doudoutv.data.model.SourceKind
import com.chen.doudoutv.data.scrape.ScrapeEngine
import com.chen.doudoutv.data.scrape.ScrapeStrategy
import com.chen.doudoutv.data.tvbox.TvBoxClient
import com.chen.doudoutv.data.tvbox.TvBoxClient.TvBoxSite
import com.chen.doudoutv.data.tmdb.ScrapeCategory
import com.chen.doudoutv.data.tmdb.ScrapeTitle
import com.chen.doudoutv.data.tmdb.TmdbCache
import com.chen.doudoutv.data.tmdb.TmdbClient
import com.chen.doudoutv.core.Prefs
import com.chen.doudoutv.core.VideoCache
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.util.UUID

/**
 * 媒体库仓储。
 *
 * 两类来源走两条完全不同的入库路径：
 * · Emby：一次拉回库里的电影/剧集壳，分集在详情页按需拉取
 * · TVBox：列表只入库「剧集壳」，分集等用户点进详情页再按需拉取
 *   （详情接口才带播放地址，提前全量拉取会打爆请求量）
 */

/** 批量入库的单批条数：`IN (:ids)` 的占位符个数有上限，整库一次传会让查询直接失败 */
private const val MEDIA_UPSERT_BATCH_SIZE = 200

class MediaRepository(private val context: Context) {

    private val db: AppDatabase = DouDouTvApp.instance.db
    private val sourceDao = db.sourceDao()
    private val mediaDao = db.mediaDao()
    private val hotDao = db.hotTitleDao()
    private val metaDao = db.scrapedMetaDao()

    fun observeSources(): Flow<List<SourceEntity>> = sourceDao.observeAll()
    fun observeLibrary(): Flow<List<MediaEntity>> = mediaDao.observeLibrary()

    /** 详情页种子色用：只跟这一条，别为一颗色把整库拉进内存 */
    fun observeMedia(id: Long): Flow<MediaEntity?> =
        mediaDao.observeMediaById(id).map { it.firstOrNull() }

    /** 设置页的条目计数：口径与 [observeLibrary] 一致，但只回一个数 */
    fun observeMediaCount(): Flow<Int> = mediaDao.observeMediaCount()

    /**
     * 「继续观看」：记录行常常是分集（title 是播放源的分集名），
     * 卡片要显示用户记得住的剧名，所以按 seriesKey 一次批量回查壳行补 [MediaEntity.parentTitle]，
     * 顺带补空壳行的海报、背景图、年份和类型，供首页按同一份刮削结果取图。
     */
    fun observeContinueWatching(): Flow<List<MediaEntity>> =
        mediaDao.observeContinueWatching().map { rows ->
            val keys = rows.filter { it.kind == MediaKind.EPISODE && it.seriesKey.isNotBlank() }
                .map { it.seriesKey }
                .distinct()
            if (keys.isEmpty()) return@map rows
            val shells = mediaDao.shellsOf(keys).associateBy { it.seriesKey }
            rows.map { row ->
                val shell = if (row.kind == MediaKind.EPISODE) shells[row.seriesKey] else null
                if (shell == null) row else row.copy(
                    posterUrl = row.posterUrl.ifBlank { shell.posterUrl },
                    backdropUrl = row.backdropUrl.ifBlank { shell.backdropUrl },
                    year = row.year.takeIf { it > 0 } ?: shell.year,
                    genres = row.genres.ifBlank { shell.genres }
                ).also { it.parentTitle = shell.title }
            }
        }

    fun observeFeatured(): Flow<List<MediaEntity>> = mediaDao.observeFeatured()
    fun observeFavorites(): Flow<List<MediaEntity>> = mediaDao.observeFavorites()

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
        remoteHits.clear()

        // 同一关键词的结果直接走内存缓存（重复搜索、从详情返回再搜都不再打网络）。
        // 缓存键带首页来源：切到另一个来源同词再搜要重打网络，不能复用上一个来源的命中。
        val cacheKey = "$homeSourceId:${kw.lowercase()}"
        val cached = synchronized(searchCache) {
            val hit = searchCache[cacheKey]
            // 超过 10 分钟的条目视为过期：站点内容会变，直接删掉走重搜
            if (hit != null && System.currentTimeMillis() - hit.second > SEARCH_CACHE_TTL_MS) {
                searchCache.remove(cacheKey)
                null
            } else hit?.first
        }
        if (cached != null) {
            // 缓存存原始命中，屏蔽在读时过滤：取消屏蔽后同一份缓存立即恢复，不用重打网络。
            // 排序与快照路径同口径，保证首搜与缓存复搜的顺序一致
            return@withContext toRemoteEntities(
                cached.filter { (vod, source) -> !Prefs.isLineHidden(source.id, vod.siteKey) }
                    .filter { (vod, _) -> isVodValid(vod) }
                    .sortedByDescending { (vod, _) -> searchScore(vod.name, kw.lowercase()) }
            )
        }

        // 只取当前首页这一个 TVBox 来源；homeSourceId 为空或不是 TVBox 时不搜远程
        val tvboxSources = enabledSources().filter { it.kind == SourceKind.TVBOX && it.id == homeSourceId }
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
            .filter { (vod, _) -> isVodValid(vod) }
            .sortedByDescending { (vod, _) -> searchScore(vod.name, lower) }
            .map { (vod, source) ->
                val key = "${source.id}:${vod.siteKey}:${vod.vodId}"
                val id = idByKey.getOrPut(key) { -(idByKey.size + 1).toLong() }
                remoteHits[id] = RemoteHit(source, vod)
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
        synchronized(searchCache) { searchCache[cacheKey] = matched to System.currentTimeMillis() }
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

    /**
     * 过滤掉爬虫返回的无效条目：聚合网盘源常返回「已失效」「链接过期」「被和谐」这类占位行，
     * 标题/备注里含这些关键词时直接丢掉，不进搜索列表也不进分类列表。
     */
    private val INVALID_MARKERS = arrayOf(
        "无效", "失效", "已失效", "过期", "已过期", "被和谐", "已删除", "链接失效",
        "无法播放", "不能播放", "播放不了", "已下架", "资源已失效", "敏感词",
        "违规", "侵权", "无法访问"
    )
    private fun isVodValid(vod: TvBoxClient.Vod): Boolean {
        val remarks = vod.remarks
        if (remarks.isBlank()) return true  // 无备注 = 默认有效
        return INVALID_MARKERS.none { remarks.contains(it) }
    }

    /** 原始命中 → 临时 MediaEntity（负 id），并登记到 remoteHits 供详情页落库 */
    private fun toRemoteEntities(hits: List<Pair<TvBoxClient.Vod, SourceEntity>>): List<MediaEntity> =
        hits.mapIndexed { index, (vod, source) ->
            val id = -(index + 1).toLong()  // 负数 id = 远程临时结果
            remoteHits[id] = RemoteHit(source, vod)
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
     *
     * 搜索结果的负 id 只是内存里的临时标识，直接拿它进详情会查不到 →「条目不存在」。
     * 用户点开某一条时先按所属 TVBox 源入库（复用首页同步的入库路径），
     * 详情页就能正常加载分集、播放。
     */
    suspend fun materializeRemote(mediaId: Long): Long? = withContext(Dispatchers.IO) {
        val hit = remoteHits[mediaId] ?: browseHits[mediaId] ?: return@withContext null
        runCatching { saveTvBoxVods(hit.source, listOf(hit.vod)) {} }
            .getOrDefault(emptyList())
            .firstOrNull()?.id
            ?.takeIf { it > 0 }
    }

    data class TvBoxCategoryRef(
        val sourceId: Long,
        val siteKey: String,
        val typeId: String,
        val typeName: String
    )

    data class TvBoxRoute(val mediaId: Long, val category: TvBoxCategoryRef? = null)

    private val probedDetails = java.util.concurrent.ConcurrentHashMap<String, TvBoxClient.Vod>()

    /** 按源站响应结构统一判断 TVBox 分类入口与详情，不依赖网盘名称。 */
    suspend fun resolveTvBoxRoute(mediaId: Long): TvBoxRoute? = withContext(Dispatchers.IO) {
        val resolvedId = if (mediaId < 0) {
            materializeRemote(mediaId) ?: return@withContext null
        } else {
            mediaId
        }
        val media = mediaDao.get(resolvedId) ?: return@withContext null
        if (!media.remoteId.startsWith("tvbox:")) return@withContext TvBoxRoute(resolvedId)

        val source = sourceDao.get(media.sourceId) ?: return@withContext TvBoxRoute(resolvedId)
        if (source.kind != SourceKind.TVBOX) return@withContext TvBoxRoute(resolvedId)
        val hit = remoteHits[mediaId] ?: browseHits[mediaId]
        val (parsedSiteKey, parsedVodId) = parseTvBoxKey(source.id, media.remoteId)
        val siteKey = hit?.vod?.siteKey ?: parsedSiteKey
        val vodId = hit?.vod?.vodId ?: parsedVodId
        if (vodId.isBlank()) return@withContext TvBoxRoute(resolvedId)
        val category = TvBoxCategoryRef(
            sourceId = source.id,
            siteKey = siteKey,
            typeId = vodId,
            typeName = hit?.vod?.name ?: media.title
        )

        if (hit?.vod?.isFolder == true) return@withContext TvBoxRoute(resolvedId, category)
        if (hit?.vod?.playSources?.isNotEmpty() == true) return@withContext TvBoxRoute(resolvedId)
        if (media.seriesKey.isNotBlank() && mediaDao.episodes(media.seriesKey).isNotEmpty()) {
            return@withContext TvBoxRoute(resolvedId)
        }

        val client = TvBoxClient(source.location, context)
        val detail = runCatching { client.detail(vodId, siteKey) }.getOrNull()
        if (detail?.playSources?.isNotEmpty() == true) {
            probedDetails[media.remoteId] = detail
            return@withContext TvBoxRoute(resolvedId)
        }
        probedDetails.remove(media.remoteId)

        val list = runCatching { client.categoryList(siteKey, vodId, 1) }.getOrNull()
        if (!list.isNullOrEmpty()) TvBoxRoute(resolvedId, category) else TvBoxRoute(resolvedId)
    }

    private data class RemoteHit(val source: SourceEntity, val vod: TvBoxClient.Vod)

    /** 远程临时结果缓存：负 id → 原始站点 + Vod，点进详情时据此落库 */
    private val remoteHits = java.util.concurrent.ConcurrentHashMap<Long, RemoteHit>()

    /**
     * 远程搜索结果缓存：关键词（小写归一）→ (原始命中, 写入时刻)，LRU 最多 16 个关键词。
     * 命中缓存时直接重建临时结果，不再发起一轮网络请求；超过 [SEARCH_CACHE_TTL_MS] 的条目
     * 在读取时丢弃并走重搜。
     */
    private val searchCache = object :
        java.util.LinkedHashMap<String, Pair<List<Pair<TvBoxClient.Vod, SourceEntity>>, Long>>(16, 0.75f, true) {
        override fun removeEldestEntry(
            eldest: MutableMap.MutableEntry<String, Pair<List<Pair<TvBoxClient.Vod, SourceEntity>>, Long>>
        ) = size > 16
    }

    suspend fun setFavorite(id: Long, favorite: Boolean) {
        mediaDao.setFavorite(id, favorite)
        // Emby 源的收藏同步回服务端：在别的客户端/网页端也能看到同一份收藏
        runCatching { syncFavoriteToEmby(id, favorite) }
    }

    /** 从头播放：把进度归零，播放器读取后就从 0s 开始 */
    suspend fun resetPosition(id: Long) = mediaDao.saveProgress(id, 0L, 0L)

    suspend fun addSource(source: SourceEntity): Long = sourceDao.insert(source).also {
        if (source.kind == SourceKind.TVBOX) TvBoxClient.invalidateConfig(source.location)
    }

    suspend fun getSource(id: Long): SourceEntity? = sourceDao.get(id)
    suspend fun allSources(): List<SourceEntity> = sourceDao.getAll()
    suspend fun enabledSources(): List<SourceEntity> = sourceDao.getEnabled()
    suspend fun updateSource(source: SourceEntity) {
        sourceDao.update(source)
        if (source.kind == SourceKind.TVBOX) TvBoxClient.invalidateConfig(source.location)
        // 改名/改配置后：搜索缓存里冻结了旧来源名，清掉强制下轮重搜；
        // 已入库条目的冗余来源名也刷新一遍，否则点开过的条目仍按旧名分组
        synchronized(searchCache) { searchCache.clear() }
        mediaDao.updateSourceName(source.id, source.name)
    }
    suspend fun setSourceEnabled(id: Long, enabled: Boolean) = sourceDao.setEnabled(id, enabled)

    suspend fun deleteSource(source: SourceEntity) {
        mediaDao.deleteBySource(source.id)
        sourceDao.delete(source)
        if (source.kind == SourceKind.TVBOX) TvBoxClient.invalidateConfig(source.location)
    }

    suspend fun getMedia(id: Long): MediaEntity? = mediaDao.get(id)
    suspend fun byRemoteId(remoteId: String): MediaEntity? = mediaDao.byRemoteId(remoteId)
    suspend fun episodes(seriesKey: String): List<MediaEntity> = mediaDao.episodes(seriesKey)

    /** 分集行所属的剧集壳；壳不在库里时返回 null */
    suspend fun shellOf(seriesKey: String): MediaEntity? =
        if (seriesKey.isBlank()) null else mediaDao.shellOf(seriesKey)

    /**
     * 写入/清除手动配置的片头时长（毫秒，0=清除），只写剧集壳行、全剧生效。
     * @return 是否写到了壳行（seriesKey 为空或壳不在库里时返回 false）
     */
    suspend fun setIntroSkip(seriesKey: String, ms: Long): Boolean {
        if (seriesKey.isBlank()) return false
        if (mediaDao.shellOf(seriesKey) == null) return false
        mediaDao.setIntroSkip(seriesKey, ms)
        return true
    }
    suspend fun seasons(seriesKey: String): List<Int> = mediaDao.seasons(seriesKey)

    /** TVBox 多播放源：取某剧的全部播放源（云盘/线路）名称，按入库顺序 */
    suspend fun playSourcesOf(seriesKey: String): List<String> = mediaDao.playSourcesOf(seriesKey)

    /** TVBox 多播放源：取某剧指定播放源下的分集 */
    suspend fun episodesBySource(seriesKey: String, playSource: String): List<MediaEntity> =
        mediaDao.episodesBySource(seriesKey, playSource)
    suspend fun hasAnyMedia(): Boolean = mediaDao.countAll() > 0

    /** 某来源已入库的条目数（来源页展示「N 部影片」用） */
    suspend fun countBySource(sourceId: Long): Int = mediaDao.countBySource(sourceId)

    /**
     * 解析 TVBox 播放地址。云盘地址（scheme/分享页）与 http(s) 直链统一走 spider；
     * 直链解析失败/超时由 [TvBoxClient.resolvePlayUrl] 内部回退原地址。
     * 云盘额外处理令牌过期：分集 uri 里的分享令牌过期/源站重新分享后整剧 404，
     * 先按需刷新详情换新令牌，仍失败再强刷一次重试。
     *
     * @param forceRefresh true=播放端报了死链（404/403/412）：丢解析缓存 + 跳过刷新防抖强拉详情
     * @return 解析结果（URL + headers）；非 TVBox 来源原样返回 uri。
     *   按「分集 id|uri」缓存 [RESOLVED_URL_TTL_MS]，命中则切集时省掉刷令牌+问 spider 两跳。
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
                Log.w("SpiderProxy", "云盘解析失败，已刷新分享令牌后重试：${e.message}")
                client.resolvePlayUrl(siteKey, retried.playSource, retried.uri)
            } else {
                Log.w("SpiderProxy", "云盘解析失败，刷新未生效，原地址重试一次：${e.message}")
                client.resolvePlayUrl(siteKey, current.playSource, current.uri)
            }
        }
    }

    /** 云盘分享令牌的保守有效期：入库超过这个时长就重新拉一次详情换新令牌 */
    private val cloudUriTtlMs = CLOUD_URI_TTL_MS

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
            if (now - newest < cloudUriTtlMs) return null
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
            Log.w(
                "SpiderProxy",
                "云盘分集对不上：db=${rows.size} src=${line.episodes.size} " +
                    "未匹配=${unmatched.take(3)} 源名=${line.episodes.take(3).map { it.name }}"
            )
        }
        if (updates.isNotEmpty()) {
            mediaDao.updateAll(updates)
            // 打印当前集 id 换没换：换了还 404 就说明锅不在分享令牌上
            val idNote = when {
                freshUri == null -> "当前集未在返回列表"
                freshUri == episode.uri -> "当前集 id 未变"
                else -> "当前集 id 已换(${episode.uri.hashCode()}→${freshUri.hashCode()})"
            }
            Log.w(
                "SpiderProxy",
                "云盘分集 uri 已刷新：${episode.seriesKey}/${episode.playSource} 更新 ${updates.size} 条，$idNote"
            )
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

    /**
     * 播放期把 Media3 读到的真实画质回写进库（方案C 的校正一步）。
     *
     * · TVBox：回写剧集壳行 —— 分集共用一条，徽章取分集行时靠壳行兜底。
     * · Emby：回写被播的那一行，剧集再回写壳行。Emby 的 .strm 直链条目服务端不做
     *   媒体探测（MediaSources 里没有流信息），画质只能从码流读，不写回来详情页永远空。
     *
     * 服务端已有真值时不会被覆盖：新值只填空位（DAO 层用 CASE WHEN 保证）。
     */
    suspend fun savePlaybackFormat(item: MediaEntity, info: FormatProbe.Info) = withContext(Dispatchers.IO) {
        if (info.isEmpty) return@withContext
        val source = sourceDao.get(item.sourceId) ?: return@withContext
        if (source.kind != SourceKind.TVBOX && source.kind != SourceKind.EMBY) return@withContext

        val targets = ArrayList<MediaEntity>(2)
        if (source.kind == SourceKind.TVBOX) {
            if (item.kind == MediaKind.EPISODE) {
                mediaDao.shellOf(item.seriesKey)?.let { targets += it }
            } else {
                targets += item
            }
        } else {
            targets += item
            if (item.kind == MediaKind.EPISODE) {
                mediaDao.shellOf(item.seriesKey)?.let { targets += it }
            }
        }
        for (target in targets) {
            mediaDao.saveFormat(target.id, info.resolution, info.hdr, info.codec, info.audio)
            // W 级：电视 ROM 吞 D 级日志，画质回写是排障时要核对的事实
            Log.w(
                "FormatProbe",
                "画质回写 ${target.title}：${info.resolution}/${info.hdr}/" +
                    "${info.codec}/${info.audio}"
            )
        }
    }

    // ---------------- 首页分类 / 浏览页 ----------------

    /** 首页画廊：每类只取最新 N 条（懒加载，避免整库刷进内存） */
    fun observeRecent(kind: String, limit: Int): Flow<List<MediaEntity>> =
        mediaDao.observeRecent(kind, limit)

    fun observeAnime(limit: Int): Flow<List<MediaEntity>> = mediaDao.observeAnime(limit)

    /** 分类浏览页分页查询：kind / genre / library 任一为 null 即不过滤该维度 */
    suspend fun byGenre(kind: String?, genre: String?, library: String?, limit: Int, offset: Int): List<MediaEntity> =
        mediaDao.byGenre(kind, genre, library, limit, offset)

    /** 某 Emby 来源已入库的媒体库清单（本地、离线）：动态分类按库分区用 */
    suspend fun embyLibraries(sourceId: Long): List<String> = mediaDao.distinctLibraries(sourceId)

    /**
     * Emby 刮削信息进程级缓存（键 sourceId:remoteId）。
     * 返回详情页时系统常把后台 Activity 整只重建，重建会重跑加载链；这条信息以往每次都联网，
     * 是返回「又刷新了一遍」的大头。命中缓存直接回，未命中才联网并写缓存；同步时清。
     */
    private val embyDetailCache = java.util.concurrent.ConcurrentHashMap<String, EmbyClient.ItemDetail>()

    /** Emby 刮削信息（导演/演员/分级/工作室），仅 Emby 源可用 */
    suspend fun embyDetail(sourceId: Long, remoteId: String): EmbyClient.ItemDetail? =
        withContext(Dispatchers.IO) {
            val src = sourceDao.get(sourceId) ?: return@withContext null
            if (src.kind != SourceKind.EMBY || src.token.isBlank()) return@withContext null
            val itemId = remoteId.removePrefix("emby:${src.id}:")
            if (itemId.isBlank() || ':' in itemId) return@withContext null
            val cacheKey = "$sourceId:$remoteId"
            embyDetailCache[cacheKey]?.let {
                return@withContext it
            }
            runCatching {
                EmbyClient(src.location, src.token, src.userId).fetchItemDetail(itemId)
            }.getOrNull()?.also {
                embyDetailCache[cacheKey] = it
            }
        }

    /** 拉单条 Emby 条目的媒体流信息写内存缓存：电影没有分集拉取，详情面板要这个单独入口 */
    suspend fun loadEmbyItemMediaInfo(sourceId: Long, remoteId: String): Boolean =
        withContext(Dispatchers.IO) {
            val src = sourceDao.get(sourceId) ?: return@withContext false
            if (src.kind != SourceKind.EMBY || src.token.isBlank()) return@withContext false
            val itemId = remoteId.removePrefix("emby:${src.id}:")
            if (itemId.isBlank() || ':' in itemId) return@withContext false
            val info = runCatching {
                EmbyClient(src.location, src.token, src.userId).fetchItemMediaInfo(itemId)
            }.getOrNull() ?: return@withContext false
            EmbyMediaCache.putAll(mapOf(remoteId to info))
            true
        }

    /** Emby 全库题材清单：直接问服务端 /Genres，仅 Emby 源可用；失败回退空列表（上层再退本地聚合） */
    suspend fun embyGenres(source: SourceEntity): List<String> = withContext(Dispatchers.IO) {
        if (source.kind != SourceKind.EMBY || source.token.isBlank()) return@withContext emptyList()
        runCatching {
            EmbyClient(source.location, source.token, source.userId).fetchGenres()
        }.getOrDefault(emptyList())
    }

    /**
     * 刮削表里的那一行：先带类别后缀的键、再老键、最后不限年份同名回落。
     * 每一步都按动画/剧类别过滤：同名动画与剧版在 year=0 时键完全相同，
     * 不过滤就会让剧版复用动画版先刮的那行。
     */
    private suspend fun storedMeta(exactKey: String, titleKeys: List<String>, want: Int): ScrapedMetaEntity? =
        runCatching {
            val exact = listOf(metaDao.byKey("$exactKey#c$want"), metaDao.byKey(exactKey))
                .firstOrNull { it != null && ScrapeCategory.compatible(want, ScrapeCategory.ofStored(it.genres)) }
            if (exact != null) return@runCatching exact
            // 同名回落：逐个键查，每个键取最新一条；类别对不上就换下一个键。
            // 这里用普通循环而不是 Sequence.mapNotNull —— 后者的 lambda 会被序列存下来，
            // 挂起调用在那种 lambda 里编译不过。
            for (key in titleKeys) {
                val row = metaDao.byTitleKeyAll(key).firstOrNull() ?: continue
                if (ScrapeCategory.compatible(want, ScrapeCategory.ofStored(row.genres))) {
                    return@runCatching row
                }
            }
            null
        }.getOrNull()

    /**
     * 只读 scraped_meta 表：不看联网刮削开关、不发请求、也不回填 media 行。
     *
     * 详情页背景图是「刮削图优先、条目自有图兜底」，而完整那次刮削排在分集/详情那条慢链之后，
     * 于是已经刮过的片子每次进页面都会先上一帧源站老图。这一层给首帧一个抢跑的入口：
     * 表里有就省掉整段慢链的时间，没有就返回 null，仍然由 [tmdbScrape] 那条完整链负责。
     */
    suspend fun scrapedMetaOf(title: String, year: Int, kind: String, genres: String = ""): TmdbClient.ScrapeResult? =
        withContext(Dispatchers.IO) {
            val query = ScrapeTitle.forSearch(title)
            val resolvedKind = scrapeKindOf(kind, title, genres)
            val want = ScrapeCategory.ofSource(genres)
            val meta = storedMeta(
                TmdbCache.keyOf(query, year, resolvedKind),
                listOf(
                    TmdbCache.titleKeyOf(query, resolvedKind),
                    TmdbCache.titleKeyOf(query, altKind(resolvedKind))
                ),
                want
            )
            meta?.toScrapeResult()
        }

    /**
     * 取一部片的刮削结果（带防频繁请求保护）。
     *
     * 拦截顺序，越靠前越省钱：
     * 1. scraped_meta 表命中 → 直接返回。这一步**不看「联网刮削」开关**：
     *    读自己盘上的数据不花钱，关掉开关只想停掉联网，不该把已经刮到的东西也藏起来。
     * 2. 开关 + 凭据都通过，才往下走：内存缓存命中 → 省掉一次数据库查询
     * 3. 同 key 并发请求去重 → 复用第一次的结果
     * 4. 都未命中才真正发网络请求，成功后落表
     *
     * [mediaId] 传入时，还会把海报/背景图/Logo/评分/简介回填到 media 行并标记 scrapedAt。
     * 注意那次回填是「只补空」的（保护 Emby 自己库里的数据），所以源站已经给了豆瓣海报时
     * TMDB 的海报进不了 media 行 —— 展示层要拿这份刮削结果，靠的是上面第 1 层的表，
     * 而不是 media 行里那几个字段。
     */
    suspend fun tmdbScrape(
        title: String,
        year: Int,
        rawKind: String,
        mediaId: Long = 0L,
        genres: String = "",
        bypassNegativeCache: Boolean = false,
        manual: Boolean = false,
        categoryOverride: Int? = null
    ): TmdbClient.ScrapeResult? = withContext(Dispatchers.IO) {
        // 清洗放在这里，而不是 TmdbClient 里面：缓存键、表键和检索词必须用同一个串，
        // 否则「（臻彩）」和「[4K]」两种后缀会算成两条，换条线路重进就白刮一次。
        // 库里的 title、详情页展示、FormatProbe 读的文件名都不动，只有发 TMDB 的这个词被洗过。
        val query = ScrapeTitle.forSearch(title)
        // 手动刮削完全尊重用户选择的类型；自动链路仍按分类名和片名特征纠正。
        val kind = if (manual) rawKind else scrapeKindOf(rawKind, title, genres)
        val exactKey = TmdbCache.keyOf(query, year, kind)
        val titleKey = TmdbCache.titleKeyOf(query, kind)
        val titleKeys = listOf(titleKey, TmdbCache.titleKeyOf(query, altKind(kind)))
        val want = categoryOverride ?: ScrapeCategory.ofSource(genres)
        val fetchKey = "$exactKey#c$want"

        // 手动刮削绕过正负缓存和表命中，必须真正发一次网络请求。
        val stored = if (manual) null else storedMeta(exactKey, titleKeys, want)
        val result = stored?.toScrapeResult() ?: run {
            // 自动刮削遵守总开关；用户在手动表单里明确点击时，只要求已配置 TMDB 凭据。
            if (!manual && ScrapeStrategy.resolve() != ScrapeEngine.TMDB) return@withContext null
            runCatching {
                TmdbCache.getOrFetch(
                    fetchKey,
                    ignoreNegative = bypassNegativeCache || manual,
                    forceRefresh = manual
                ) {
                    TmdbClient(Prefs.tmdbApiKey, Prefs.tmdbReadToken).scrape(
                        query, year, kind, want, allowAltFallback = !manual
                    )
                }
            }.getOrNull() ?: return@withContext null
        }

        val original = if (mediaId > 0L) mediaDao.get(mediaId) else null
        val now = System.currentTimeMillis()
        fun entity(
            key: String,
            itemTitleKey: String,
            queryTitle: String,
            itemKind: String,
            itemYear: Int,
            itemGenres: String = result.genres
        ) = ScrapedMetaEntity(
            scrapeKey = key,
            titleKey = itemTitleKey,
            queryTitle = queryTitle,
            kind = itemKind,
            year = itemYear,
            overview = result.overview,
            genres = itemGenres,
            rating = result.rating,
            posterUrl = result.posterUrl,
            backdropUrl = result.backdropUrl,
            logoUrl = result.logoUrl,
            tagline = result.tagline,
            directorsJson = ScrapedMetaEntity.encodePeople(result.directors),
            castJson = ScrapedMetaEntity.encodePeople(result.actors),
            scrapedAt = now
        )

        if (stored == null || manual) {
            runCatching { metaDao.upsert(entity(fetchKey, titleKey, query, kind, year)) }
        }

        if (manual && original != null) {
            val originalQuery = ScrapeTitle.forSearch(original.title)
            val originalKind = scrapeKindOf(original.kind, original.title, original.genres)
            val originalWant = ScrapeCategory.ofSource(original.genres)
            val aliasKey = "${TmdbCache.keyOf(originalQuery, original.year, originalKind)}#c$originalWant"
            if (aliasKey != fetchKey) {
                // 类别被用户修正时，别名保留源分类，确保旧自动查询仍能接受这份结果。
                val aliasGenres = if (
                    originalWant != ScrapeCategory.UNKNOWN &&
                    want != ScrapeCategory.UNKNOWN &&
                    originalWant != want
                ) original.genres else result.genres
                runCatching {
                    metaDao.upsert(
                        entity(
                            aliasKey,
                            TmdbCache.titleKeyOf(originalQuery, originalKind),
                            originalQuery,
                            originalKind,
                            original.year,
                            aliasGenres
                        )
                    )
                }
            }
        }

        if (original != null) {
            runCatching {
                if (manual) {
                    mediaDao.replaceScrapedMeta(
                        id = original.id,
                        posterUrl = result.posterUrl.ifBlank { original.posterUrl },
                        backdropUrl = result.backdropUrl.ifBlank { original.backdropUrl },
                        logoUrl = result.logoUrl.ifBlank { original.logoUrl },
                        overview = result.overview.ifBlank { original.overview },
                        genres = result.genres.ifBlank { original.genres },
                        rating = result.rating.takeIf { it > 0 } ?: original.rating,
                        scrapedAt = now
                    )
                } else {
                    // === 自动刮削走独立字段：scrapedPosterUrl / scrapedBackdropUrl ===
                    // posterUrl 永远保留源站直链（国内 CDN 可达性高），
                    // 刮削来的 image.tmdb.org 高清图存进 scraped* 字段。
                    // 分类页网格 → TMDB 优先，失败回落 posterUrl / backdropUrl（源站），
                    // 再失败才画渐变占位。首页继续观看 / 轮播图继续用 artOverrides Map。
                    mediaDao.updateScrapedMeta(
                        id = original.id,
                        posterUrl = original.posterUrl,   // 保留源站直链，不覆盖
                        backdropUrl = original.backdropUrl,
                        logoUrl = result.logoUrl.ifBlank { original.logoUrl },
                        scrapedPosterUrl = result.posterUrl,
                        scrapedBackdropUrl = result.backdropUrl,
                        overview = result.overview.ifBlank { original.overview },
                        genres = result.genres.ifBlank { original.genres },
                        rating = result.rating.takeIf { it > 0 } ?: original.rating,
                        scrapedAt = now
                    )
                }
            }
        }
        result
    }

    /**
     * 一批条目的去重键：清洗后的片名 + **不带年份**的 titleKey。
     *
     * kind 变体必须同时算 MOVIE 与 SERIES：Emby 的电影是 MOVIE，
     * TVBox 的壳一律是 SERIES（见 [browseEntity] / [vodToEntity]），
     * 同一部片在两边算出两条 titleKey，只查一种会让另一边的「已刮过」判不出来。
     */
    private fun titleKeyVariants(item: MediaEntity): List<String> {
        val query = ScrapeTitle.forSearch(item.title)
        return listOf(
            TmdbCache.titleKeyOf(query, MediaKind.MOVIE),
            TmdbCache.titleKeyOf(query, MediaKind.SERIES)
        )
    }

    /** 另一个 kind：MOVIE ↔ SERIES。同名片在两个来源下算出两条 titleKey，查表时两种都要试。 */
    private fun altKind(kind: String): String =
        if (kind == MediaKind.SERIES) MediaKind.MOVIE else MediaKind.SERIES

    /**
     * 这批条目里哪些已经刮过（scraped_meta 表命中），以及各自的 TMDB 评分。
     *
     * 判定口径与 [tmdbScrape] 的表读取一致：清洗后的片名 + 不带年份的 titleKey，
     * 所以「同名不同年」也算刮过（表里那次结果本来就会被复用），
     * 跨线路 / 跨来源的同一部片也只算一次。
     *
     * 返回 id → rating：分类页网格既要拿它打「已刮削」标，也要把评分摆到角标上。
     * 只读表，不联网、不碰内存缓存。
     */
    suspend fun scrapedIdsOf(items: List<MediaEntity>): Map<Long, Double> = withContext(Dispatchers.IO) {
        if (items.isEmpty()) return@withContext emptyMap()
        val variants = items.associate { it.id to titleKeyVariants(it) }
        val ratingByKey = HashMap<String, Double>()
        // IN 的占位符个数有上限，一批几百个键一次查完，超了分批
        variants.values.flatten().distinct().chunked(400).forEach { chunk ->
            runCatching { metaDao.byTitleKeys(chunk) }.getOrDefault(emptyList())
                .forEach { ratingByKey.putIfAbsent(it.titleKey, it.rating) }
        }
        buildMap {
            variants.forEach { (id, keys) ->
                // 两个 kind 变体谁先命中用谁的评分：同一部片两条 titleKey 存的是同一次刮削结果
                keys.firstOrNull { it in ratingByKey }?.let { put(id, ratingByKey.getValue(it)) }
            }
        }
    }

    /**
     * 刮削这条片子时用的 kind。
     *
     * TVBox 的壳一律写死 SERIES，但「电影」分类下的条目在 TMDB 那边是 movie ——
     * 用 SERIES 去搜 /search/tv 只会搜到同名剧，命中率直接归零。
     *
     * 判定顺序：源的分类名 → 片名特征。都认不出来就还按原 kind 走，
     * TmdbClient 里还有一层兜底（换 movie 再搜一遍）。
     */
    fun scrapeKindOf(item: MediaEntity): String = scrapeKindOf(item.kind, item.title, item.genres)

    /** 按「分类名 → 片名特征」纠正类型，认不出来就还按原 kind 走 */
    fun scrapeKindOf(rawKind: String, title: String, genres: String): String {
        if (rawKind != MediaKind.SERIES) return rawKind
        // 分类名（TVBox 的 vod_class / Emby 的 Genres）：带「电影/大片/院线」是电影
        if (MOVIE_CATEGORY.containsMatchIn(genres)) return MediaKind.MOVIE
        // 片名特征：「大电影」「剧场版」「第 N 部」是电影；「第 N 季」「Season N」是剧集
        if (MOVIE_TITLE.containsMatchIn(title)) return MediaKind.MOVIE
        if (SERIES_TITLE.containsMatchIn(title)) return MediaKind.SERIES
        return rawKind
    }

    /** 分类名里出现这些词就是电影类目 */
    private val MOVIE_CATEGORY = Regex("电影|大片|院线|電影|Movie")

    /** 片名里的电影特征 */
    private val MOVIE_TITLE = Regex("大电影|電影|电影版|剧场版|電影版|第\\s*[0-9一二三四五六七八九十]+\\s*部")

    /** 片名里的剧集特征 */
    private val SERIES_TITLE = Regex("第\\s*[0-9一二三四五六七八九十]+\\s*季|[Ss]eason\\s*\\d+|连续剧|连载")

    /**
     * 清空刮削数据（设置页入口）：内存缓存、`scraped_meta` 表、media 行的 scrapedAt 标记一起抹掉，
     * 让下一次进详情页重新联网。三者必须一起清，只清内存的话表还在，
     * 按钮点了等于没点。
     */
    suspend fun clearScrapeCache(): Int = withContext(Dispatchers.IO) {
        TmdbCache.clear()
        metaDao.clear()
        mediaDao.clearAllScrapeMarks()
    }

    /**
     * 本机记住的影片数。
     * 数的是 scraped_meta 而不是内存缓存：重启后内存清空但表还在，
     * 这些片子照样不会重新请求，设置页要报的是这个口径。
     */
    suspend fun scrapeCacheSize(): Int = withContext(Dispatchers.IO) {
        runCatching { metaDao.count() }.getOrDefault(0)
    }

    /** 类型标签：拆分聚合后按出现次数排序 */
    suspend fun genreTags(limit: Int = 16): List<String> =
        mediaDao.distinctGenres()
            .flatMap { it.split(" / ", "/", ",", "，", " ") }
            .map { it.trim() }
            .filter { it.isNotBlank() }
            .groupingBy { it }
            .eachCount()
            .entries
            .sortedByDescending { it.value }
            .take(limit)
            .map { it.key }

    /**
     * 按 remoteId 批量写入元数据（分批绕开 SQLite IN 占位符上限；一批 = 一次查询 +
     * 一次 insertAll + 一次 updateAll + 一次回填）。
     * 关键语义：源同步字段有值就用源的、源给空串保留 DB 已有值——重同步不把 TMDB 补好的
     * 字段冲空。优先级：Emby 自带 > TVBox 返回 > TMDB 补空。
     * 不能用 upsert(REPLACE)：删行重插会丢进度和收藏。[mergeUserState] 按手机端为准合并
     * 用户状态（本地空白才采用服务端那份），冲突经 [onUserStateConflict] 由上层回写服务端。
     * @return 库里现在的这些条目（新行带上了自增 id）
     */
    private suspend fun upsertMediaBatch(
        incoming: List<MediaEntity>,
        mergeUserState: Boolean = false,
        onUserStateConflict: ((old: MediaEntity, incoming: MediaEntity) -> Unit)? = null
    ): List<MediaEntity> {
        if (incoming.isEmpty()) return emptyList()
        val existing = mediaDao.byRemoteIds(incoming.map { it.remoteId }).associateBy { it.remoteId }
        val toInsert = ArrayList<MediaEntity>(incoming.size)
        val toUpdate = ArrayList<MediaEntity>(incoming.size)
        for (entity in incoming) {
            val old = existing[entity.remoteId]
            if (old == null) {
                toInsert += entity
            } else {
                // 本地是否已经对这条有过「态度」：有进度或收藏就算
                val localHasProgress = old.positionMs > 0L || old.lastPlayedAt > 0L
                val merged = entity.copy(
                    id = old.id,
                    // ---- 播放相关：默认始终保留已有进度，源同步不会覆盖 ----
                    // 合并用户状态时改成「手机端为准」：本地有态度就听本地的，
                    // 本地空白才用服务端那份（把网页端的记录读回来）
                    positionMs = if (mergeUserState && !localHasProgress) entity.positionMs else old.positionMs,
                    lastPlayedAt = if (mergeUserState && !localHasProgress) entity.lastPlayedAt else old.lastPlayedAt,
                    favorite = if (mergeUserState && !old.favorite) entity.favorite else old.favorite,
                    addedAt = old.addedAt,
                    durationMs = if (entity.durationMs > 0) entity.durationMs else old.durationMs,
                    // ---- 媒体元数据：源有值就用它，源给空就保留 DB 已有（可能是 TMDB 补的） ----
                    posterUrl = entity.posterUrl.ifBlank { old.posterUrl },
                    backdropUrl = entity.backdropUrl.ifBlank { old.backdropUrl },
                    logoUrl = entity.logoUrl.ifBlank { old.logoUrl },
                    overview = entity.overview.ifBlank { old.overview },
                    genres = entity.genres.ifBlank { old.genres },
                    rating = if (entity.rating > 0) entity.rating else old.rating,
                    year = if (entity.year > 0) entity.year else old.year,
                    // 列表接口常常不给演员/备注，不能让下一次同步把详情里拿到的清空
                    actors = entity.actors.ifBlank { old.actors },
                    directors = entity.directors.ifBlank { old.directors },
                    remarks = entity.remarks.ifBlank { old.remarks },
                    // 库归属：逐库同步给值就用它；回退整库同步给空时保留已有标签，不清空
                    libraryId = entity.libraryId.ifBlank { old.libraryId },
                    libraryName = entity.libraryName.ifBlank { old.libraryName }
                )
                toUpdate += merged
                if (mergeUserState && onUserStateConflict != null) {
                    // 两边不一致、且这次以本地为准的，交给上层回写服务端
                    val favoriteDiffers = old.favorite && !entity.favorite
                    val progressDiffers = localHasProgress && entity.positionMs != old.positionMs
                    if (favoriteDiffers || progressDiffers) onUserStateConflict(old, entity)
                }
            }
        }
        if (toInsert.isNotEmpty()) mediaDao.insertAll(toInsert)
        if (toUpdate.isNotEmpty()) mediaDao.updateAll(toUpdate)
        val saved = mediaDao.byRemoteIds(incoming.map { it.remoteId }).associateBy { it.remoteId }
        return incoming.map { saved[it.remoteId] ?: it }
    }

    /**
     * 整库同步的入口：按 [MEDIA_UPSERT_BATCH_SIZE] 分批走 [upsertMediaBatch]。
     *
     * 必须分批：`WHERE remoteId IN (:ids)` 的占位符个数有上限，
     * 几千条一次传进去，查询会直接失败（之前逐条写则是每条 3 次往返，600 条 ≈1800 个独立事务）。
     */
    private suspend fun upsertMediaAll(
        incoming: List<MediaEntity>,
        mergeUserState: Boolean = false,
        onUserStateConflict: ((old: MediaEntity, incoming: MediaEntity) -> Unit)? = null,
        onProgress: (Int) -> Unit = {}
    ): List<MediaEntity> {
        var done = 0
        return incoming.chunked(MEDIA_UPSERT_BATCH_SIZE).flatMap { batch ->
            val saved = upsertMediaBatch(batch, mergeUserState, onUserStateConflict)
            done += batch.size
            onProgress(done)
            saved
        }
    }

    // ---------------- Emby ----------------

    /**
     * Emby 登录并保存 token。
     * @return null 表示成功，否则返回错误信息
     */
    suspend fun embyLogin(source: SourceEntity): String? = withContext(Dispatchers.IO) {
        try {
            val client = EmbyClient(source.location)
            val auth = client.authenticate(source.username, source.password)
            sourceDao.update(
                source.copy(token = auth.token, userId = auth.userId)
            )
            null
        } catch (e: Exception) {
            e.message ?: "登录失败：请检查服务器地址、用户名或密码"
        }
    }

    /**
     * Emby 全量同步 —— 仅首次（本地为空）或强制（重新登录）时走。
     *
     * 列表阶段分页拉全库「电影 + 剧集壳」入库，分集在用户点进详情页时按需加载（loadEmbyDetail）。
     * 之后每次启动/刷新走 [syncEmbyIncremental]，只拉变化，避免反复整库重拉触发服务端限流。
     */
    suspend fun syncEmby(source: SourceEntity, onProgress: (Int, Int) -> Unit = { _, _ -> }): Int =
        withContext(Dispatchers.IO) {
            if (source.token.isBlank()) {
                throw IllegalStateException("Emby 尚未登录，请先点刷新重新登录")
            }
            val client = EmbyClient(source.location, source.token, source.userId)

            // 旧版本剧集壳的 remoteId 没带 sourceId，会与新数据重复，先清掉
            mediaDao.deleteLegacyEmbyShells(source.id)

            syncEmbyPerLibrary(client, source, null, onProgress)
        }

    /**
     * Emby 增量同步 —— 首次全量之后，启动/刷新只拉 [sinceMs] 之后新增/修改的条目。
     *
     * 复用全量的 Item→Entity 映射与批量入库（已存在条目保留进度/收藏）。
     * 不做删除校对：服务端被删的条目增量拉不到，本地残留按口径接受。
     * @return 本次更新的条数（0 表示没有变化）
     */
    suspend fun syncEmbyIncremental(
        source: SourceEntity,
        sinceMs: Long,
        onProgress: (Int, Int) -> Unit = { _, _ -> }
    ): Int = withContext(Dispatchers.IO) {
        if (source.token.isBlank()) {
            throw IllegalStateException("Emby 尚未登录，请先点刷新重新登录")
        }
        val client = EmbyClient(source.location, source.token, source.userId)
        syncEmbyPerLibrary(client, source, sinceMs, onProgress)
    }

    /**
     * 按媒体库逐个同步（全量 [sinceMs]=null / 增量非 null 共用）。
     *
     * 先 /Views 拿库清单，再逐库 ParentId 分页拉、拉时即打库标签（libraryId/libraryName）——
     * 整库递归查询不返回 ParentId，无法事后归库，故走 Yamby/openemby 这套逐库路线。
     * /Views 拿不到时回退旧整库同步（无库标签，upsert 合并时保留已有标签不清空）。
     * 跳过 playlists（播放列表库不含 Movie/Series）；库间轻微节流，避免短时间连发触发限流。
     */
    private suspend fun syncEmbyPerLibrary(
        client: EmbyClient,
        source: SourceEntity,
        sinceMs: Long?,
        onProgress: (Int, Int) -> Unit
    ): Int {
        // 同步会刷新元数据，刮削信息缓存作废，下次进详情页重新联网取
        embyDetailCache.clear()
        val pushes = EmbyStatePushes()
        val views = client.fetchViews()
        if (views.isEmpty()) {
            val items = if (sinceMs != null) client.fetchUpdated(sinceMs) { f, t -> onProgress(f, t) }
            else client.fetchLibrary { f, t -> onProgress(f, t) }
            if (items.isNotEmpty()) {
                val incoming = items.map { embyItemToEntity(source, it) }
                upsertMediaAll(incoming, mergeUserState = true, onUserStateConflict = pushes::onConflict)
            }
            syncEmbyUserState(client, source, pushes)
            pushes.flush(client)
            return items.size
        }
        val libs = views.filter { it.collectionType != "playlists" }
        var done = 0
        for ((index, lib) in libs.withIndex()) {
            val items = client.fetchLibraryItems(lib.id, sinceMs) { f, _ -> onProgress(done + f, 0) }
            if (items.isNotEmpty()) {
                upsertMediaAll(
                    items.map { embyItemToEntity(source, it, lib.id, lib.name) },
                    mergeUserState = true,
                    onUserStateConflict = pushes::onConflict
                )
                done += items.size
            }
            if (index < libs.size - 1) kotlinx.coroutines.delay(200)
        }
        onProgress(done, 0)
        syncEmbyUserState(client, source, pushes)
        pushes.flush(client)
        return done
    }

    /**
     * 读回服务端的观看历史与收藏（口径：手机端为准）。
     *
     * 媒体库同步只搬元数据，服务端那边的「看过」「收藏」在 UserData 里，
     * 不专门问一次就永远读不回来。这里多问三次：
     *   · IsPlayed    —— 网页端看完的
     *   · IsResumable —— 网页端看过没看完的
     *   · IsFavorite  —— 网页端收藏的
     *
     * 服务端不认这个 Filter 时会忽略它、退回普通列表，所以每批都要按 UserData 过滤一遍，
     * 只留真带观看/收藏状态的条目，别把整库当观看历史灌进本地。
     *
     * 合并口径是「手机端说了算」：本地已有进度或收藏就以本地为准（并回写服务端），
     * 本地空白才采用服务端那份 —— 既不会把手机上的进度冲掉，又能把别的设备上的记录读回来。
     */
    private suspend fun syncEmbyUserState(
        client: EmbyClient,
        source: SourceEntity,
        pushes: EmbyStatePushes
    ) {
        // 三路查询互不依赖，并行发（串行时同步时长=三跳之和，并行只等最慢一跳）
        coroutineScope {
            val played = async {
                runCatching { client.fetchUserItems("IsPlayed", "Movie,Episode", "DatePlayed", 60) }
                    .getOrDefault(emptyList())
            }
            val resumable = async {
                runCatching { client.fetchUserItems("IsResumable", "Movie,Episode", "DatePlayed", 60) }
                    .getOrDefault(emptyList())
            }
            val favItems = async {
                runCatching { client.fetchUserItems("IsFavorite", "Movie,Series,Episode", "SortName", 100) }
                    .getOrDefault(emptyList())
            }
            mergeUserState(client, source, pushes, played.await(), resumable.await(), favItems.await())
        }
    }

    private suspend fun mergeUserState(
        client: EmbyClient,
        source: SourceEntity,
        pushes: EmbyStatePushes,
        played: List<EmbyClient.Item>,
        resumable: List<EmbyClient.Item>,
        favItems: List<EmbyClient.Item>,
    ) {

        val watched = (played + resumable)
            .filter { it.userData.played || it.userData.positionTicks > 0L }
            .distinctBy { it.id }
        val favorites = favItems.filter { it.userData.isFavorite }
        if (watched.isEmpty() && favorites.isEmpty()) return

        // 分集条目在本地要有剧集壳：「继续观看」卡片靠壳行显示剧名，详情页也以壳行为入口
        ensureSeriesShells(client, source, watched + favorites)

        // 看过的：本地有进度以本地为准，本地空白才采用服务端的
        if (watched.isNotEmpty()) {
            upsertMediaAll(
                watched.map { embyToEntity(source, it) },
                mergeUserState = true,
                onUserStateConflict = pushes::onConflict
            )
        }

        // 收藏的：电影/剧集壳落到自己身上
        val favoritesOnSelf = favorites.filter {
            it.isSeries || it.seriesId.isBlank() || it.seriesId == it.id
        }
        if (favoritesOnSelf.isNotEmpty()) {
            upsertMediaAll(
                favoritesOnSelf.map { embyToEntity(source, it).copy(favorite = true) },
                mergeUserState = true,
                onUserStateConflict = pushes::onConflict
            )
        }

        // 分集被收藏 = 它那部剧被收藏（本地收藏只展示电影/剧集，分集落到壳上）
        for (item in favorites) {
            if (item.isSeries) continue
            if (item.seriesId.isBlank() || item.seriesId == item.id) continue
            val shell = mediaDao.byRemoteId("emby:${source.id}:${item.seriesId}") ?: continue
            if (!shell.favorite) {
                mediaDao.setFavorite(shell.id, true)
                pushes.addFavorite(item.seriesId)
            }
        }

        // 本地收藏、服务端没有的：手机端说了算，回写服务端
        val serverFavIds = HashSet<String>()
        for (item in favorites) {
            serverFavIds += item.id
            if (item.seriesId.isNotBlank() && item.seriesId != item.id) serverFavIds += item.seriesId
        }
        for (row in mediaDao.favoritesOf(source.id)) {
            val itemId = embyItemIdOf(row) ?: continue
            if (itemId !in serverFavIds) pushes.addFavorite(itemId)
        }
    }

    /**
     * 分集条目在本地要有剧集壳行：
     * 「继续观看」卡片靠壳行显示剧名，详情页也以壳行为入口（loadEmbyDetail）。
     * 壳不在本地时从服务端补一个；补不上的就跳过 —— 壳只是壳，缺了不影响别的条目。
     * 一次同步最多补 [SHELL_FETCH_LIMIT] 个，别为了几个壳把服务端打爆。
     */
    private suspend fun ensureSeriesShells(
        client: EmbyClient,
        source: SourceEntity,
        items: List<EmbyClient.Item>
    ) {
        val missing = LinkedHashSet<String>()
        for (item in items) {
            if (missing.size >= SHELL_FETCH_LIMIT) break
            if (item.isSeries) continue
            if (item.seriesId.isBlank() || item.seriesId == item.id) continue
            val key = "emby:${source.id}:${item.seriesId}"
            if (mediaDao.byRemoteId(key) == null) missing += item.seriesId
        }
        for (seriesId in missing) {
            val series = runCatching { client.fetchItemById(seriesId) }.getOrNull() ?: continue
            if (!series.isSeries) continue
            upsertMediaAll(listOf(embyToEntity(source, series)))
        }
    }

    /**
     * 「手机端为准」要回写服务端的那几笔。
     * 攒到同步末尾一次性发出去：回写是零散的，边合并边发会把请求打散。
     */
    private inner class EmbyStatePushes {
        private val favoriteIds = LinkedHashSet<String>()
        private val progressMs = LinkedHashMap<String, Long>()

        /** 本地有态度、服务端没有（或不一样），且这次以本地为准 */
        fun onConflict(old: MediaEntity, incoming: MediaEntity) {
            val itemId = embyItemIdOf(old) ?: return
            if (old.favorite && !incoming.favorite) favoriteIds += itemId
            // 进度只在这条比服务端新时才回写：服务端那条更新就别覆盖，
            // 免得把别处看到的更新进度倒灌回去
            if (old.positionMs > 0L && incoming.positionMs != old.positionMs &&
                old.lastPlayedAt >= incoming.lastPlayedAt
            ) progressMs[itemId] = old.positionMs
        }

        fun addFavorite(itemId: String) {
            favoriteIds += itemId
        }

        suspend fun flush(client: EmbyClient) {
            for ((itemId, ms) in progressMs) {
                runCatching { client.updatePlaybackPosition(itemId, ms * 10_000L) }
                    .onFailure { Log.w("EmbyReport", "进度回写失败：${it.message}") }
            }
            for (itemId in favoriteIds) {
                runCatching { client.setFavorite(itemId, true) }
                    .onFailure { Log.w("EmbyReport", "收藏回写失败：${it.message}") }
            }
        }
    }

    /**
     * Emby 条目 → 本地行。电影 / 剧集壳 / 分集三种形态都从这里出，
     * kind 与 seriesKey 跟详情页入库那套保持一致，不然「继续观看」归组归不上。
     *
     * UserData 也一并带上（续播点 / 已看 / 收藏 / 最后播放时间）：
     * 服务端那边的观看历史和收藏就在这个字段里，不解析就读不回来。
     */
    private fun embyToEntity(
        source: SourceEntity,
        item: EmbyClient.Item,
        libraryId: String = "",
        libraryName: String = ""
    ): MediaEntity {
        val isEpisode = !item.isSeries && item.seriesId.isNotBlank() && item.seriesId != item.id
        val kind = when {
            item.isSeries -> MediaKind.SERIES
            isEpisode -> MediaKind.EPISODE
            else -> MediaKind.MOVIE
        }
        return MediaEntity(
            sourceId = source.id,
            pinyinInitials = item.name.toPinyinInitials(),
            sourceName = source.name,
            uri = if (kind == MediaKind.SERIES) "" else EmbyClient.playbackUrl(source.location, item.id, source.token),
            remoteId = "emby:${source.id}:${item.id}",
            seriesKey = when {
                kind == MediaKind.SERIES -> "emby:${source.id}:${item.id}"
                isEpisode -> "emby:${source.id}:${item.seriesId}"
                else -> ""
            },
            title = item.name,
            kind = kind,
            season = item.parentIndexNumber,
            episode = item.indexNumber,
            year = item.year,
            overview = item.overview,
            posterUrl = item.posterUrl,
            backdropUrl = item.backdropUrl,
            logoUrl = item.logoUrl,
            rating = item.rating,
            genres = item.genres,
            durationMs = item.runTimeMs,
            positionMs = when {
                item.userData.positionTicks > 0L -> item.userData.positionTicks / 10_000L
                // 服务端标了「已看完」但没留续播点：记成看完的位置。
                // 本地看完的片子也是留在「继续观看」里，口径一致。
                item.userData.played && item.runTimeMs > 0L -> item.runTimeMs
                else -> 0L
            },
            lastPlayedAt = item.userData.lastPlayedMs,
            favorite = item.userData.isFavorite,
            libraryId = libraryId,
            libraryName = libraryName
        )
    }

    /** 全量与增量共用的映射（带库归属标签） */
    private fun embyItemToEntity(
        source: SourceEntity,
        item: EmbyClient.Item,
        libraryId: String = "",
        libraryName: String = ""
    ): MediaEntity = embyToEntity(source, item, libraryId, libraryName)

    /**
     * 详情页按需拉取 Emby 分集并入库。
     * @return true 表示拿到了分集
     */
    suspend fun loadEmbyDetail(source: SourceEntity, remoteId: String): Boolean =
        withContext(Dispatchers.IO) {
            // remoteId 形如 emby:{sourceId}:{itemId}
            val itemId = remoteId.removePrefix("emby:${source.id}:")
            if (itemId.isBlank() || ':' in itemId) return@withContext false
            val shell = mediaDao.byRemoteId(remoteId) ?: return@withContext false
            val seriesKey = shell.seriesKey.ifBlank { remoteId }

            val client = EmbyClient(source.location, source.token, source.userId)
            val episodes = client.fetchEpisodes(itemId)
            // 媒体流信息（分辨率/码率/音轨）不落库：写进内存缓存供详情页面板按 remoteId 读
            EmbyMediaCache.putAll(episodes.mapNotNull { ep ->
                ep.mediaInfo?.let { "emby:${source.id}:${ep.id}" to it }
            }.toMap())
            // 分集一次批量写：一部 100 集的剧之前要 300 次 DAO 往返，详情页就在这几秒里等
            // mergeUserState = true：手机端说了算 —— 本地已有的进度/收藏不被服务端覆盖，
            // 本地没有的（网页端看过的）才把服务端的填进来
            upsertMediaAll(
                episodes.mapIndexed { index, ep ->
                    MediaEntity(
                        sourceId = source.id,
                        pinyinInitials = ep.name.toPinyinInitials(),
                        sourceName = source.name,
                        uri = EmbyClient.playbackUrl(source.location, ep.id, source.token),
                        remoteId = "emby:${source.id}:${ep.id}",
                        seriesKey = seriesKey,
                        title = ep.name.ifBlank { "第 ${index + 1} 集" },
                        kind = MediaKind.EPISODE,
                        season = ep.parentIndexNumber,
                        episode = ep.indexNumber,
                        overview = ep.overview,
                        durationMs = ep.runTimeMs,
                        posterUrl = ep.posterUrl,
                        backdropUrl = shell.backdropUrl,
                        logoUrl = shell.logoUrl,
                        positionMs = when {
                            ep.userData.positionTicks > 0L -> ep.userData.positionTicks / 10_000L
                            ep.userData.played && ep.runTimeMs > 0L -> ep.runTimeMs
                            else -> 0L
                        },
                        lastPlayedAt = ep.userData.lastPlayedMs,
                        favorite = ep.userData.isFavorite,
                        libraryId = shell.libraryId,
                        libraryName = shell.libraryName
                    )
                },
                mergeUserState = true
            )
            episodes.isNotEmpty()
        }

    // ---------------- TVBox ----------------

    /** 同步 TVBox 首页列表（只入库剧集壳） */
    suspend fun syncTvBox(source: SourceEntity, onProgress: (Int) -> Unit = {}): Int =
        withContext(Dispatchers.IO) {
            val client = TvBoxClient(source.location, context)
            val list = client.homeContent()
            if (list.isEmpty()) {
                throw IllegalStateException("配置里的 spider 站点没有返回任何影片，请检查蜘蛛包与网络")
            }
            saveTvBoxVods(source, list, onProgress).size
        }

    /**
     * 启动预热：只把首页当前来源这一条 TVBox 链路的 spider 包准备到能调用
     * （落盘 → 壳 Init → 起本地代理），不请求任何站点数据、失败静默。
     * 当前来源不是 TVBox（或未选来源）时什么都不做 —— 不该为了没用上的壳跑二十多秒纯本地计算。
     *
     * 加密壳的 Init 是纯本地单核计算，电视上实测要二十多秒。放在这里跑，是为了让首页/分类/详情
     * 那几条链路走到 SpiderLoader 时直接命中进程级缓存，不再当着我的面初始化。
     *
     * 其余来源不在这里预热：切到某条 TVBox 来源时，线路列表 / 首页 / 分类本身就会走到同一把
     * [SpiderLoader] 加载锁上，预热是重复劳动。代价是远程搜索只认已加载的缓存
     * （见 TvBoxClient 的 cachedLoaderKeyOrNull），没被用过的来源不参与远程搜索。
     */
    suspend fun warmUpTvBoxSpider(sourceId: Long): Unit = withContext(Dispatchers.IO) {
        val source = runCatching { getSource(sourceId) }.getOrNull()
            ?.takeIf { it.enabled && it.kind == SourceKind.TVBOX } ?: return@withContext
        val t0 = SystemClock.elapsedRealtime()
        val result = runCatching { TvBoxClient(source.location, context).prepareSpider() }
        val cost = SystemClock.elapsedRealtime() - t0
        if (result.getOrDefault(false)) {
            Log.w("SpiderLoader", "预热完成 ${source.name} 用时 ${cost}ms")
        } else {
            Log.w("SpiderLoader", "预热未就绪 ${source.name} 用时 ${cost}ms：${result.exceptionOrNull()?.message ?: "配置无 spider 字段"}")
        }
    }

    /** 拉取 TVBox 配置里的站点（线路）列表，供首页线路切换 */
    suspend fun tvBoxSites(source: SourceEntity): List<TvBoxSite> = withContext(Dispatchers.IO) {
        if (source.kind != SourceKind.TVBOX) return@withContext emptyList()
        TvBoxClient(source.location, context).availableSites()
    }

    /** 统计某来源下 remoteId 前缀匹配的条目数（判断某 TVBox 站点是否已同步过） */
    suspend fun countByRemotePrefix(sourceId: Long, prefix: String): Int =
        mediaDao.countByRemotePrefix(sourceId, prefix)

    /**
     * 按单个站点（线路）同步首页：切换线路时按需拉取该站点内容入库。
     * 返回影片列表 + 该线路 homeContent 的分类（class），分类供首页按动态分区展示。
     *
     * [SiteHomeSync.entities] 保持源站 homeContent 的原始顺序，供首页轮播使用
     * （轮播要的是源站推荐顺序，不是库里的入库时间顺序）。
     */
    suspend fun syncTvBoxSite(
        source: SourceEntity,
        site: TvBoxSite,
        onProgress: (Int) -> Unit = {}
    ): SiteHomeSync = withContext(Dispatchers.IO) {
        val client = TvBoxClient(source.location, context)
        // 不吞异常：把站点加载失败的真实原因（壳初始化超时等）透出到 UI
        val result = client.siteHome(site)
        val entities = saveTvBoxVods(source, result.vods, onProgress)
        SiteHomeSync(result, entities)
    }

    /** 单线路首页同步结果：spider 原始结果 + 已入库实体（保持源站顺序） */
    data class SiteHomeSync(
        val result: TvBoxClient.SiteHomeResult,
        val entities: List<MediaEntity>
    )

    /**
     * 拉取某站点某分类的内容（categoryContent）。
     *
     * 浏览列表**不落库**：之前每拉一页 72 条就逐条 insert/update（一页 100+ 次 DB 往返），
     * 首页 7 个分类就是几百次写库，电视上直接表现为卡顿。
     * 这里改成内存实体（负 id）并登记到 [browseHits]，点进详情时由 [materializeRemote] 单条落库。
     */
    suspend fun tvBoxCategory(
        source: SourceEntity,
        site: TvBoxSite,
        typeId: String,
        page: Int = 1,
        extend: Map<String, String> = emptyMap()
    ): List<MediaEntity> = withContext(Dispatchers.IO) {
        if (source.kind != SourceKind.TVBOX) return@withContext emptyList()
        val vods = TvBoxClient(source.location, context).categoryContent(site, typeId, page, extend)
        // 网盘类线路同一页里常出现重复条目（同一个 vodId 出现两次），
        // 不去重会让 browseEntity 返回同一个临时负 id，列表 key 重复 → LazyRow 直接崩溃
        vods.distinctBy { it.siteKey to it.vodId }.map { browseEntity(source, it) }
    }

    /** 浏览列表 → 内存 MediaEntity（负 id），登记到 [browseHits] 供详情页落库 */
    private fun browseEntity(source: SourceEntity, vod: TvBoxClient.Vod): MediaEntity {
        val key = "${source.id}:${vod.siteKey}:${vod.vodId}"
        // 长会话浏览几千条后清一次，避免 Vod 的简介字符串常驻内存
        if (browseHits.size > 3000) {
            browseHits.clear()
            browseIds.clear()
        }
        val id = browseIds.getOrPut(key) { -browseSeq.getAndIncrement() }
        browseHits[id] = RemoteHit(source, vod)
        return MediaEntity(
            id = id,
            sourceId = 0L,
            uri = "",
            remoteId = tvboxKey(source.id, vod.siteKey, vod.vodId),
            title = vod.name,
            kind = MediaKind.SERIES,
            year = vod.year,
            overview = vod.content,
            posterUrl = vod.pic,
            backdropUrl = vod.pic,
            rating = vod.score,
            genres = vod.typeName,
            actors = vod.actors,
            directors = vod.directors,
            playSource = vod.siteName.ifBlank { vod.siteKey },
            remarks = vod.remarks
        )
    }

    /** 聚合网盘分类列表：单条 Vod 转临时浏览实体（负 ID），进详情页时会 materializeRemote 落库 */
    suspend fun insertTvboxBrowseVod(sourceId: Long, vod: TvBoxClient.Vod): MediaEntity? {
        val source = sourceDao.get(sourceId) ?: return null
        return browseEntity(source, vod)
    }

    /** 浏览临时 id 注册表（与搜索共用详情页落库入口） */
    private val browseHits = java.util.concurrent.ConcurrentHashMap<Long, RemoteHit>()
    private val browseIds = java.util.concurrent.ConcurrentHashMap<String, Long>()
    private val browseSeq = java.util.concurrent.atomic.AtomicLong(1_000_000L)

    /**
     * TVBox 列表入库（全站点聚合 / 单站点切换共用）。
     *
     * 与 Emby 共用 [upsertMediaBatch]：一次 `byRemoteIds` 查已有行 → 一次 `insertAll` /
     * 一次 `updateAll` → 一次回填 id，整批只走 3~4 次 DB 调用。
     */
    private suspend fun saveTvBoxVods(
        source: SourceEntity,
        list: List<TvBoxClient.Vod>,
        onProgress: (Int) -> Unit
    ): List<MediaEntity> {
        if (list.isEmpty()) return emptyList()
        val incoming = list.map { vod ->
            vodToEntity(source.id, vod).copy(
                pinyinInitials = vod.name.toPinyinInitials(),
                sourceName = source.name
            )
        }
        val saved = upsertMediaAll(incoming, onProgress = onProgress)
        return saved
    }

    /** TVBox 条目 → 剧集壳 MediaEntity（remoteId 带 siteKey，多站点不冲突） */
    private fun vodToEntity(sourceId: Long, vod: TvBoxClient.Vod): MediaEntity {
        val key = tvboxKey(sourceId, vod.siteKey, vod.vodId)
        return MediaEntity(
            sourceId = sourceId,
            uri = "",
            remoteId = key,
            seriesKey = key,
            title = vod.name,
            kind = MediaKind.SERIES,
            year = vod.year,
            overview = vod.content,
            posterUrl = vod.pic,
            backdropUrl = vod.pic,
            rating = vod.score,
            genres = vod.typeName,
            actors = vod.actors,
            directors = vod.directors,
            // 壳行（MOVIE/SERIES）的 playSource 存的是「线路（站点）名」，搜索页按线路分组要用它；
            // 分集行（EPISODE）仍存云盘/播放源名，详情页切线路的三处查询都带 kind='EPISODE'，两者互不影响。
            playSource = vod.siteName.ifBlank { vod.siteKey },
            remarks = vod.remarks
        )
    }

    /**
     * 聚合网盘源的分类列表：某些源（觅盘/盘搜等）searchContent 返回 vodId=quark/xunlei 这类网盘类型入口，
     * 点详情会 detailContent 返回空。这里调 categoryContent，typeId 就是入口 vodId，
     * 返回该网盘下的真实影片列表（vodId 是分享页 URL，后续点详情能正常拿到剧集）。
     */
    suspend fun loadTvBoxCategory(
        source: SourceEntity,
        siteKey: String,
        typeId: String,
        page: Int = 1
    ): Pair<List<TvBoxClient.Vod>, Int> = withContext(Dispatchers.IO) {
        val client = TvBoxClient(source.location, context)
        val list = client.categoryList(siteKey, typeId, page).filter { isVodValid(it) }
        Pair(list, list.size)
    }

    private suspend fun syncTvBoxEpisodes(seriesKey: String, incoming: List<MediaEntity>) =
        db.withTransaction {
            val existing = mediaDao.episodes(seriesKey)
            val used = HashSet<Long>()
            val updates = ArrayList<MediaEntity>()
            val additions = ArrayList<MediaEntity>()
            incoming.forEach { item ->
                val source = existing.filter { it.playSource == item.playSource && it.id !in used }
                val match = source.firstOrNull { episodeKey(it.title) == episodeKey(item.title) }
                    ?: source.firstOrNull { it.episode == item.episode }
                if (match == null) {
                    additions += item
                } else {
                    used += match.id
                    updates += match.copy(
                        uri = item.uri,
                        title = item.title,
                        season = item.season,
                        episode = item.episode,
                        overview = item.overview,
                        posterUrl = item.posterUrl,
                        backdropUrl = item.backdropUrl,
                        playSource = item.playSource,
                        pinyinInitials = item.pinyinInitials,
                        sourceName = item.sourceName,
                        videoResolution = item.videoResolution.ifBlank { match.videoResolution },
                        hdrType = item.hdrType.ifBlank { match.hdrType },
                        videoCodec = item.videoCodec.ifBlank { match.videoCodec },
                        audioType = item.audioType.ifBlank { match.audioType }
                    )
                }
            }
            val removed = existing.map { it.id }.filter { it !in used }
            if (removed.isNotEmpty()) mediaDao.deleteEpisodes(removed)
            if (updates.isNotEmpty()) mediaDao.updateAll(updates)
            if (additions.isNotEmpty()) mediaDao.insertAll(additions)
        }

    private fun episodeKey(title: String): String =
        buildString(title.length) {
            title.lowercase().forEach { if (!it.isWhitespace() && it != '.' && it != '_' && it != '-') append(it) }
        }

    /** 每次进入详情都拉取最新分集；按线路和集名合并，保留已有行的播放进度。 */
    suspend fun loadTvBoxDetail(
        source: SourceEntity,
        remoteId: String
    ): List<TvBoxClient.PlaySource> = withContext(Dispatchers.IO) {
        val (siteKey, vodId) = parseTvBoxKey(source.id, remoteId)
        val client = TvBoxClient(source.location, context)
        val detail = probedDetails.remove(remoteId) ?: client.detail(vodId, siteKey) ?: run {
            Log.e("MediaRepo", "loadTvBoxDetail：siteKey=$siteKey 详情拉取失败")
            return@withContext emptyList()
        }

        val shell = mediaDao.byRemoteId(remoteId)
        val seriesKey = shell?.seriesKey?.takeIf { it.isNotBlank() } ?: remoteId

        // 方案C 的源侧一步：CatVod 协议没有 HDR/杜比字段，能从源拿到的只有备注和分集文件名。
        // 这里先把文本推测写进壳行，详情页不播放就能显示；播放期读到真实轨道后会覆盖它。
        val textHint = buildString {
            append(detail.remarks)
            detail.playSources.forEach { src ->
                src.episodes.forEach { ep -> append(' ').append(ep.name) }
            }
        }
        val hint = FormatProbe.fromText(textHint)

        // 用详情补全海报与简介
        shell?.let {
            mediaDao.update(
                it.copy(
                    overview = detail.content.ifBlank { it.overview },
                    posterUrl = detail.pic.ifBlank { it.posterUrl },
                    backdropUrl = detail.pic.ifBlank { it.backdropUrl },
                    rating = if (detail.score > 0) detail.score else it.rating,
                    year = if (detail.year > 0) detail.year else it.year,
                    actors = detail.actors.ifBlank { it.actors },
                    directors = detail.directors.ifBlank { it.directors },
                    remarks = detail.remarks.ifBlank { it.remarks },
                    videoResolution = hint.resolution.ifBlank { it.videoResolution },
                    hdrType = hint.hdr.ifBlank { it.hdrType },
                    videoCodec = hint.codec.ifBlank { it.videoCodec },
                    audioType = hint.audio.ifBlank { it.audioType }
                )
            )
        }

        // 把所有播放源（云盘/线路）的分集都入库，每条源用 playSource 字段标记。
        // 详情页据此展示「云盘切换」选项，默认选第一条源。
        if (detail.playSources.isEmpty()) return@withContext emptyList()

        val incoming = detail.playSources.flatMapIndexed { sourceIndex, src ->
            src.episodes.mapIndexed { epIndex, ep ->
                MediaEntity(
                    sourceId = source.id,
                    uri = ep.url,
                    remoteId = "$remoteId:refresh:$sourceIndex:$epIndex:${UUID.randomUUID()}",
                    seriesKey = seriesKey,
                    title = ep.name,
                    kind = MediaKind.EPISODE,
                    season = 1,
                    episode = epIndex + 1,
                    overview = detail.content,
                    posterUrl = detail.pic,
                    backdropUrl = detail.pic,
                    playSource = src.name,
                    pinyinInitials = ep.name.toPinyinInitials(),
                    sourceName = source.name
                )
            }
        }
        if (incoming.isNotEmpty()) syncTvBoxEpisodes(seriesKey, incoming)

        detail.playSources
    }

    /** TVBox 条目唯一键：配置型源可能含多个站点，用 siteKey 区分 */
    private fun tvboxKey(sourceId: Long, siteKey: String, vodId: String): String =
        if (siteKey.isBlank()) "tvbox:$sourceId:$vodId" else "tvbox:$sourceId:$siteKey:$vodId"

    private fun parseTvBoxKey(sourceId: Long, remoteId: String): Pair<String, String> {
        val rest = remoteId.removePrefix("tvbox:$sourceId:")
        val idx = rest.indexOf(':')
        if (idx <= 0) return "" to rest
        val key = rest.substring(0, idx)
        val id = rest.substring(idx + 1)
        // 空 siteKey 的旧记录可能直接以 URL/URI 作为 vodId，不能把协议名误当成站点 key。
        if (id.startsWith("//") || key.equals("magnet", ignoreCase = true)) return "" to rest
        return key to id
    }

    // ---------------- 进度 ----------------

    suspend fun saveProgress(mediaId: Long, positionMs: Long) {
        mediaDao.saveProgress(mediaId, positionMs, System.currentTimeMillis())
    }

    suspend fun fillDuration(mediaId: Long, durationMs: Long) {
        mediaDao.fillDuration(mediaId, durationMs)
    }

    /**
     * 清除观看记录：进度与最后播放时间归零，条目随即离开「继续观看」。
     * 刻意不删媒体行 —— 分集行删掉后详情页要重新联网拉一次，代价和风险都比归零大。
     *
     * 分集行按整部剧清：列表里一部剧只露最新的那条，只归零这一条的话，
     * 同剧更早的分集会顶上来，看着就像「清除没生效」。
     */
    suspend fun clearProgress(mediaId: Long) {
        val row = mediaDao.get(mediaId)
        if (row != null && row.kind == MediaKind.EPISODE && row.seriesKey.isNotBlank()) {
            mediaDao.clearProgressBySeries(row.seriesKey)
        } else {
            mediaDao.clearProgress(mediaId)
        }
        // 服务端也要清：本地删了观看记录，网页端/别的客户端还留着「已看」就对不上了
        runCatching { clearWatchedOnEmby(row) }
    }

    // ---------------- Emby 回传：观看进度 / 已看 / 收藏 ----------------

    /**
     * 播放会话的 PlaySessionId / MediaSourceId：起播时向服务端取一次，心跳 / 停播复用。
     * 服务端按 PlaySessionId 建会话键，缺它会 HTTP 400（空键），观看时长也就无从累计。
     * 进程级缓存（repo 随共享 ViewModel 常驻），停播后摘掉，避免越积越多。
     */
    private val embySessions = java.util.concurrent.ConcurrentHashMap<Long, EmbyClient.PlaybackInfo>()

    /**
     * 起播上报（Emby 源）。非 Emby 条目返回 false，播放器据此决定要不要开进度心跳。
     * 服务端从这条请求建立播放会话，观看时长统计由此开始累计。
     */
    suspend fun reportPlaybackStartToEmby(mediaId: Long, positionMs: Long): Boolean {
        val row = mediaDao.get(mediaId) ?: return false
        val itemId = embyItemIdOf(row) ?: return false
        val client = embyClientOf(row) ?: return false
        return runCatching {
            // 先取服务端权威的 PlaySessionId / MediaSourceId（直链播放本身不带这两个值）。
            // 取不到就不建会话：这次观看时长不计，但不打断播放。
            val info = client.fetchPlaybackInfo(itemId)
            if (info == null) {
                Log.w("EmbyReport", "起播未取到 PlaySessionId，跳过会话 item=$itemId")
                return@runCatching false
            }
            embySessions[mediaId] = info
            client.reportPlaybackStart(itemId, positionMs * 10_000L, info.playSessionId, info.mediaSourceId)
            true
        }.onFailure {
            Log.w("EmbyReport", "起播上报失败：${it.message}")
        }.getOrDefault(false)
    }

    /** 播放中进度上报：服务端按位置差累计观看时长，暂停段不计 */
    suspend fun reportPlaybackProgressToEmby(mediaId: Long, positionMs: Long, paused: Boolean) {
        val row = mediaDao.get(mediaId) ?: return
        val itemId = embyItemIdOf(row) ?: return
        val client = embyClientOf(row) ?: return
        val info = embySessions[mediaId] ?: return
        runCatching {
            client.reportPlaybackProgress(itemId, positionMs * 10_000L, paused, info.playSessionId, info.mediaSourceId)
        }
            .onFailure { Log.w("EmbyReport", "进度上报失败：${it.message}") }
    }

    /**
     * 停播上报：替代旧的「离开时写一次 UserData / PlayedItems」。
     * 续播点由停播报告携带，服务端自己写入，不再单独发 UserData。
     * 看完九成按全长报位置：服务端按「看到结尾」标已看 ——
     * 保留旧 markPlayed 的九成口径，又省掉一次 PlayedItems 请求。
     * 上报失败不打断播放：这是锦上添花，不能因为它把正在看的片子搞挂。
     */
    suspend fun reportPlaybackStoppedToEmby(mediaId: Long, positionMs: Long, durationMs: Long) {
        val row = mediaDao.get(mediaId) ?: return
        val itemId = embyItemIdOf(row) ?: return
        val client = embyClientOf(row) ?: return
        val info = embySessions[mediaId]
        val watched = durationMs > 0L && positionMs >= durationMs * 9 / 10
        val ticks = (if (watched) durationMs else positionMs) * 10_000L
        runCatching {
            client.reportPlaybackStopped(itemId, ticks, info?.playSessionId.orEmpty(), info?.mediaSourceId.orEmpty())
        }
            .onFailure { Log.w("EmbyReport", "停播上报失败：${it.message}") }
        embySessions.remove(mediaId)
    }

    /** 收藏同步回服务端；非 Emby 条目直接跳过 */
    private suspend fun syncFavoriteToEmby(mediaId: Long, favorite: Boolean) {
        val row = mediaDao.get(mediaId) ?: return
        val itemId = embyItemIdOf(row) ?: return
        val client = embyClientOf(row) ?: return
        client.setFavorite(itemId, favorite)
    }

    /** 清除观看记录时把服务端那条「已看 / 续播点」也撤掉 */
    private suspend fun clearWatchedOnEmby(row: MediaEntity?) {
        val r = row ?: return
        val itemId = embyItemIdOf(r) ?: return
        val client = embyClientOf(r) ?: return
        // 两个请求各管一头：PlayedItems 撤「已看」，UserData 把续播点归零
        // （只撤「已看」的话，条目还挂在服务端的「继续观看」里）
        runCatching { client.unmarkPlayed(itemId) }
        runCatching { client.updatePlaybackPosition(itemId, 0L) }
    }

    /**
     * Emby 的条目 id：remoteId 形如 emby:{sourceId}:{itemId}。
     * 不是 Emby 条目（TVBox）返回 null，调用方据此跳过回传。
     */
    private fun embyItemIdOf(row: MediaEntity): String? {
        if (!row.remoteId.startsWith("emby:")) return null
        val parts = row.remoteId.split(':')
        if (parts.size < 3) return null
        return parts[2].takeIf { it.isNotBlank() }
    }

    /** 该条目的 Emby 客户端；来源不是 Emby 或 token 失效时返回 null */
    private suspend fun embyClientOf(row: MediaEntity): EmbyClient? {
        val src = sourceDao.get(row.sourceId) ?: return null
        if (src.kind != SourceKind.EMBY) return null
        if (src.token.isBlank()) return null
        return EmbyClient(src.location, src.token, src.userId)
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
         * 一次同步最多补多少个剧集壳。
         * 壳是从服务端单条拉的（fetchItemById），补 200 个就是 200 次请求 ——
         * 公益服那边请求量看得见，别为了几个壳把额度打满。
         */
        const val SHELL_FETCH_LIMIT = 60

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
         * 必须是进程级：播放器每开一个 Activity 都会 new 一个 MediaRepository，
         * 放实例字段会导致连播时每集都先拉一次详情。
         */
        val CLOUD_REFRESH_AT = java.util.concurrent.ConcurrentHashMap<String, Long>()

        /** 热门榜联想缓存有效期：24 小时 */
        const val HOT_SUGGEST_TTL_MS = 24 * 60 * 60 * 1000L

        /** 拼音算法版本：TinyPinyin 为 1，改动算法时 +1 触发一次性重建 */
        const val PINYIN_VERSION = 1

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
