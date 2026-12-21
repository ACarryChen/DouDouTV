package com.chen.doudoutv.ui.vm

import com.chen.doudoutv.core.AppResult
import com.chen.doudoutv.core.appResultOf
import com.chen.doudoutv.data.model.MediaEntity
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** 本地搜索、拼音联想、豆瓣热门榜与 TVBox 远程搜索。 */
internal class SearchController(
    private val ctx: VmContext,
    private val state: HomeState,
    private val flows: LibraryFlows
) {
    private val graph = ctx.graph
    private val searchRepo = graph.search

    suspend fun searchMedia(keyword: String): List<MediaEntity> =
        if (keyword.isBlank()) emptyList() else searchRepo.search(keyword, effectiveHomeSourceId(state, flows))

    suspend fun pinyinSuggest(input: String): List<String> = searchRepo.pinyinSuggest(input)

    suspend fun refreshHotSuggestions(): Boolean = searchRepo.refreshHotSuggestions()

    suspend fun searchGrouped(keyword: String): Map<String, List<MediaEntity>> =
        searchMedia(keyword).groupBy { it.sourceName.ifBlank { "未知来源" } }

    suspend fun searchRemote(
        keyword: String,
        onPartial: (List<MediaEntity>) -> Unit = {}
    ): List<MediaEntity> =
        when (val r = appResultOf {
            searchRepo.tvBoxRemoteSearch(keyword, effectiveHomeSourceId(state, flows)) { partial ->
                withContext(Dispatchers.Main.immediate) { onPartial(partial) }
            }
        }) {
            is AppResult.Success -> r.value
            is AppResult.Failure -> emptyList()
        }

    suspend fun materializeRemote(id: Long): Long? = searchRepo.materializeRemote(id)
}
