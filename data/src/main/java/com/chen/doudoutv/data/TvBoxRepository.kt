package com.chen.doudoutv.data

import android.content.Context
import android.util.Log
import androidx.room.withTransaction
import com.chen.doudoutv.data.db.AppDatabase
import com.chen.doudoutv.data.db.toPinyinInitials
import com.chen.doudoutv.data.format.FormatProbe
import com.chen.doudoutv.data.model.MediaEntity
import com.chen.doudoutv.data.model.MediaKind
import com.chen.doudoutv.data.model.SourceKind
import com.chen.doudoutv.data.tvbox.TvBoxClient
import com.chen.doudoutv.data.tvbox.TvBoxClient.TvBoxSite
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.util.UUID

/**
 * TVBox 源的在线操作：首页同步、分类浏览（内存实体）、详情分集按需入库、
 * 以及分类入口 / 正常片的响应结构判定。
 */
class TvBoxRepository internal constructor(
    private val context: Context,
    private val db: AppDatabase,
    private val ingest: MediaIngest,
    private val hits: RemoteHitStore
) {

    private val sourceDao = db.sourceDao()
    private val mediaDao = db.mediaDao()

    data class TvBoxCategoryRef(
        val sourceId: Long,
        val siteKey: String,
        val typeId: String,
        val typeName: String
    )

    data class TvBoxRoute(val mediaId: Long, val category: TvBoxCategoryRef? = null)

    /** 按源站响应结构统一判断 TVBox 分类入口与详情，不依赖网盘名称。 */
    suspend fun resolveTvBoxRoute(mediaId: Long): TvBoxRoute? = withContext(Dispatchers.IO) {
        val resolvedId = if (mediaId < 0) {
            hits.materialize(mediaId, ingest) ?: return@withContext null
        } else {
            mediaId
        }
        val media = mediaDao.get(resolvedId) ?: return@withContext null
        if (!media.remoteId.startsWith("tvbox:")) return@withContext TvBoxRoute(resolvedId)

        val source = sourceDao.get(media.sourceId) ?: return@withContext TvBoxRoute(resolvedId)
        if (source.kind != SourceKind.TVBOX) return@withContext TvBoxRoute(resolvedId)
        val hit = hits.remote(mediaId) ?: hits.browse(mediaId)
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
        val TAG = "ResolveRoute"

        // 分支 A：爬虫原始标记为分类入口（CatVod protocol 的 vod_folder / cate / type_flag=1）
        if (hit?.vod?.isFolder == true) {
            Log.d(TAG, "[${media.title}] 分支 A → hit.vod.isFolder=true，判分类入口")
            return@withContext TvBoxRoute(resolvedId, category)
        }
        if (hit?.vod?.playSources?.isNotEmpty() == true) return@withContext TvBoxRoute(resolvedId)
        if (media.seriesKey.isNotBlank() && mediaDao.episodes(media.seriesKey).isNotEmpty()) {
            return@withContext TvBoxRoute(resolvedId)
        }

        val client = TvBoxClient(source.location, context)
        val detail = runCatching { client.detail(vodId, siteKey) }.getOrNull()
        if (detail?.playSources?.isNotEmpty() == true) {
            hits.putProbed(media.remoteId, detail)
            return@withContext TvBoxRoute(resolvedId)
        }
        hits.removeProbed(media.remoteId)

        // 分支 B（兜底）：detail probe 拿不到 playSources，退到 categoryList 试试。
        // 这里**必须加 title 校验**：某些源站的 categoryList 传具体 vodId 时会错误返回
        // 「该 vod 所在分类下的所有片」（而不是空列表），导致一部正常片被误判成分类入口。
        // 只有 categoryList 首条 title 和当前条完全匹配（或 title 就是这个分类名），
        // 才真的是分类入口。
        val list = runCatching { client.categoryList(siteKey, vodId, 1) }.getOrNull()
        if (!list.isNullOrEmpty()) {
            val firstTitle = list.firstOrNull()?.name
            val isExactMatch = firstTitle == media.title
            Log.d(
                TAG,
                "[${media.title}] 分支 B → detail 无 playSources, categoryList 返回 ${list.size} 条, " +
                    "首条='$firstTitle', 完全匹配=$isExactMatch → ${if (isExactMatch) "判分类入口" else "判正常片(title 不匹配, 源站可能返回了同分类列表)"}"
            )
            if (isExactMatch) {
                return@withContext TvBoxRoute(resolvedId, category)
            }
        } else {
            Log.d(TAG, "[${media.title}] 分支 B → detail 无 playSources, categoryList 空 → 判正常片")
        }
        TvBoxRoute(resolvedId)
    }

    // ---------------- TVBox 同步 / 浏览 / 详情 ----------------

    /** 同步 TVBox 首页列表（只入库剧集壳） */
    suspend fun syncTvBox(source: com.chen.doudoutv.data.model.SourceEntity, onProgress: (Int) -> Unit = {}): Int =
        withContext(Dispatchers.IO) {
            val client = TvBoxClient(source.location, context)
            val list = client.homeContent()
            if (list.isEmpty()) {
                throw IllegalStateException("配置里的 spider 站点没有返回任何影片，请检查蜘蛛包与网络")
            }
            ingest.saveTvBoxVods(source, list, onProgress).size
        }

    /**
     * 按单个站点（线路）同步首页：切换线路时按需拉取该站点内容入库。
     * 返回影片列表 + 该线路 homeContent 的分类（class），分类供首页按动态分区展示。
     *
     * [SiteHomeSync.entities] 保持源站 homeContent 的原始顺序，供首页轮播使用
     * （轮播要的是源站推荐顺序，不是库里的入库时间顺序）。
     */
    suspend fun syncTvBoxSite(
        source: com.chen.doudoutv.data.model.SourceEntity,
        site: TvBoxSite,
        onProgress: (Int) -> Unit = {}
    ): SiteHomeSync = withContext(Dispatchers.IO) {
        val client = TvBoxClient(source.location, context)
        // 不吞异常：把站点加载失败的真实原因（壳初始化超时等）透出到 UI
        val result = client.siteHome(site)
        val entities = ingest.saveTvBoxVods(source, result.vods, onProgress)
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
     * 这里改成内存实体（负 id）并登记到 [hits]，点进详情时由 materialize 单条落库。
     */
    suspend fun tvBoxCategory(
        source: com.chen.doudoutv.data.model.SourceEntity,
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

    /** 浏览列表 → 内存 MediaEntity（负 id），登记到 hits 供详情页落库 */
    private fun browseEntity(source: com.chen.doudoutv.data.model.SourceEntity, vod: TvBoxClient.Vod): MediaEntity {
        val key = "${source.id}:${vod.siteKey}:${vod.vodId}"
        val id = hits.registerBrowse(key, RemoteHit(source, vod))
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

    /**
     * 聚合网盘源的分类列表：某些源（觅盘/盘搜等）searchContent 返回 vodId=quark/xunlei 这类网盘类型入口，
     * 点详情会 detailContent 返回空。这里调 categoryContent，typeId 就是入口 vodId，
     * 返回该网盘下的真实影片列表（vodId 是分享页 URL，后续点详情能正常拿到剧集）。
     */
    suspend fun loadTvBoxCategory(
        source: com.chen.doudoutv.data.model.SourceEntity,
        siteKey: String,
        typeId: String,
        page: Int = 1
    ): Pair<List<TvBoxClient.Vod>, Int> = withContext(Dispatchers.IO) {
        val client = TvBoxClient(source.location, context)
        val list = client.categoryList(siteKey, typeId, page).filter { ingest.isVodValid(it) }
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
        source: com.chen.doudoutv.data.model.SourceEntity,
        remoteId: String
    ): List<TvBoxClient.PlaySource> = withContext(Dispatchers.IO) {
        val (siteKey, vodId) = parseTvBoxKey(source.id, remoteId)
        val client = TvBoxClient(source.location, context)
        val detail = hits.takeProbed(remoteId) ?: client.detail(vodId, siteKey) ?: return@withContext emptyList()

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
}
