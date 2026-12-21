package com.chen.doudoutv.ui.vm

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.chen.doudoutv.core.Prefs
import com.chen.doudoutv.data.model.MediaEntity
import com.chen.doudoutv.data.model.SourceKind
import com.chen.doudoutv.data.tvbox.CatVodResultParser
import com.chen.doudoutv.data.tvbox.TvBoxClient.TvBoxSite
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** 首页来源/线路选择、线路列表加载与线路恢复。 */
internal class HomeSelectionController(
    private val ctx: VmContext,
    private val state: HomeState,
    private val flows: LibraryFlows,
    private val feed: HomeFeedController
) {
    private val scope = ctx.scope
    private val sourceRepo = ctx.graph.sources
    private val tvboxRepo = ctx.graph.tvbox

    private val _homeSitesBySource = mutableStateMapOf<Long, List<TvBoxSite>>()
    val homeSitesBySource: Map<Long, List<TvBoxSite>> get() = _homeSitesBySource

    var homeSitesLoading by mutableStateOf(false)
        private set

    var homeSiteLoading by mutableStateOf(false)
        private set

    /** 首页来源/线路加载失败的真实原因，供空状态提示（壳初始化超时等） */
    var homeSitesError by mutableStateOf<String?>(null)
        private set

    /** 当前选中 TVBox 站点（线路）homeContent 返回的分类（class 数组）；空表示该线路没有分类 */
    var homeCategories by mutableStateOf<List<CatVodResultParser.ClassItem>>(emptyList())
        internal set

    /** 当前线路 homeContent 的筛选条件（typeId → 组列表）；空表示该线路不支持筛选 */
    var homeFilters by mutableStateOf<Map<String, List<CatVodResultParser.FilterGroup>>>(emptyMap())
        internal set

    /**
     * 当前线路 homeContent 的条目，保持源站返回顺序。
     * 首页轮播取它的前 N 条：源站推荐顺序才有意义。
     */
    var siteHomeItems by mutableStateOf<List<MediaEntity>>(emptyList())
        internal set

    fun restoreRememberedHomeSites() {
        state.homeSourceId?.let { loadHomeSites(it) }
    }

    fun selectHomeSource(sourceId: Long?) {
        if (state.homeSourceId == sourceId) {
            sourceId?.let { loadHomeSites(it); rebindActiveSite(it) }
            return
        }
        state.homeSourceId = sourceId
        state.homeSiteKey = sourceId?.let { Prefs.homeSiteKeyOf(it).takeIf { key -> key.isNotBlank() } }
        homeSitesError = null
        homeCategories = emptyList()
        homeFilters = emptyMap()
        siteHomeItems = emptyList()
        state.activeCategoryId = null
        feed.clearCategoryState()
        state.activeSite = null
        Prefs.homeSourceId = sourceId ?: -1L
        Prefs.homeSiteKey = state.homeSiteKey.orEmpty()
        if (sourceId != null) {
            loadHomeSites(sourceId)
            rebindActiveSite(sourceId)
        }
    }

    private fun rebindActiveSite(sourceId: Long) {
        val sites = _homeSitesBySource[sourceId].orEmpty().filter { it.key.isNotBlank() }
        if (sites.isEmpty() || state.homeSourceId != sourceId) return
        val key = state.homeSiteKey
        val restored = key?.let { k -> sites.firstOrNull { it.key == k } }
        when {
            restored != null && state.activeSite == null -> selectHomeSite(restored.key, restored)
            key != null && restored == null -> selectHomeSite(null, null)
            key == null && sites.size == 1 -> sites.first().let { selectHomeSite(it.key, it) }
        }
    }

    fun selectHomeSite(siteKey: String?, site: TvBoxSite? = null) {
        state.homeSiteKey = siteKey
        Prefs.homeSiteKey = siteKey.orEmpty()
        state.homeSourceId?.let { sid ->
            scope.launch {
                val kind = sourceRepo.getSource(sid)?.kind
                if (kind == SourceKind.TVBOX) Prefs.setHomeSiteKeyOf(sid, siteKey.orEmpty())
                else Prefs.setHomeSiteKeyOf(sid, "")
            }
        }
        homeSitesError = null
        homeCategories = emptyList()
        homeFilters = emptyMap()
        siteHomeItems = emptyList()
        state.activeCategoryId = null
        feed.clearCategoryState()
        state.activeSite = site
        val sourceId = state.homeSourceId ?: effectiveHomeSourceId(state, flows)?.also {
            state.homeSourceId = it
            Prefs.homeSourceId = it
        } ?: return
        val s = site ?: return
        homeSiteLoading = true
        scope.launch {
            try {
                val src = sourceRepo.getSource(sourceId) ?: return@launch
                val sync = tvboxRepo.syncTvBoxSite(src, s)
                if (state.homeSiteKey != s.key) return@launch
                homeCategories = sync.result.categories
                homeFilters = sync.result.filters
                siteHomeItems = sync.entities.filter {
                    it.posterUrl.isNotBlank() || it.backdropUrl.isNotBlank()
                }
            } catch (e: Exception) {
                if (state.homeSiteKey != s.key) return@launch
                homeSitesError = "线路「${s.name}」加载失败：${e.message ?: "网络或接口异常"}"
            } finally {
                if (state.homeSiteKey == s.key) homeSiteLoading = false
            }
        }
    }

    fun ensureHomeSites(sourceId: Long) = loadHomeSites(sourceId)

    fun reloadHomeSites(sourceId: Long) {
        ctx.hideEpoch++
        scope.launch {
            val src = sourceRepo.getSource(sourceId) ?: return@launch
            if (src.kind != SourceKind.TVBOX) return@launch
            val all = runCatching { sourceRepo.tvBoxSites(src) }.getOrDefault(emptyList())
            _homeSitesBySource[sourceId] = all.filter { !Prefs.isLineHidden(sourceId, it.key) }
            val currentKey = state.homeSiteKey
            val current = all.firstOrNull { site -> site.key == currentKey }
            if (current != null && Prefs.isLineHidden(sourceId, current.key)) {
                selectHomeSite(null, null)
            } else {
                rebindActiveSite(sourceId)
            }
        }
    }

    suspend fun allSitesForSource(sourceId: Long): List<TvBoxSite> = withContext(Dispatchers.IO) {
        val src = sourceRepo.getSource(sourceId)
        if (src?.kind != SourceKind.TVBOX) return@withContext emptyList()
        runCatching { sourceRepo.tvBoxSites(src) }.getOrDefault(emptyList())
    }

    private fun loadHomeSites(sourceId: Long) {
        if (_homeSitesBySource[sourceId]?.isNotEmpty() == true) {
            rebindActiveSite(sourceId)
            return
        }
        scope.launch {
            homeSitesLoading = true
            homeSitesError = null
            val src = sourceRepo.getSource(sourceId)
            if (src != null && src.kind != SourceKind.TVBOX) {
                Prefs.setHomeSiteKeyOf(sourceId, "")
                if (state.homeSourceId == sourceId && state.homeSiteKey != null) {
                    state.homeSiteKey = null
                    Prefs.homeSiteKey = ""
                }
            }
            val sites = if (src?.kind == SourceKind.TVBOX) {
                runCatching { sourceRepo.tvBoxSites(src) }.getOrElse {
                    homeSitesError = "获取「${src.name}」线路列表失败：${it.message ?: "网络或接口异常"}"
                    emptyList()
                }
            } else emptyList()
            _homeSitesBySource[sourceId] = sites.filter { !Prefs.isLineHidden(sourceId, it.key) }
            homeSitesLoading = false
            rebindActiveSite(sourceId)
        }
    }

    fun filterForHome(list: List<MediaEntity>): List<MediaEntity> =
        filterForHome(state, flows, list)

    fun effectiveHomeSourceId(): Long? = effectiveHomeSourceId(state, flows)
}
