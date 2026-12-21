package com.chen.doudoutv.ui.vm

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.chen.doudoutv.AppGraph
import com.chen.doudoutv.core.Prefs
import com.chen.doudoutv.data.model.MediaEntity
import com.chen.doudoutv.data.model.MediaKind
import com.chen.doudoutv.data.tvbox.TvBoxClient.TvBoxSite
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn

/** 首页/分类页共用的选中状态。 */
internal class HomeState {
    var homeSourceId by mutableStateOf<Long?>(Prefs.homeSourceId.takeIf { it >= 0 })
    var homeSiteKey by mutableStateOf<String?>(Prefs.homeSiteKey.takeIf { it.isNotBlank() })
    var activeSite: TvBoxSite? = null
    var activeCategoryId by mutableStateOf<String?>(null)
}

/** 首页/设置页订阅的库与来源数据流。 */
internal class LibraryFlows(scope: CoroutineScope, graph: AppGraph) {
    val sources: StateFlow<List<com.chen.doudoutv.data.model.SourceEntity>> =
        graph.sources.observeSources()
            .stateIn(scope, SharingStarted.WhileSubscribed(5_000), emptyList())

    val enabledSources: StateFlow<List<com.chen.doudoutv.data.model.SourceEntity>> =
        graph.sources.observeSources()
            .map { list -> list.filter { it.enabled } }
            .stateIn(scope, SharingStarted.WhileSubscribed(5_000), emptyList())

    val library: StateFlow<List<MediaEntity>> = graph.library.observeLibrary()
        .stateIn(scope, SharingStarted.WhileSubscribed(5_000), emptyList())

    val libraryCount: StateFlow<Int> = graph.library.observeMediaCount()
        .stateIn(scope, SharingStarted.WhileSubscribed(5_000), 0)

    val continueWatching: StateFlow<List<MediaEntity>> = graph.library.observeContinueWatching()
        .stateIn(scope, SharingStarted.WhileSubscribed(5_000), emptyList())

    val featured: StateFlow<List<MediaEntity>> = graph.library.observeFeatured()
        .stateIn(scope, SharingStarted.WhileSubscribed(5_000), emptyList())

    val favorites: StateFlow<List<MediaEntity>> = graph.library.observeFavorites()
        .stateIn(scope, SharingStarted.WhileSubscribed(5_000), emptyList())

    val recentMovies: StateFlow<List<MediaEntity>> = graph.library.observeRecent(MediaKind.MOVIE, 10)
        .stateIn(scope, SharingStarted.WhileSubscribed(5_000), emptyList())

    val recentSeries: StateFlow<List<MediaEntity>> = graph.library.observeRecent(MediaKind.SERIES, 10)
        .stateIn(scope, SharingStarted.WhileSubscribed(5_000), emptyList())

    val recentAnime: StateFlow<List<MediaEntity>> = graph.library.observeAnime(10)
        .stateIn(scope, SharingStarted.WhileSubscribed(5_000), emptyList())
}

internal fun effectiveHomeSourceId(state: HomeState, flows: LibraryFlows): Long? =
    state.homeSourceId?.takeIf { id -> flows.enabledSources.value.any { it.id == id } }
        ?: flows.enabledSources.value.firstOrNull()?.id

internal fun homeSiteMatches(item: MediaEntity, sourceId: Long, siteKey: String): Boolean {
    if (siteKey.isBlank()) return true
    return item.remoteId.startsWith("tvbox:$sourceId:$siteKey:")
}

internal fun filterForHome(state: HomeState, flows: LibraryFlows, list: List<MediaEntity>): List<MediaEntity> {
    val sourceId = effectiveHomeSourceId(state, flows) ?: return list
    val siteKey = state.homeSiteKey
    return list.filter { item ->
        item.sourceId == sourceId &&
            (siteKey == null || homeSiteMatches(item, sourceId, siteKey))
    }
}
