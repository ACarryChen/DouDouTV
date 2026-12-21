package com.chen.doudoutv.data

import android.content.Context
import com.chen.doudoutv.data.db.AppDatabase
import com.chen.doudoutv.data.model.SourceEntity
import com.chen.doudoutv.data.model.SourceKind
import com.chen.doudoutv.data.tvbox.TvBoxClient
import com.chen.doudoutv.data.tvbox.TvBoxClient.TvBoxSite
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.withContext

/** 来源（Emby / TVBox / LIVE）的增删改查与 TVBox 线路列表、spider 预热。 */
class SourceRepository internal constructor(
    private val context: Context,
    db: AppDatabase,
    private val searchCache: SearchResultCache
) {

    private val sourceDao = db.sourceDao()
    private val mediaDao = db.mediaDao()

    fun observeSources(): Flow<List<SourceEntity>> = sourceDao.observeAll()

    suspend fun addSource(source: SourceEntity): Long = sourceDao.insert(source).also {
        if (source.kind == SourceKind.TVBOX) TvBoxClient.invalidateConfig(source.location)
    }

    suspend fun getSource(id: Long): SourceEntity? = sourceDao.get(id)
    suspend fun allSources(): List<SourceEntity> = sourceDao.getAll()
    suspend fun enabledSources(): List<SourceEntity> = sourceDao.getEnabled()

    suspend fun updateSource(source: SourceEntity) {
        sourceDao.update(source)
        if (source.kind == SourceKind.TVBOX) TvBoxClient.invalidateConfig(source.location)
        // 改名/改配置后：搜索缓存里冻结了旧来源名，清掉强制下轮重搜；
        // 已入库条目的冗余来源名也刷新一遍，否则点开过的条目仍按旧名分组
        searchCache.clear()
        mediaDao.updateSourceName(source.id, source.name)
    }

    suspend fun setSourceEnabled(id: Long, enabled: Boolean) = sourceDao.setEnabled(id, enabled)

    suspend fun deleteSource(source: SourceEntity) {
        mediaDao.deleteBySource(source.id)
        sourceDao.delete(source)
        if (source.kind == SourceKind.TVBOX) TvBoxClient.invalidateConfig(source.location)
    }

    /**
     * 启动预热：只把首页当前来源这一条 TVBox 链路的 spider 包准备到能调用
     * （落盘 → 壳 Init → 起本地代理），不请求任何站点数据、失败静默。
     * 当前来源不是 TVBox（或未选来源）时什么都不做 —— 不该为了没用上的壳跑二十多秒纯本地计算。
     *
     * 加密壳的 Init 是纯本地单核计算，电视上实测要二十多秒。放在这里跑，是为了让首页/分类/详情
     * 那几条链路走到 SpiderLoader 时直接命中进程级缓存，不再当着我的面初始化。
     *
     * 其余来源不在这里预热：切到某条 TVBox 来源时，线路列表 / 首页 / 分类本身就会走到同一把
     * [SpiderLoader] 加载锁上，预热是重复劳动。代价是远程搜索只认已加载的缓存
     * （见 TvBoxClient 的 cachedLoaderKeyOrNull），没被用过的来源不参与远程搜索。
     */
    suspend fun warmUpTvBoxSpider(sourceId: Long): Unit = withContext(Dispatchers.IO) {
        val source = runCatching { getSource(sourceId) }.getOrNull()
            ?.takeIf { it.enabled && it.kind == SourceKind.TVBOX } ?: return@withContext
        TvBoxClient(source.location, context).prepareSpider()
    }

    /** 拉取 TVBox 配置里的站点（线路）列表，供首页线路切换 */
    suspend fun tvBoxSites(source: SourceEntity): List<TvBoxSite> = withContext(Dispatchers.IO) {
        if (source.kind != SourceKind.TVBOX) return@withContext emptyList()
        TvBoxClient(source.location, context).availableSites()
    }
}
