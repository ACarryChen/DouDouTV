package com.chen.doudoutv.data

import android.content.Context
import com.chen.doudoutv.core.Prefs
import com.chen.doudoutv.data.db.AppDatabase
import com.chen.doudoutv.data.emby.EmbyClient
import com.chen.doudoutv.data.emby.EmbyMediaCache
import com.chen.doudoutv.data.format.FormatProbe
import com.chen.doudoutv.data.model.MediaEntity
import com.chen.doudoutv.data.model.MediaKind
import com.chen.doudoutv.data.model.SourceEntity
import com.chen.doudoutv.data.model.SourceKind
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.withContext

/**
 * 本地媒体库读写：列表/详情查询、收藏、播放进度、片头片尾配置、画质回写，
 * 以及播放进度/收藏向 Emby 服务端的回传与播放会话。
 */
class LibraryRepository(
    @Suppress("unused") private val context: Context,
    db: AppDatabase
) {

    private val sourceDao = db.sourceDao()
    private val mediaDao = db.mediaDao()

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

    suspend fun getMedia(id: Long): MediaEntity? = mediaDao.get(id)
    suspend fun byRemoteId(remoteId: String): MediaEntity? = mediaDao.byRemoteId(remoteId)
    suspend fun episodes(seriesKey: String): List<MediaEntity> = mediaDao.episodes(seriesKey)

    /** 分集行所属的剧集壳；壳不在库里时返回 null */
    suspend fun shellOf(seriesKey: String): MediaEntity? =
        if (seriesKey.isBlank()) null else mediaDao.shellOf(seriesKey)

    /** 写入/清除手动配置的片头时长（毫秒，0=清除），只写剧集壳行、全剧生效 */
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

    /** 统计某来源下 remoteId 前缀匹配的条目数（判断某 TVBox 站点是否已同步过） */
    suspend fun countByRemotePrefix(sourceId: Long, prefix: String): Int =
        mediaDao.countByRemotePrefix(sourceId, prefix)

    /** 首页画廊：每类只取最新 N 条（懒加载，避免整库刷进内存） */
    fun observeRecent(kind: String, limit: Int): Flow<List<MediaEntity>> =
        mediaDao.observeRecent(kind, limit)

    fun observeAnime(limit: Int): Flow<List<MediaEntity>> = mediaDao.observeAnime(limit)

    /** 分类浏览页分页查询：kind / genre / library 任一为 null 即不过滤该维度 */
    suspend fun byGenre(kind: String?, genre: String?, library: String?, limit: Int, offset: Int): List<MediaEntity> =
        mediaDao.byGenre(kind, genre, library, limit, offset)

    /** 某 Emby 来源已入库的媒体库清单（本地、离线）：动态分类按库分区用 */
    suspend fun embyLibraries(sourceId: Long): List<String> = mediaDao.distinctLibraries(sourceId)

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

    suspend fun setFavorite(id: Long, favorite: Boolean) {
        mediaDao.setFavorite(id, favorite)
        // Emby 源的收藏同步回服务端：在别的客户端/网页端也能看到同一份收藏
        runCatching { syncFavoriteToEmby(id, favorite) }
    }

    /** 从头播放：把进度归零，播放器读取后就从 0s 开始 */
    suspend fun resetPosition(id: Long) = mediaDao.saveProgress(id, 0L, 0L)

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
        }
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

    // ---------------- Emby 刮削详情（内存缓存） ----------------

    /**
     * Emby 刮削信息进程级缓存（键 sourceId:remoteId）。
     * 返回详情页时系统常把后台 Activity 整只重建，重建会重跑加载链；这条信息以往每次都联网，
     * 是返回「又刷新了一遍」的大头。命中缓存直接回，未命中才联网并写缓存；同步时清。
     */
    private val embyDetailCache = java.util.concurrent.ConcurrentHashMap<String, EmbyClient.ItemDetail>()

    fun clearEmbyDetailCache() {
        embyDetailCache.clear()
    }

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
                return@runCatching false
            }
            embySessions[mediaId] = info
            client.reportPlaybackStart(itemId, positionMs * 10_000L, info.playSessionId, info.mediaSourceId)
            true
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
}
