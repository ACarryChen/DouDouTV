package com.chen.doudoutv.data

import android.content.Context
import com.chen.doudoutv.data.db.AppDatabase
import com.chen.doudoutv.data.db.toPinyinInitials
import com.chen.doudoutv.data.emby.EmbyClient
import com.chen.doudoutv.data.emby.EmbyMediaCache
import com.chen.doudoutv.data.model.MediaEntity
import com.chen.doudoutv.data.model.MediaKind
import com.chen.doudoutv.data.model.SourceEntity
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withContext

/** Emby 源：登录、全量/增量同步、按需分集拉取与「手机端为准」的用户状态合并。 */
class EmbyRepository internal constructor(
    @Suppress("unused") private val context: Context,
    db: AppDatabase,
    private val ingest: MediaIngest,
    private val onSyncStart: () -> Unit
) {

    private val mediaDao = db.mediaDao()
    private val sourceDao = db.sourceDao()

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
        onSyncStart()
        val pushes = EmbyStatePushes()
        val views = client.fetchViews()
        if (views.isEmpty()) {
            val items = if (sinceMs != null) client.fetchUpdated(sinceMs) { f, t -> onProgress(f, t) }
            else client.fetchLibrary { f, t -> onProgress(f, t) }
            if (items.isNotEmpty()) {
                val incoming = items.map { embyItemToEntity(source, it) }
                ingest.upsertMediaAll(incoming, mergeUserState = true, onUserStateConflict = pushes::onConflict)
            }
            syncEmbyUserState(client, source, pushes)
            pushes.flush(client)
            return items.size
        }
        val libs = views.filter { it.collectionType != "playlists" }
        var done = 0
        for ((index, lib) in libs.withIndex()) {
            // 单库容错：深翻页超时/库损坏都只影响自己，不拖垮整次同步
            val items = runCatching {
                client.fetchLibraryItems(lib.id, sinceMs) { f, _ -> onProgress(done + f, 0) }
            }.getOrElse { err ->
                android.util.Log.e("MediaRepo", "Emby 库「${lib.name}」同步失败，保留已拉 $done 条：${err.message}")
                emptyList()
            }
            if (items.isNotEmpty()) {
                ingest.upsertMediaAll(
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
            ingest.upsertMediaAll(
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
            ingest.upsertMediaAll(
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
            ingest.upsertMediaAll(listOf(embyToEntity(source, series)))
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
            }
            for (itemId in favoriteIds) {
                runCatching { client.setFavorite(itemId, true) }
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
            ingest.upsertMediaAll(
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

    private fun embyItemIdOf(row: MediaEntity): String? {
        if (!row.remoteId.startsWith("emby:")) return null
        val parts = row.remoteId.split(':')
        if (parts.size < 3) return null
        return parts[2].takeIf { it.isNotBlank() }
    }

    private companion object {
        /**
         * 一次同步最多补多少个剧集壳。
         * 壳是从服务端单条拉的（fetchItemById），补 200 个就是 200 次请求 ——
         * 公益服那边请求量看得见，别为了几个壳把额度打满。
         */
        const val SHELL_FETCH_LIMIT = 60
    }
}
