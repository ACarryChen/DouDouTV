package com.chen.doudoutv.ui.vm

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.chen.doudoutv.core.AppResult
import com.chen.doudoutv.core.appResultOf
import com.chen.doudoutv.core.valueOrNull
import com.chen.doudoutv.data.model.MediaEntity
import com.chen.doudoutv.data.model.SourceKind
import com.chen.doudoutv.data.tvbox.CatVodResultParser
import com.chen.doudoutv.data.tvbox.TvBoxClient
import com.chen.doudoutv.ui.genreTokens
import kotlinx.coroutines.launch

/** 首页分类行预览、「查看全部」分页缓存、动态分类桶与 Emby 题材缓存。 */
internal class HomeFeedController(
    private val ctx: VmContext,
    private val state: HomeState,
    private val flows: LibraryFlows
) {
    companion object {
        /** 首页分类行首批展示条数（够铺满电视一行），滚到尾部再追加 */
        const val CATEGORY_PREVIEW_BATCH = 10
    }

    private val scope = ctx.scope
    private val sourceRepo = ctx.graph.sources
    private val libraryRepo = ctx.graph.library
    private val tvboxRepo = ctx.graph.tvbox

    /** 已加载的站点分类内容（typeId → 实体），内存缓存，切分类不重复请求 */
    private val _categoryVods = mutableStateMapOf<String, List<MediaEntity>>()
    val categoryVods: Map<String, List<MediaEntity>> get() = _categoryVods

    /** 每个分类是否正在加载（用于首页 section 显示骨架屏） */
    private val _categoryPreviewLoading = mutableStateMapOf<String, Boolean>()
    val categoryPreviewLoading: Map<String, Boolean> get() = _categoryPreviewLoading

    /** 每个分类当前展示条数：首屏只铺满一行（10 条），横向滚到尾部再追加 */
    private val _categoryVisibleCount = mutableStateMapOf<String, Int>()
    val categoryVisibleCount: Map<String, Int> get() = _categoryVisibleCount

    /** 每个分类已加载到第几页（page 从 1 开始） */
    private val _categoryLoadedPage = mutableStateMapOf<String, Int>()

    /** 每个分类是否已经到底（下一页返回空） */
    private val _categoryEnded = mutableStateMapOf<String, Boolean>()

    var categoryLoading by mutableStateOf(false)
        private set

    /**
     * 首页刷新轮次：每次「刷新当前来源/线路」自增。
     * 分类行的懒加载是 `LaunchedEffect(cat.typeId)`，typeId 不变就不会重跑，
     * 光清缓存会让行永久空白，所以 UI 侧把这个轮次一起放进 key。
     */
    var homeRefreshEpoch by mutableStateOf(0)
        private set

    var categoryError by mutableStateOf<String?>(null)
        private set

    /** 清空分类行的内存缓存并自增刷新轮次（切来源 / 切线路 / 首页刷新共用） */
    internal fun clearCategoryState() {
        _categoryVods.clear()
        _categoryPreviewLoading.clear()
        _categoryVisibleCount.clear()
        _categoryLoadedPage.clear()
        _categoryEnded.clear()
        _browseCache.clear()
        categoryError = null
        homeRefreshEpoch++
    }

    /** 按需懒加载某个分类的首页预览条目（前 LAZY_TAKE=10 条）。 */
    fun ensureCategoryPreview(typeId: String) {
        if (_categoryVods.containsKey(typeId)) return
        if (_categoryPreviewLoading[typeId] == true) return
        val sourceId = state.homeSourceId ?: return
        val site = state.activeSite ?: return
        scope.launch {
            _categoryPreviewLoading[typeId] = true
            val src = sourceRepo.getSource(sourceId) ?: return@launch
            val items = appResultOf { tvboxRepo.tvBoxCategory(src, site, typeId, 1) }
                .valueOrNull().orEmpty()
            _categoryVods[typeId] = items
            _categoryLoadedPage[typeId] = 1
            _categoryVisibleCount[typeId] = items.size.coerceAtMost(CATEGORY_PREVIEW_BATCH)
            if (items.isEmpty()) _categoryEnded[typeId] = true
            _categoryPreviewLoading[typeId] = false
        }
    }

    /** 分类行滚到尾部时追加内容：先放内存里已有的一批，用完才向源站要下一页。 */
    fun loadMoreCategoryPreview(typeId: String) {
        val items = _categoryVods[typeId] ?: return
        val visible = _categoryVisibleCount[typeId] ?: CATEGORY_PREVIEW_BATCH
        if (visible < items.size) {
            _categoryVisibleCount[typeId] = (visible + CATEGORY_PREVIEW_BATCH).coerceAtMost(items.size)
            return
        }
        if (_categoryEnded[typeId] == true || _categoryPreviewLoading[typeId] == true) return
        val sourceId = state.homeSourceId ?: return
        val site = state.activeSite ?: return
        val nextPage = (_categoryLoadedPage[typeId] ?: 1) + 1
        scope.launch {
            _categoryPreviewLoading[typeId] = true
            val src = sourceRepo.getSource(sourceId)
            val more = if (src == null) emptyList()
            else appResultOf { tvboxRepo.tvBoxCategory(src, site, typeId, nextPage) }.valueOrNull().orEmpty()
            if (more.isEmpty()) {
                _categoryEnded[typeId] = true
            } else {
                val seen = items.mapTo(HashSet(items.size)) { it.remoteId }
                val merged = items + more.filter { seen.add(it.remoteId) }
                _categoryVods[typeId] = merged
                _categoryLoadedPage[typeId] = nextPage
                _categoryVisibleCount[typeId] = (visible + CATEGORY_PREVIEW_BATCH).coerceAtMost(merged.size)
            }
            _categoryPreviewLoading[typeId] = false
        }
    }

    // ---------- 分类「查看全部」分页缓存（双端） ----------

    private class BrowsePaging {
        val items = mutableStateListOf<MediaEntity>()
        var loadedPage by mutableIntStateOf(0)
        var loading by mutableStateOf(false)
        var ended by mutableStateOf(false)
        var error by mutableStateOf<String?>(null)
    }

    private val _browseCache = mutableStateMapOf<String, BrowsePaging>()

    private fun extendSig(extend: Map<String, String>): String =
        if (extend.isEmpty()) "" else extend.toSortedMap().entries.joinToString("|") { "${it.key}=${it.value}" }

    private fun browseKey(typeId: String, extend: Map<String, String>): String? {
        val sourceId = state.homeSourceId ?: return null
        val siteKey = state.homeSiteKey ?: return null
        return "$sourceId|$siteKey|$typeId|${extendSig(extend)}"
    }

    private fun browseState(typeId: String, extend: Map<String, String>): BrowsePaging? =
        browseKey(typeId, extend)?.let { _browseCache[it] }

    fun browseItems(typeId: String, extend: Map<String, String> = emptyMap()): List<MediaEntity> =
        browseState(typeId, extend)?.items.orEmpty()

    fun browseItemsLoading(typeId: String, extend: Map<String, String> = emptyMap()): Boolean =
        browseState(typeId, extend)?.loading ?: false

    fun browseItemsEnded(typeId: String, extend: Map<String, String> = emptyMap()): Boolean =
        browseState(typeId, extend)?.ended ?: false

    fun browseItemsError(typeId: String, extend: Map<String, String> = emptyMap()): String? =
        browseState(typeId, extend)?.error

    fun ensureBrowsePage(typeId: String, extend: Map<String, String> = emptyMap()) {
        val key = browseKey(typeId, extend) ?: return
        val st = _browseCache.getOrPut(key) { BrowsePaging() }
        if (st.loadedPage > 0 || st.loading) return
        loadBrowsePage(typeId, extend, st, 1)
    }

    fun loadMoreBrowsePage(typeId: String, extend: Map<String, String> = emptyMap()) {
        val st = browseState(typeId, extend) ?: return
        if (st.loading || st.ended || st.error != null || st.loadedPage == 0) return
        loadBrowsePage(typeId, extend, st, st.loadedPage + 1)
    }

    fun retryBrowsePage(typeId: String, extend: Map<String, String> = emptyMap()) {
        val st = browseState(typeId, extend) ?: return
        if (st.loading) return
        st.error = null
        loadBrowsePage(typeId, extend, st, if (st.loadedPage > 0) st.loadedPage + 1 else 1)
    }

    private fun loadBrowsePage(typeId: String, extend: Map<String, String>, st: BrowsePaging, page: Int) {
        val sourceId = state.homeSourceId ?: return
        val site = state.activeSite ?: run {
            st.ended = true
            return
        }
        scope.launch {
            st.loading = true
            val src = sourceRepo.getSource(sourceId)
            if (src == null) {
                st.error = "来源已不可用"
                st.loading = false
                return@launch
            }
            val more = when (val r = appResultOf { tvboxRepo.tvBoxCategory(src, site, typeId, page, extend) }) {
                is AppResult.Success -> r.value
                is AppResult.Failure -> {
                    st.error = r.error.message ?: "网络或接口异常"
                    st.loading = false
                    return@launch
                }
            }
            when {
                more.isEmpty() -> st.ended = true
                else -> {
                    val seen = st.items.mapTo(HashSet(st.items.size)) { it.remoteId }
                    val fresh = more.filter { seen.add(it.remoteId) }
                    if (fresh.isEmpty()) {
                        st.ended = true
                    } else {
                        st.items.addAll(fresh)
                        st.loadedPage = page
                    }
                }
            }
            st.loading = false
        }
    }

    /** 点选站点分类：加载该分类的内容并展开为分区 */
    fun selectHomeCategory(typeId: String) {
        if (state.activeCategoryId == typeId) return
        state.activeCategoryId = typeId
        categoryError = null
        if (_categoryVods.containsKey(typeId)) return
        val sourceId = state.homeSourceId ?: return
        val site = state.activeSite ?: return
        scope.launch {
            categoryLoading = true
            try {
                val src = sourceRepo.getSource(sourceId) ?: return@launch
                val items = tvboxRepo.tvBoxCategory(src, site, typeId)
                _categoryVods[typeId] = items
                _categoryLoadedPage[typeId] = 1
                _categoryVisibleCount[typeId] = items.size.coerceAtMost(CATEGORY_PREVIEW_BATCH)
                if (items.isEmpty()) categoryError = "该分类暂无内容"
            } catch (e: Exception) {
                categoryError = "分类加载失败：${e.message ?: "网络或接口异常"}"
            } finally {
                categoryLoading = false
            }
        }
    }

    // ---------- 动态分类桶 ----------

    private var _categoryBuckets: Map<String, List<MediaEntity>> = emptyMap()
    private var _categoryBucketsSignature = ""

    fun refreshCategoryBuckets(library: List<MediaEntity>, serverGenres: List<String> = emptyList()) {
        val items = filterForHome(state, flows, library)
        val sig = "${items.size}|${serverGenres.size}|${items.firstOrNull()?.id}"
        if (sig == _categoryBucketsSignature) return
        _categoryBucketsSignature = sig

        val out = mutableMapOf<String, List<MediaEntity>>()
        out["全部"] = items

        val withLibrary = items.filter { it.libraryName.isNotBlank() }
        if (withLibrary.isNotEmpty()) {
            withLibrary.groupBy { it.libraryName }.forEach { (name, list) -> out[name] = list }
            _categoryBuckets = out
            return
        }

        val movieCount = items.count { it.kind == com.chen.doudoutv.data.model.MediaKind.MOVIE }
        val seriesCount = items.size - movieCount
        if (movieCount > 0) out["电影"] = items.filter { it.kind == com.chen.doudoutv.data.model.MediaKind.MOVIE }
        if (seriesCount > 0) out["剧集"] = items.filter { it.kind != com.chen.doudoutv.data.model.MediaKind.MOVIE }

        val tags = if (serverGenres.isNotEmpty()) {
            serverGenres.filter { it !in com.chen.doudoutv.ui.KindLikeGenres }
        } else {
            val counts = LinkedHashMap<String, Int>()
            items.forEach { item ->
                item.genreTokens().distinct().forEach { tag ->
                    if (tag !in com.chen.doudoutv.ui.KindLikeGenres) counts[tag] = (counts[tag] ?: 0) + 1
                }
            }
            counts.entries.sortedByDescending { it.value }.take(14).map { it.key }
        }
        tags.forEach { tag ->
            out[tag] = items.filter { it.genreTokens().contains(tag) }
        }

        _categoryBuckets = out
    }

    fun bucketOf(name: String): List<MediaEntity> = _categoryBuckets[name].orEmpty()

    // ---------- Emby 服务端题材 ----------

    private val _embyGenres = mutableStateMapOf<Long, List<String>>()

    fun embyGenres(sourceId: Long): List<String> = _embyGenres[sourceId].orEmpty()

    fun ensureEmbyGenres(sourceId: Long) {
        if (_embyGenres.containsKey(sourceId)) return
        scope.launch {
            val src = sourceRepo.getSource(sourceId) ?: return@launch
            if (src.kind != SourceKind.EMBY) return@launch
            val genres = appResultOf { libraryRepo.embyGenres(src) }.valueOrNull().orEmpty()
            _embyGenres[sourceId] = genres
        }
    }

    internal fun refreshEmbyGenres(sourceId: Long) {
        scope.launch {
            val src = sourceRepo.getSource(sourceId) ?: return@launch
            if (src.kind != SourceKind.EMBY) return@launch
            _embyGenres[sourceId] = appResultOf { libraryRepo.embyGenres(src) }.valueOrNull().orEmpty()
        }
    }

    // ---------- 聚合网盘分类列表 ----------

    suspend fun tvBoxCategory(
        sourceId: Long,
        siteKey: String,
        typeId: String,
        page: Int = 1
    ): Pair<List<TvBoxClient.Vod>, Int> {
        val src = sourceRepo.getSource(sourceId) ?: return Pair(emptyList(), 0)
        return when (val r = appResultOf { tvboxRepo.loadTvBoxCategory(src, siteKey, typeId, page) }) {
            is AppResult.Success -> r.value
            is AppResult.Failure -> {
                ctx.message = "分类列表获取失败：${r.error.message ?: "网络或接口异常"}"
                Pair(emptyList(), 0)
            }
        }
    }

    suspend fun insertBrowseVod(sourceId: Long, vod: TvBoxClient.Vod) =
        tvboxRepo.insertTvboxBrowseVod(sourceId, vod)
}
