package com.chen.doudoutv.data

import com.chen.doudoutv.data.db.AppDatabase
import com.chen.doudoutv.data.db.toPinyinInitials
import com.chen.doudoutv.data.model.MediaEntity
import com.chen.doudoutv.data.model.MediaKind
import com.chen.doudoutv.data.model.SourceEntity
import com.chen.doudoutv.data.tvbox.TvBoxClient

/** 批量入库的单批条数：`IN (:ids)` 的占位符个数有上限，整库一次传会让查询直接失败 */
private const val MEDIA_UPSERT_BATCH_SIZE = 200

/**
 * 媒体条目入库的共享实现：Emby 同步、TVBox 列表、远程搜索结果落库都走这里。
 * 关键语义：源同步字段有值就用源的、源给空串保留 DB 已有值；合并用户状态时手机端为准。
 */
internal class MediaIngest(private val db: AppDatabase) {

    private val mediaDao = db.mediaDao()

    /** 按 remoteId 批量写入元数据（分批绕开 SQLite IN 占位符上限） */
    suspend fun upsertMediaBatch(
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

    /** 整库同步的入口：按 [MEDIA_UPSERT_BATCH_SIZE] 分批走 [upsertMediaBatch] */
    suspend fun upsertMediaAll(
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

    /**
     * TVBox 列表入库（全站点聚合 / 单站点切换共用）。
     * 只过滤 isVodValid=false 的占位行；isFolder=true 必须保留，首页动态分类入口靠它展示。
     */
    suspend fun saveTvBoxVods(
        source: SourceEntity,
        list: List<TvBoxClient.Vod>,
        onProgress: (Int) -> Unit
    ): List<MediaEntity> {
        if (list.isEmpty()) return emptyList()
        val filtered = list.filter { isVodValid(it) }
        if (filtered.isEmpty()) return emptyList()
        val incoming = filtered.map { vod ->
            vodToEntity(source.id, vod).copy(
                pinyinInitials = vod.name.toPinyinInitials(),
                sourceName = source.name
            )
        }
        return upsertMediaAll(incoming, onProgress = onProgress)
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

    /** 过滤掉爬虫返回的无效条目：聚合网盘源常返回「已失效」「链接过期」「被和谐」这类占位行 */
    private val invalidMarkers = arrayOf(
        "无效", "失效", "已失效", "过期", "已过期", "被和谐", "已删除", "链接失效",
        "无法播放", "不能播放", "播放不了", "已下架", "资源已失效", "敏感词",
        "违规", "侵权", "无法访问"
    )

    fun isVodValid(vod: TvBoxClient.Vod): Boolean {
        val remarks = vod.remarks
        if (remarks.isBlank()) return true  // 无备注 = 默认有效
        return invalidMarkers.none { remarks.contains(it) }
    }
}

/** TVBox 条目唯一键：配置型源可能含多个站点，用 siteKey 区分 */
internal fun tvboxKey(sourceId: Long, siteKey: String, vodId: String): String =
    if (siteKey.isBlank()) "tvbox:$sourceId:$vodId" else "tvbox:$sourceId:$siteKey:$vodId"

internal fun parseTvBoxKey(sourceId: Long, remoteId: String): Pair<String, String> {
    val rest = remoteId.removePrefix("tvbox:$sourceId:")
    val idx = rest.indexOf(':')
    if (idx <= 0) return "" to rest
    val key = rest.substring(0, idx)
    val id = rest.substring(idx + 1)
    // 空 siteKey 的旧记录可能直接以 URL/URI 作为 vodId，不能把协议名误当成站点 key。
    if (id.startsWith("//") || key.equals("magnet", ignoreCase = true)) return "" to rest
    return key to id
}
