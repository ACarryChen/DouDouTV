package com.chen.doudoutv.ui.vm

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.chen.doudoutv.core.LiveSourcePrefs
import com.chen.doudoutv.core.Prefs
import com.chen.doudoutv.data.model.SourceEntity
import com.chen.doudoutv.data.model.SourceKind
import com.chen.doudoutv.data.model.SourceUrl
import com.chen.doudoutv.data.pair.PairedSaveRequest
import com.chen.doudoutv.data.pair.PairedSaveResult
import com.chen.doudoutv.data.pair.PairedSource
import com.chen.doudoutv.data.pair.PairedTmdb
import com.chen.doudoutv.data.pair.PairedTmdbRequest
import com.chen.doudoutv.data.pair.SourcePairHandler
import com.chen.doudoutv.data.tvbox.TvBoxClient
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** 来源增删改、同步/刷新、扫码配对与直播源提取。 */
internal class SourceSyncController(
    private val ctx: VmContext,
    private val flows: LibraryFlows,
    private val state: HomeState,
    private val feed: HomeFeedController,
    private val selection: HomeSelectionController
) {
    private val scope = ctx.scope
    private val graph = ctx.graph
    private val sourceRepo = graph.sources
    private val libraryRepo = graph.library
    private val embyRepo = graph.emby
    private val tvboxRepo = graph.tvbox

    private val _sourceCounts = mutableStateMapOf<Long, Int>()
    val sourceCounts: Map<Long, Int> get() = _sourceCounts

    /** 各来源最近同步时间的镜像，变化时触发界面重组；真实值落盘在 Prefs */
    var sourceLastSync by mutableStateOf<Map<Long, Long>>(emptyMap())
        private set

    fun lastSyncOf(sourceId: Long): Long =
        sourceLastSync[sourceId] ?: Prefs.sourceLastSync(sourceId)

    internal suspend fun refreshSourceCounts() {
        runCatching {
            sourceRepo.allSources().forEach { _sourceCounts[it.id] = libraryRepo.countBySource(it.id) }
        }
    }

    private suspend fun markSynced(sourceId: Long) {
        val ts = System.currentTimeMillis()
        Prefs.setSourceLastSync(sourceId, ts)
        sourceLastSync = sourceLastSync + (sourceId to ts)
        _sourceCounts[sourceId] = runCatching { libraryRepo.countBySource(sourceId) }.getOrDefault(0)
    }

    fun isSourceSyncing(id: Long): Boolean = ctx.syncingSourceIds[id] == true

    // ---------- 启动恢复 ----------

    /** 从未手动选择过首页来源时默认落到第一个启用来源，再预热当前 TVBox 链路 */
    suspend fun ensureDefaultHomeSourceAndWarmUp() {
        val remembered = Prefs.homeSourceId.takeIf { it >= 0 }?.let { sourceRepo.getSource(it) }
        if (remembered == null || !remembered.enabled) {
            sourceRepo.enabledSources().firstOrNull()?.let { selection.selectHomeSource(it.id) }
        }
        sourceRepo.warmUpTvBoxSpider(Prefs.homeSourceId)
    }

    suspend fun initialSyncAndMaintenance() {
        runCatching {
            val enabled = sourceRepo.enabledSources()
            if (enabled.isNotEmpty() && !libraryRepo.hasAnyMedia()) {
                ctx.scanning = true
                ctx.scanMessage = "正在同步…"
                try {
                    var total = 0
                    enabled.forEach { src ->
                        runCatching { total += runSync(src) }
                    }
                    if (total > 0) ctx.message = "首次同步完成，共 $total 个条目"
                } finally {
                    ctx.scanning = false
                    ctx.scanMessage = ""
                }
            }
        }
        refreshSourceCounts()
        runCatching { graph.search.reindexPinyinIfNeeded() }
    }

    // ---------- 来源管理 ----------

    fun addSource(
        name: String,
        kind: SourceKind,
        location: String,
        username: String,
        password: String
    ) {
        if (name.isBlank() || location.isBlank()) {
            ctx.message = "名称与地址不能为空"
            return
        }
        scope.launch {
            val entity = SourceEntity(
                name = name.trim(),
                kind = kind,
                location = normalizeLocation(kind, location),
                username = username.trim(),
                password = password
            )
            val id = sourceRepo.addSource(entity)
            val created = entity.copy(id = id)

            if (kind == SourceKind.EMBY) {
                val error = embyRepo.embyLogin(created)
                if (error != null) {
                    ctx.message = "$error（来源已保存，可稍后编辑修正）"
                    return@launch
                }
            }
            syncAfterChange(sourceRepo.getSource(id) ?: created, created.name, "已添加")
        }
    }

    fun updateSource(
        id: Long,
        name: String,
        kind: SourceKind,
        location: String,
        username: String,
        password: String
    ) {
        if (name.isBlank() || location.isBlank()) {
            ctx.message = "名称与地址不能为空"
            return
        }
        scope.launch {
            val existing = sourceRepo.getSource(id) ?: return@launch
            val newLocation = normalizeLocation(kind, location)
            val newName = name.trim()
            val newUser = username.trim()
            val credentialsChanged = existing.location != newLocation ||
                existing.username != newUser || existing.password != password

            var updated = existing.copy(
                name = newName,
                kind = kind,
                location = newLocation,
                username = newUser,
                password = password,
                token = if (credentialsChanged) "" else existing.token,
                userId = if (credentialsChanged) "" else existing.userId
            )
            sourceRepo.updateSource(updated)
            ctx.hideEpoch++

            if (kind == SourceKind.EMBY && updated.token.isBlank()) {
                val error = embyRepo.embyLogin(updated)
                if (error != null) {
                    ctx.message = "$error（配置已保存，可稍后重试）"
                    return@launch
                }
            }
            updated = sourceRepo.getSource(id) ?: updated
            syncAfterChange(updated, newName, "已更新")
        }
    }

    /**
     * 手机扫码页要的两件事：列出已有来源、保存推送来的那一条。
     * 列表里刻意不带 password / token —— 手机页只要知道「库里存过没有」。
     */
    internal fun pairHandler(): SourcePairHandler = object : SourcePairHandler {
        override suspend fun list(): List<PairedSource> = withContext(Dispatchers.IO) {
            sourceRepo.allSources().map {
                PairedSource(
                    id = it.id, name = it.name, kind = it.kind.name,
                    location = it.location, username = it.username,
                    hasPassword = it.password.isNotBlank(), enabled = it.enabled
                )
            }
        }

        override suspend fun save(req: PairedSaveRequest): PairedSaveResult =
            saveSourceFromPair(req)

        override suspend fun tmdb(): PairedTmdb = withContext(Dispatchers.IO) {
            PairedTmdb(
                enabled = Prefs.tmdbEnabled,
                hasApiKey = Prefs.tmdbApiKey.isNotBlank(),
                hasReadToken = Prefs.tmdbReadToken.isNotBlank()
            )
        }

        override suspend fun saveTmdb(req: PairedTmdbRequest): PairedSaveResult =
            withContext(Dispatchers.Main.immediate) {
                Prefs.tmdbEnabled = req.enabled
                if (req.apiKey.isNotBlank()) Prefs.tmdbApiKey = req.apiKey
                if (req.readToken.isNotBlank()) Prefs.tmdbReadToken = req.readToken
                PairedSaveResult(true, "已推送到电视")
            }
    }

    suspend fun saveSourceFromPair(req: PairedSaveRequest): PairedSaveResult =
        withContext(Dispatchers.Main.immediate) {
            val name = req.name.trim()
            val location = SourceUrl.normalize(req.kind, req.location)
            if (name.isBlank() || location.isBlank())
                return@withContext PairedSaveResult(false, "名称与地址不能为空")

            val existing = if (req.id > 0L) sourceRepo.getSource(req.id) else null
            if (req.id > 0L && existing == null)
                return@withContext PairedSaveResult(false, "这条来源在电视上已被删除，请刷新手机页")

            val username = req.username.trim()
            val password = if (existing == null) req.password else req.password.ifBlank { existing.password }
            val action: String
            var saved: SourceEntity

            if (existing == null) {
                val entity = SourceEntity(
                    name = name, kind = req.kind, location = location,
                    username = username, password = password
                )
                saved = entity.copy(id = sourceRepo.addSource(entity))
                action = "已添加"
            } else {
                val credentialsChanged = existing.location != location ||
                    existing.username != username || existing.password != password
                saved = existing.copy(
                    name = name, kind = req.kind, location = location, username = username,
                    password = password,
                    token = if (credentialsChanged) "" else existing.token,
                    userId = if (credentialsChanged) "" else existing.userId
                )
                sourceRepo.updateSource(saved)
                action = "已更新"
            }

            if (req.kind == SourceKind.EMBY && saved.token.isBlank()) {
                val error = embyRepo.embyLogin(saved)
                if (error != null)
                    return@withContext PairedSaveResult(false, "$error（配置已保存，可修正后重推）")
            }

            saved = sourceRepo.getSource(saved.id) ?: saved
            val count = syncAfterChange(saved, name, action)
            PairedSaveResult(
                ok = true,
                message = if (count >= 0) "$action「$name」，已同步 $count 个条目"
                else "$action「$name」，但同步未取到内容"
            )
        }

    private fun normalizeLocation(kind: SourceKind, location: String): String =
        SourceUrl.normalize(kind, location)

    /** 新增/编辑完成后自动同步该来源。返回同步条数，-1 表示同步失败。 */
    private suspend fun syncAfterChange(source: SourceEntity, label: String, action: String): Int {
        if (source.kind == SourceKind.LIVE) {
            ctx.message = "$action $label"
            return 0
        }
        ctx.scanning = true
        ctx.scanMessage = "正在同步 $label…"
        return try {
            val count = runSync(source)
            ctx.message = if (count > 0) "$action $label，已同步 $count 个条目"
            else "$action $label，但未获取到内容"
            count
        } catch (e: Exception) {
            ctx.message = "$action $label，同步失败：${e.message ?: "网络或接口异常"}"
            -1
        } finally {
            ctx.scanning = false
            ctx.scanMessage = ""
        }
    }

    private suspend fun runSync(source: SourceEntity, force: Boolean = false): Int {
        var mode = "全量"
        ctx.scanFetched = 0
        ctx.scanTotal = 0
        val count = when (source.kind) {
            SourceKind.EMBY -> {
                val last = lastSyncOf(source.id)
                val hasContent = runCatching { libraryRepo.countBySource(source.id) > 0 }.getOrDefault(false)
                val backfilled = Prefs.sourceLibraryBackfilled(source.id)
                val incremental = !force && hasContent && last > 0 && backfilled
                val synced = if (incremental) {
                    mode = "增量"
                    embyRepo.syncEmbyIncremental(source, last) { c, t ->
                        ctx.scanFetched = c
                        ctx.scanTotal = t
                        ctx.scanMessage = "${source.name}：增量 $c${if (t > 0) " / $t" else ""}"
                    }
                } else {
                    embyRepo.syncEmby(source) { c, t ->
                        ctx.scanFetched = c
                        ctx.scanTotal = t
                        ctx.scanMessage = "${source.name}：$c${if (t > 0) " / $t" else ""}"
                    }
                }
                if (!incremental && runCatching { libraryRepo.embyLibraries(source.id).isNotEmpty() }.getOrDefault(false)) {
                    Prefs.setSourceLibraryBackfilled(source.id, true)
                }
                synced
            }
            SourceKind.TVBOX -> tvboxRepo.syncTvBox(source) { c ->
                ctx.scanFetched = c
                ctx.scanMessage = "${source.name}：$c"
            }
            SourceKind.LIVE -> 0
        }
        markSynced(source.id)
        if (source.kind == SourceKind.EMBY) feed.refreshEmbyGenres(source.id)
        return count
    }

    fun removeSource(source: SourceEntity) {
        scope.launch {
            sourceRepo.deleteSource(source)
            if (state.homeSourceId == source.id) {
                sourceRepo.enabledSources().firstOrNull()?.let {
                    selection.selectHomeSource(it.id)
                    sourceRepo.warmUpTvBoxSpider(Prefs.homeSourceId)
                }
            }
            ctx.message = "已删除：${source.name}"
        }
    }

    fun reloginEmby(source: SourceEntity) {
        if (ctx.scanning) {
            ctx.message = "正在同步，请稍候"
            return
        }
        scope.launch {
            ctx.scanning = true
            val error = embyRepo.embyLogin(source)
            if (error != null) {
                ctx.message = error
                ctx.scanning = false
                return@launch
            }
            val refreshed = sourceRepo.getSource(source.id) ?: source
            ctx.message = try {
                val count = runSync(refreshed, force = true)
                "已重新登录：${source.name}，同步 $count 个条目"
            } catch (e: Exception) {
                "已重新登录，但同步失败：${e.message ?: "网络或接口异常"}"
            } finally {
                ctx.scanning = false
                ctx.scanMessage = ""
            }
        }
    }

    fun toggleSourceEnabled(source: SourceEntity) {
        scope.launch {
            sourceRepo.setSourceEnabled(source.id, !source.enabled)
            if (!source.enabled && state.homeSourceId == source.id) {
                sourceRepo.enabledSources().firstOrNull()?.let {
                    selection.selectHomeSource(it.id)
                    sourceRepo.warmUpTvBoxSpider(Prefs.homeSourceId)
                }
            }
            ctx.message = if (source.enabled) "已停用：${source.name}" else "已启用：${source.name}"
        }
    }

    // ---------- 扫描 / 刷新 ----------

    fun refreshHome() {
        if (ctx.scanning) return
        val sourceId = effectiveHomeSourceId(state, flows)
        if (sourceId == null) {
            ctx.message = "还没有可用的来源，请先在「来源」里添加"
            return
        }
        scope.launch {
            ctx.scanning = true
            ctx.scanFetched = 0
            ctx.scanTotal = 0
            try {
                val src = sourceRepo.getSource(sourceId)
                if (src == null) {
                    ctx.message = "首页来源已不存在，请重新选择"
                    return@launch
                }
                val site = if (src.kind == SourceKind.TVBOX && state.homeSiteKey != null) state.activeSite else null
                val added = if (site != null) {
                    ctx.scanMessage = "正在刷新「${site.name}」…"
                    val sync = tvboxRepo.syncTvBoxSite(src, site)
                    feed.clearCategoryState()
                    selection.homeCategories = sync.result.categories
                    selection.homeFilters = sync.result.filters
                    selection.siteHomeItems = sync.entities.filter {
                        it.posterUrl.isNotBlank() || it.backdropUrl.isNotBlank()
                    }
                    sync.result.vods.size
                } else {
                    ctx.scanMessage = "正在刷新 ${src.name}…"
                    runSync(src)
                }
                val scopeName = site?.name ?: src.name
                ctx.message = "已刷新「$scopeName」：$added 个条目"
            } catch (e: Exception) {
                ctx.message = "刷新失败：${e.message ?: "网络或接口异常"}"
            } finally {
                ctx.scanning = false
                ctx.scanMessage = ""
            }
        }
    }

    fun scanOne(source: SourceEntity) {
        if (ctx.scanning) return
        if (source.kind == SourceKind.LIVE) {
            ctx.message = "直播源已就绪，无需同步"
            return
        }
        scope.launch {
            ctx.scanning = true
            ctx.syncingSourceIds[source.id] = true
            try {
                val added = runSync(source)
                ctx.message = if (added > 0) "${source.name}：$added 个条目" else "${source.name}：无内容"
            } catch (e: Exception) {
                ctx.message = "同步失败：${e.message ?: "未知错误"}"
            } finally {
                ctx.syncingSourceIds.remove(source.id)
                ctx.scanning = false
                ctx.scanMessage = ""
            }
        }
    }

    // ---------- 直播源 ----------

    suspend fun tvBoxLiveUrl(): String? = sourceRepo.allSources().firstNotNullOfOrNull { src ->
        if (src.kind != SourceKind.TVBOX) return@firstNotNullOfOrNull null
        runCatching { TvBoxClient.extractLive(src.location) }.getOrNull()
    }

    suspend fun tvBoxLiveUrls(): List<String> = tvBoxLiveEntries().map { it.second }

    suspend fun tvBoxLiveEntries(): List<Pair<String, String>> =
        sourceRepo.allSources()
            .filter { it.kind == SourceKind.TVBOX }
            .flatMap { src -> runCatching { TvBoxClient.extractLiveEntries(src.location) }.getOrDefault(emptyList()) }
            .distinctBy { it.second }

    suspend fun liveSourceUrls(): List<Pair<String, String>> =
        sourceRepo.allSources()
            .filter { it.kind == SourceKind.LIVE && it.enabled && it.location.isNotBlank() }
            .sortedBy { it.createdAt }
            .map { it.name to it.location }

    suspend fun migrateLegacyLiveSources() {
        runCatching {
            val existing = sourceRepo.allSources()
                .filter { it.kind == SourceKind.LIVE }
                .map { it.location }
                .toHashSet()
            LiveSourcePrefs.customSources(ctx.app)
                .filter { !it.fromTvBox && it.url.isNotBlank() && it.url !in existing }
                .forEach { src ->
                    sourceRepo.addSource(
                        SourceEntity(
                            name = src.name,
                            kind = SourceKind.LIVE,
                            location = SourceUrl.normalize(SourceKind.LIVE, src.url)
                        )
                    )
                }
        }
    }

    private val _autoAddSource = MutableStateFlow(false)
    val autoAddSource: StateFlow<Boolean> = _autoAddSource

    fun requestAutoAddSource() { _autoAddSource.value = true }

    fun consumeAutoAddSource() { _autoAddSource.value = false }
}
