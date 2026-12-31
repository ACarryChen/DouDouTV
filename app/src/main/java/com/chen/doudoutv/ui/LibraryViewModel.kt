package com.chen.doudoutv.ui

import android.app.Application
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.chen.doudoutv.AppGraph
import com.chen.doudoutv.data.TvBoxRepository
import com.chen.doudoutv.data.emby.EmbyClient
import com.chen.doudoutv.data.model.MediaEntity
import com.chen.doudoutv.data.model.SourceEntity
import com.chen.doudoutv.data.model.SourceKind
import com.chen.doudoutv.data.pair.PairedSaveRequest
import com.chen.doudoutv.data.pair.PairedSaveResult
import com.chen.doudoutv.data.pair.SourcePairHandler
import com.chen.doudoutv.data.tvbox.CatVodResultParser
import com.chen.doudoutv.data.tvbox.TvBoxClient
import com.chen.doudoutv.data.tvbox.TvBoxClient.TvBoxSite
import com.chen.doudoutv.ui.vm.DetailController
import com.chen.doudoutv.ui.vm.HomeFeedController
import com.chen.doudoutv.ui.vm.HomeSelectionController
import com.chen.doudoutv.ui.vm.HomeState
import com.chen.doudoutv.ui.vm.LibraryFlows
import com.chen.doudoutv.ui.vm.ScrapeController
import com.chen.doudoutv.ui.vm.SearchController
import com.chen.doudoutv.ui.vm.SourceSyncController
import com.chen.doudoutv.ui.vm.VmContext
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch

/**
 * 批量刮削进度（分类页一次只刮当前分类已加载出来的那批）。
 *
 * [skipped] 是「已经刮过、按口径要跳过」的条数，不计入 [total]，
 * 所以进度分母是真正要发请求的条数。
 */
data class BatchScrapeState(
    val running: Boolean = false,
    val total: Int = 0,
    val done: Int = 0,
    val hit: Int = 0,
    val miss: Int = 0,
    val skipped: Int = 0
)

/**
 * 界面层唯一入口：保留原有的状态与动作 API，实际实现按职责拆分到
 * [HomeSelectionController] / [HomeFeedController] / [SourceSyncController] /
 * [DetailController] / [SearchController] / [ScrapeController]。
 */
class LibraryViewModel(app: Application) : AndroidViewModel(app) {

    companion object {
        const val CATEGORY_PREVIEW_BATCH = HomeFeedController.CATEGORY_PREVIEW_BATCH
        const val BATCH_GAP_MS = 300L

        /**
         * 进程级唯一实例：MainActivity 进出播放器会被系统反复重建，
         * 挂在 Activity 上的 ViewModel 每回换一个会丢线路绑定与分类分页缓存。
         */
        fun shared(app: Application): LibraryViewModel = synchronized(this) {
            instance ?: LibraryViewModel(app).also { instance = it }
        }

        private var instance: LibraryViewModel? = null
    }

    private val graph = AppGraph.of(app)
    private val ctx = VmContext(app, viewModelScope, graph)
    private val flows = LibraryFlows(viewModelScope, graph)
    private val homeState = HomeState()
    private val homeFeed = HomeFeedController(ctx, homeState, flows)
    private val homeSelection = HomeSelectionController(ctx, homeState, flows, homeFeed)
    private val sourceSync = SourceSyncController(ctx, flows, homeState, homeFeed, homeSelection)
    private val detail = DetailController(ctx, graph)
    private val search = SearchController(ctx, homeState, flows)
    private val scrape = ScrapeController(ctx)

    // ---------- 数据流 ----------

    val sources: StateFlow<List<SourceEntity>> get() = flows.sources
    val enabledSources: StateFlow<List<SourceEntity>> get() = flows.enabledSources
    val library: StateFlow<List<MediaEntity>> get() = flows.library
    val libraryCount: StateFlow<Int> get() = flows.libraryCount
    val continueWatching: StateFlow<List<MediaEntity>> get() = flows.continueWatching
    val featured: StateFlow<List<MediaEntity>> get() = flows.featured
    val favorites: StateFlow<List<MediaEntity>> get() = flows.favorites
    val recentMovies: StateFlow<List<MediaEntity>> get() = flows.recentMovies
    val recentSeries: StateFlow<List<MediaEntity>> get() = flows.recentSeries
    val recentAnime: StateFlow<List<MediaEntity>> get() = flows.recentAnime

    // ---------- 共享界面信号 ----------

    var message: String?
        get() = ctx.message
        set(value) { ctx.message = value }

    val scanning: Boolean get() = ctx.scanning
    val syncingSourceIds: Map<Long, Boolean> get() = ctx.syncingSourceIds
    fun isSourceSyncing(id: Long): Boolean = sourceSync.isSourceSyncing(id)
    val scanMessage: String get() = ctx.scanMessage
    val scanFetched: Int get() = ctx.scanFetched
    val scanTotal: Int get() = ctx.scanTotal
    val hideEpoch: Int get() = ctx.hideEpoch

    // ---------- 来源页派生数据 ----------

    val sourceCounts: Map<Long, Int> get() = sourceSync.sourceCounts
    val sourceLastSync: Map<Long, Long> get() = sourceSync.sourceLastSync
    fun lastSyncOf(sourceId: Long): Long = sourceSync.lastSyncOf(sourceId)

    // ---------- 首页来源 / 线路 ----------

    val homeSourceId: Long? get() = homeState.homeSourceId
    val homeSiteKey: String? get() = homeState.homeSiteKey
    val homeSitesBySource: Map<Long, List<TvBoxSite>> get() = homeSelection.homeSitesBySource
    val homeSitesLoading: Boolean get() = homeSelection.homeSitesLoading
    val homeSiteLoading: Boolean get() = homeSelection.homeSiteLoading
    val homeSitesError: String? get() = homeSelection.homeSitesError
    val homeCategories: List<CatVodResultParser.ClassItem> get() = homeSelection.homeCategories
    val homeFilters: Map<String, List<CatVodResultParser.FilterGroup>> get() = homeSelection.homeFilters
    val siteHomeItems: List<MediaEntity> get() = homeSelection.siteHomeItems
    val activeCategoryId: String? get() = homeState.activeCategoryId

    fun selectHomeSource(sourceId: Long?) = homeSelection.selectHomeSource(sourceId)
    fun selectHomeSite(siteKey: String?, site: TvBoxSite? = null) = homeSelection.selectHomeSite(siteKey, site)
    fun ensureHomeSites(sourceId: Long) = homeSelection.ensureHomeSites(sourceId)
    fun reloadHomeSites(sourceId: Long) = homeSelection.reloadHomeSites(sourceId)
    suspend fun allSitesForSource(sourceId: Long): List<TvBoxSite> = homeSelection.allSitesForSource(sourceId)
    fun filterForHome(list: List<MediaEntity>): List<MediaEntity> = homeSelection.filterForHome(list)
    fun effectiveHomeSourceId(): Long? = homeSelection.effectiveHomeSourceId()

    // ---------- 分类 / 分页 ----------

    val categoryVods: Map<String, List<MediaEntity>> get() = homeFeed.categoryVods
    val categoryPreviewLoading: Map<String, Boolean> get() = homeFeed.categoryPreviewLoading
    val categoryVisibleCount: Map<String, Int> get() = homeFeed.categoryVisibleCount
    val categoryLoading: Boolean get() = homeFeed.categoryLoading
    val homeRefreshEpoch: Int get() = homeFeed.homeRefreshEpoch
    val categoryError: String? get() = homeFeed.categoryError

    fun ensureCategoryPreview(typeId: String) = homeFeed.ensureCategoryPreview(typeId)
    fun loadMoreCategoryPreview(typeId: String) = homeFeed.loadMoreCategoryPreview(typeId)
    fun selectHomeCategory(typeId: String) = homeFeed.selectHomeCategory(typeId)
    fun browseItems(typeId: String, extend: Map<String, String> = emptyMap()): List<MediaEntity> =
        homeFeed.browseItems(typeId, extend)
    fun browseItemsLoading(typeId: String, extend: Map<String, String> = emptyMap()): Boolean =
        homeFeed.browseItemsLoading(typeId, extend)
    fun browseItemsEnded(typeId: String, extend: Map<String, String> = emptyMap()): Boolean =
        homeFeed.browseItemsEnded(typeId, extend)
    fun browseItemsError(typeId: String, extend: Map<String, String> = emptyMap()): String? =
        homeFeed.browseItemsError(typeId, extend)
    fun ensureBrowsePage(typeId: String, extend: Map<String, String> = emptyMap()) =
        homeFeed.ensureBrowsePage(typeId, extend)
    fun loadMoreBrowsePage(typeId: String, extend: Map<String, String> = emptyMap()) =
        homeFeed.loadMoreBrowsePage(typeId, extend)
    fun retryBrowsePage(typeId: String, extend: Map<String, String> = emptyMap()) =
        homeFeed.retryBrowsePage(typeId, extend)
    fun refreshCategoryBuckets(library: List<MediaEntity>, serverGenres: List<String> = emptyList()) =
        homeFeed.refreshCategoryBuckets(library, serverGenres)
    fun bucketOf(name: String): List<MediaEntity> = homeFeed.bucketOf(name)
    fun embyGenres(sourceId: Long): List<String> = homeFeed.embyGenres(sourceId)
    fun ensureEmbyGenres(sourceId: Long) = homeFeed.ensureEmbyGenres(sourceId)
    suspend fun tvBoxCategory(
        sourceId: Long,
        siteKey: String,
        typeId: String,
        page: Int = 1
    ): Pair<List<TvBoxClient.Vod>, Int> = homeFeed.tvBoxCategory(sourceId, siteKey, typeId, page)
    suspend fun insertBrowseVod(sourceId: Long, vod: TvBoxClient.Vod) =
        homeFeed.insertBrowseVod(sourceId, vod)

    // ---------- 来源管理 / 同步 ----------

    fun addSource(name: String, kind: SourceKind, location: String, username: String, password: String) =
        sourceSync.addSource(name, kind, location, username, password)

    fun updateSource(
        id: Long,
        name: String,
        kind: SourceKind,
        location: String,
        username: String,
        password: String
    ) = sourceSync.updateSource(id, name, kind, location, username, password)

    internal fun pairHandler(): SourcePairHandler = sourceSync.pairHandler()

    suspend fun saveSourceFromPair(req: PairedSaveRequest): PairedSaveResult =
        sourceSync.saveSourceFromPair(req)

    fun removeSource(source: SourceEntity) = sourceSync.removeSource(source)
    fun reloginEmby(source: SourceEntity) = sourceSync.reloginEmby(source)
    fun toggleSourceEnabled(source: SourceEntity) = sourceSync.toggleSourceEnabled(source)
    fun refreshHome() = sourceSync.refreshHome()
    fun scanOne(source: SourceEntity) = sourceSync.scanOne(source)

    suspend fun tvBoxLiveUrl(): String? = sourceSync.tvBoxLiveUrl()
    suspend fun tvBoxLiveUrls(): List<String> = sourceSync.tvBoxLiveUrls()
    suspend fun tvBoxLiveEntries(): List<Pair<String, String>> = sourceSync.tvBoxLiveEntries()
    suspend fun liveSourceUrls(): List<Pair<String, String>> = sourceSync.liveSourceUrls()

    val autoAddSource: StateFlow<Boolean> get() = sourceSync.autoAddSource
    fun requestAutoAddSource() = sourceSync.requestAutoAddSource()
    fun consumeAutoAddSource() = sourceSync.consumeAutoAddSource()

    // ---------- 搜索 ----------

    suspend fun searchMedia(keyword: String): List<MediaEntity> = search.searchMedia(keyword)
    suspend fun pinyinSuggest(input: String): List<String> = search.pinyinSuggest(input)
    suspend fun refreshHotSuggestions(): Boolean = search.refreshHotSuggestions()
    suspend fun searchGrouped(keyword: String): Map<String, List<MediaEntity>> = search.searchGrouped(keyword)
    suspend fun searchRemote(
        keyword: String,
        onPartial: (List<MediaEntity>) -> Unit = {}
    ): List<MediaEntity> = search.searchRemote(keyword, onPartial)
    suspend fun materializeRemote(id: Long): Long? = search.materializeRemote(id)

    suspend fun browseGenre(kind: String?, genre: String?, limit: Int, offset: Int, library: String? = null): List<MediaEntity> =
        graph.library.byGenre(kind, genre, library, limit, offset)
    suspend fun embyLibraries(sourceId: Long): List<String> = graph.library.embyLibraries(sourceId)
    suspend fun genreTags(): List<String> = graph.library.genreTags()

    // ---------- 详情 / 收藏 / 进度 ----------

    fun toggleFavorite(mediaId: Long, favorite: Boolean) {
        viewModelScope.launch { graph.library.setFavorite(mediaId, favorite) }
    }

    fun resetPosition(mediaId: Long) {
        viewModelScope.launch { graph.library.resetPosition(mediaId) }
    }

    suspend fun embyDetailOf(sourceId: Long, remoteId: String): EmbyClient.ItemDetail? =
        detail.embyDetailOf(sourceId, remoteId)
    suspend fun loadTvBoxDetail(sourceId: Long, remoteId: String): List<TvBoxClient.PlaySource> =
        detail.loadTvBoxDetail(sourceId, remoteId)
    suspend fun loadEmbyEpisodes(sourceId: Long, remoteId: String): Boolean =
        detail.loadEmbyEpisodes(sourceId, remoteId)
    suspend fun episodesOf(seriesKey: String): List<MediaEntity> = detail.episodesOf(seriesKey)
    fun embyMediaInfoOf(remoteId: String): EmbyClient.MediaInfo? = detail.embyMediaInfoOf(remoteId)
    val embyMediaInfoTick: Int get() = detail.embyMediaInfoTick
    fun ensureEmbyMediaInfoBackground(sourceId: Long, remoteId: String, seriesKey: String) =
        detail.ensureEmbyMediaInfoBackground(sourceId, remoteId, seriesKey)
    fun ensureEmbyItemInfoBackground(sourceId: Long, remoteId: String) =
        detail.ensureEmbyItemInfoBackground(sourceId, remoteId)
    suspend fun shellOf(seriesKey: String): MediaEntity? = detail.shellOf(seriesKey)
    suspend fun setIntroSkip(seriesKey: String, ms: Long): Boolean = detail.setIntroSkip(seriesKey, ms)
    suspend fun seasonsOf(seriesKey: String): List<Int> = detail.seasonsOf(seriesKey)
    suspend fun playSourcesOf(seriesKey: String): List<String> = detail.playSourcesOf(seriesKey)
    suspend fun episodesBySource(seriesKey: String, playSource: String): List<MediaEntity> =
        detail.episodesBySource(seriesKey, playSource)
    suspend fun mediaOf(id: Long): MediaEntity? = detail.mediaOf(id)
    fun seedMediaFlow(id: Long): Flow<MediaEntity?> = detail.seedMediaFlow(id)
    suspend fun sourceOf(id: Long): SourceEntity? = detail.sourceOf(id)
    suspend fun resolveTvBoxRoute(id: Long): TvBoxRepository.TvBoxRoute? = detail.resolveTvBoxRoute(id)

    fun saveProgress(mediaId: Long, positionMs: Long) {
        viewModelScope.launch { graph.library.saveProgress(mediaId, positionMs) }
    }

    fun clearWatchProgress(mediaId: Long) {
        viewModelScope.launch { graph.library.clearProgress(mediaId) }
    }

    // ---------- 刮削 ----------

    val scrapeEngine get() = scrape.scrapeEngine
    fun refreshScrapeEngine() = scrape.refreshScrapeEngine()
    suspend fun tmdbScrape(
        title: String,
        year: Int,
        kind: String,
        mediaId: Long = 0L,
        genres: String = ""
    ): com.chen.doudoutv.data.tmdb.TmdbClient.ScrapeResult? =
        scrape.tmdbScrape(title, year, kind, mediaId, genres)
    suspend fun tmdbScrapeManual(
        title: String,
        year: Int,
        kind: String,
        mediaId: Long,
        genres: String = "",
        categoryOverride: Int? = null
    ): com.chen.doudoutv.data.tmdb.TmdbClient.ScrapeResult? =
        scrape.tmdbScrapeManual(title, year, kind, mediaId, genres, categoryOverride)
    suspend fun tmdbCached(
        title: String,
        year: Int,
        kind: String,
        genres: String = ""
    ): com.chen.doudoutv.data.tmdb.TmdbClient.ScrapeResult? =
        scrape.tmdbCached(title, year, kind, genres)
    suspend fun refreshBackdrops(
        title: String,
        year: Int,
        kind: String,
        genres: String = ""
    ): com.chen.doudoutv.data.tmdb.TmdbClient.ScrapeResult? =
        scrape.refreshBackdrops(title, year, kind, genres)
    suspend fun clearScrapeCache(): Int = scrape.clearScrapeCache()
    val batchState: BatchScrapeState get() = scrape.batchState
    val scrapeEpoch: Int get() = scrape.scrapeEpoch
    suspend fun scrapedIdsOf(items: List<MediaEntity>): Map<Long, Double> = scrape.scrapedIdsOf(items)
    fun startBatchScrape(items: List<MediaEntity>) = scrape.startBatchScrape(items)
    fun cancelBatchScrape() = scrape.cancelBatchScrape()
    suspend fun scrapeCacheSize(): Int = scrape.scrapeCacheSize()

    init {
        // 启动判定：TMDB 凭据非空 → TMDB 刮削；为空 → 原有方案
        scrape.refreshScrapeEngine()
        // 恢复上次选中的来源时，预取该 TVBox 来源的站点（线路）列表
        viewModelScope.launch { homeSelection.restoreRememberedHomeSites() }
        // 从未手动选择过首页来源时默认落到第一个启用来源，并预热当前 TVBox 链路
        viewModelScope.launch { sourceSync.ensureDefaultHomeSourceAndWarmUp() }
        // 旧版直播源一次性迁入 Room 的 LIVE 来源
        viewModelScope.launch { sourceSync.migrateLegacyLiveSources() }
        // 冷启动首次铺库 + 来源计数 + 拼音索引重建
        viewModelScope.launch { sourceSync.initialSyncAndMaintenance() }
    }
}
