package com.chen.doudoutv.data

import com.chen.doudoutv.core.Prefs
import com.chen.doudoutv.data.db.AppDatabase
import com.chen.doudoutv.data.db.ScrapedMetaEntity
import com.chen.doudoutv.data.model.MediaEntity
import com.chen.doudoutv.data.model.MediaKind
import com.chen.doudoutv.data.scrape.ScrapeEngine
import com.chen.doudoutv.data.scrape.ScrapeStrategy
import com.chen.doudoutv.data.tmdb.ScrapeCategory
import com.chen.doudoutv.data.tmdb.ScrapeTitle
import com.chen.doudoutv.data.tmdb.TmdbCache
import com.chen.doudoutv.data.tmdb.TmdbClient
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * TMDB 刮削与 scraped_meta 表读写。
 * 只读表的口径（[scrapedMetaOf]）不看联网开关、不发请求；
 * 完整链路（[tmdbScrape]）按拦截顺序先表、再缓存、再去重、最后才联网。
 */
class ScrapeRepository(db: AppDatabase) {

    private val mediaDao = db.mediaDao()
    private val metaDao = db.scrapedMetaDao()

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
            posterUrls = ScrapedMetaEntity.encodeUrls(
                result.posterUrls.ifEmpty { listOf(result.posterUrl) }
            ),
            backdropUrl = result.backdropUrl,
            backdropUrls = ScrapedMetaEntity.encodeUrls(
                result.backdropUrls.ifEmpty { listOf(result.backdropUrl) }
            ),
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
     * TVBox 的壳一律是 SERIES（见 MediaIngest.vodToEntity / browseEntity），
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
     * 后台补录横版多图：老缓存行只有单张 backdropUrl 时，TV 端全屏画廊需要多张横版背景。
     * 只发一次网络请求并把结果写回 scraped_meta 的 backdropUrl/backdropUrls 两列，
     * 不覆盖其余刮削字段；用户手动选中的背景图由 Prefs 单独记忆，不在这里改写。
     */
    suspend fun refreshBackdrops(
        title: String,
        year: Int,
        rawKind: String,
        genres: String = ""
    ): TmdbClient.ScrapeResult? = withContext(Dispatchers.IO) {
        if (ScrapeStrategy.resolve() != ScrapeEngine.TMDB) return@withContext null
        val query = ScrapeTitle.forSearch(title)
        val kind = scrapeKindOf(rawKind, title, genres)
        val want = ScrapeCategory.ofSource(genres)
        val exactKey = TmdbCache.keyOf(query, year, kind)
        val titleKeys = listOf(TmdbCache.titleKeyOf(query, kind), TmdbCache.titleKeyOf(query, altKind(kind)))
        val fetchKey = "$exactKey#c$want"
        val fresh = runCatching {
            TmdbCache.getOrFetch(fetchKey, ignoreNegative = true, forceRefresh = true) {
                TmdbClient(Prefs.tmdbApiKey, Prefs.tmdbReadToken).scrape(
                    query, year, kind, want, allowAltFallback = true
                )
            }
        }.getOrNull() ?: return@withContext null
        if (fresh.backdropUrls.size <= 1) return@withContext fresh
        runCatching {
            val stored = storedMeta(exactKey, titleKeys, want)
            if (stored != null) {
                metaDao.updateBackdrops(
                    stored.scrapeKey,
                    fresh.backdropUrl,
                    ScrapedMetaEntity.encodeUrls(fresh.backdropUrls)
                )
            }
        }
        fresh
    }

    /**
     * 清空刮削数据（设置页入口）：内存缓存、`scraped_meta` 表、media 行的 scrapedAt 标记一起抹掉，
     * 让下一次进详情页重新联网。三者必须一起清，只清内存的话表还在，按钮点了等于没点。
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
}
