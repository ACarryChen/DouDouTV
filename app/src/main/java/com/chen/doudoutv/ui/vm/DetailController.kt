package com.chen.doudoutv.ui.vm

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.chen.doudoutv.core.AppResult
import com.chen.doudoutv.core.appResultOf
import com.chen.doudoutv.core.valueOrNull
import com.chen.doudoutv.data.TvBoxRepository
import com.chen.doudoutv.data.emby.EmbyClient
import com.chen.doudoutv.data.emby.EmbyMediaCache
import com.chen.doudoutv.data.model.MediaEntity
import com.chen.doudoutv.data.model.SourceEntity
import com.chen.doudoutv.data.tvbox.TvBoxClient
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.launch

/** 详情页数据拉取、分集查询、Emby 媒体流补填与路由判定。 */
internal class DetailController(
    private val ctx: VmContext,
    private val graph: com.chen.doudoutv.AppGraph
) {
    private val scope = ctx.scope
    private val sourceRepo = graph.sources
    private val libraryRepo = graph.library
    private val embyRepo = graph.emby
    private val tvboxRepo = graph.tvbox

    suspend fun loadTvBoxDetail(sourceId: Long, remoteId: String): List<TvBoxClient.PlaySource> {
        val src = sourceRepo.getSource(sourceId) ?: return emptyList()
        return when (val r = appResultOf { tvboxRepo.loadTvBoxDetail(src, remoteId) }) {
            is AppResult.Success -> r.value
            is AppResult.Failure -> {
                ctx.message = "获取详情失败：${r.error.message ?: "网络或接口异常"}"
                emptyList()
            }
        }
    }

    suspend fun loadEmbyEpisodes(sourceId: Long, remoteId: String): Boolean {
        val src = sourceRepo.getSource(sourceId) ?: return false
        return when (val r = appResultOf { embyRepo.loadEmbyDetail(src, remoteId) }) {
            is AppResult.Success -> r.value
            is AppResult.Failure -> {
                ctx.message = "获取分集失败：${r.error.message ?: "网络或接口异常"}"
                false
            }
        }
    }

    suspend fun episodesOf(seriesKey: String): List<MediaEntity> = libraryRepo.episodes(seriesKey)

    fun embyMediaInfoOf(remoteId: String): EmbyClient.MediaInfo? = EmbyMediaCache.get(remoteId)

    var embyMediaInfoTick by mutableStateOf(0)
        private set

    private val embyMediaInfoTried =
        java.util.Collections.newSetFromMap(java.util.concurrent.ConcurrentHashMap<String, Boolean>())

    fun ensureEmbyMediaInfoBackground(sourceId: Long, remoteId: String, seriesKey: String) {
        if (!embyMediaInfoTried.add(seriesKey)) return
        scope.launch {
            val first = libraryRepo.episodes(seriesKey).firstOrNull() ?: return@launch
            if (EmbyMediaCache.get(first.remoteId) != null) return@launch
            val src = sourceRepo.getSource(sourceId) ?: return@launch
            if (appResultOf { embyRepo.loadEmbyDetail(src, remoteId) }.valueOrNull() == true) {
                embyMediaInfoTick++
            } else {
                embyMediaInfoTried.remove(seriesKey)
            }
        }
    }

    fun ensureEmbyItemInfoBackground(sourceId: Long, remoteId: String) {
        if (EmbyMediaCache.get(remoteId) != null) return
        if (!embyMediaInfoTried.add(remoteId)) return
        scope.launch {
            if (appResultOf { libraryRepo.loadEmbyItemMediaInfo(sourceId, remoteId) }.valueOrNull() == true) {
                embyMediaInfoTick++
            } else {
                embyMediaInfoTried.remove(remoteId)
            }
        }
    }

    suspend fun shellOf(seriesKey: String): MediaEntity? = libraryRepo.shellOf(seriesKey)
    suspend fun setIntroSkip(seriesKey: String, ms: Long): Boolean = libraryRepo.setIntroSkip(seriesKey, ms)
    suspend fun seasonsOf(seriesKey: String): List<Int> = libraryRepo.seasons(seriesKey)
    suspend fun playSourcesOf(seriesKey: String): List<String> = libraryRepo.playSourcesOf(seriesKey)
    suspend fun episodesBySource(seriesKey: String, playSource: String): List<MediaEntity> =
        libraryRepo.episodesBySource(seriesKey, playSource)
    suspend fun mediaOf(id: Long): MediaEntity? = libraryRepo.getMedia(id)
    fun seedMediaFlow(id: Long): Flow<MediaEntity?> = libraryRepo.observeMedia(id)
    suspend fun sourceOf(id: Long): SourceEntity? = sourceRepo.getSource(id)
    suspend fun resolveTvBoxRoute(id: Long): TvBoxRepository.TvBoxRoute? = tvboxRepo.resolveTvBoxRoute(id)

    suspend fun embyDetailOf(sourceId: Long, remoteId: String): EmbyClient.ItemDetail? =
        libraryRepo.embyDetail(sourceId, remoteId)
}
