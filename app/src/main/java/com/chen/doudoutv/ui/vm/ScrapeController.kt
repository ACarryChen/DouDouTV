package com.chen.doudoutv.ui.vm

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.chen.doudoutv.data.model.MediaEntity
import com.chen.doudoutv.data.scrape.ScrapeStrategy
import com.chen.doudoutv.data.tmdb.TmdbClient
import com.chen.doudoutv.ui.BatchScrapeState
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/** TMDB 刮削、批量刮削进度与刮削缓存。 */
internal class ScrapeController(private val ctx: VmContext) {
    private val scope = ctx.scope
    private val scrapeRepo = ctx.graph.scrape

    /** 当前刮削引擎：启动时判定，设置页改凭据后会刷新 */
    var scrapeEngine by mutableStateOf(ScrapeStrategy.engine)
        private set

    fun refreshScrapeEngine() {
        scrapeEngine = ScrapeStrategy.refresh()
    }

    suspend fun tmdbScrape(
        title: String,
        year: Int,
        kind: String,
        mediaId: Long = 0L,
        genres: String = ""
    ): TmdbClient.ScrapeResult? =
        scrapeRepo.tmdbScrape(title, year, kind, mediaId, genres)

    suspend fun tmdbScrapeManual(
        title: String,
        year: Int,
        kind: String,
        mediaId: Long,
        genres: String = "",
        categoryOverride: Int? = null
    ): TmdbClient.ScrapeResult? =
        scrapeRepo.tmdbScrape(
            title = title,
            year = year,
            rawKind = kind,
            mediaId = mediaId,
            genres = genres,
            manual = true,
            categoryOverride = categoryOverride
        )

    suspend fun tmdbCached(
        title: String,
        year: Int,
        kind: String,
        genres: String = ""
    ): TmdbClient.ScrapeResult? = scrapeRepo.scrapedMetaOf(title, year, kind, genres)

    suspend fun refreshBackdrops(
        title: String,
        year: Int,
        kind: String,
        genres: String = ""
    ): TmdbClient.ScrapeResult? = scrapeRepo.refreshBackdrops(title, year, kind, genres)

    suspend fun clearScrapeCache(): Int = scrapeRepo.clearScrapeCache()

    var batchState by mutableStateOf(BatchScrapeState())
        private set

    var scrapeEpoch by mutableStateOf(0)
        private set

    private var batchJob: Job? = null

    suspend fun scrapedIdsOf(items: List<MediaEntity>): Map<Long, Double> = scrapeRepo.scrapedIdsOf(items)

    fun startBatchScrape(items: List<MediaEntity>) {
        if (batchState.running) return
        if (items.isEmpty()) {
            ctx.message = "当前分类还没有内容"
            return
        }
        batchJob?.cancel()
        batchJob = scope.launch {
            val already = scrapeRepo.scrapedIdsOf(items)
            batchState = BatchScrapeState(
                running = true,
                total = items.size,
                skipped = already.size
            )
            var hit = 0
            var miss = 0
            var done = already.size
            try {
                for (item in items) {
                    if (item.id in already) continue
                    val kind = scrapeRepo.scrapeKindOf(item)
                    val result = scrapeRepo.tmdbScrape(
                        item.title, item.year, kind, 0L, item.genres,
                        bypassNegativeCache = true
                    )
                    if (result != null) hit++ else miss++
                    done++
                    batchState = batchState.copy(done = done, hit = hit, miss = miss)
                    delay(BATCH_GAP_MS)
                }
            } finally {
                batchState = batchState.copy(running = false)
                scrapeEpoch++
            }
        }
    }

    fun cancelBatchScrape() {
        batchJob?.cancel()
        batchJob = null
        batchState = batchState.copy(running = false)
    }

    suspend fun scrapeCacheSize(): Int = scrapeRepo.scrapeCacheSize()

    private companion object {
        /** 批量刮削每部之间的间隔 */
        const val BATCH_GAP_MS = 300L
    }
}
