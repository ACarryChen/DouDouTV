package com.chen.doudoutv.data

import com.chen.doudoutv.data.db.AppDatabase
import com.chen.doudoutv.data.model.MediaEntity
import com.chen.doudoutv.data.model.SourceEntity
import com.chen.doudoutv.data.tvbox.TvBoxClient
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicLong

internal data class RemoteHit(val source: SourceEntity, val vod: TvBoxClient.Vod)

/**
 * 远程临时结果登记表：搜索结果与浏览列表的负 id → 原始站点 + Vod，
 * 点进详情时由 [materialize] 落库；另存 route 探测到的详情，避免详情页重复拉一次。
 */
internal class RemoteHitStore(private val mediaDao: com.chen.doudoutv.data.db.MediaDao) {

    private val remoteHits = ConcurrentHashMap<Long, RemoteHit>()
    private val browseHits = ConcurrentHashMap<Long, RemoteHit>()
    private val browseIds = ConcurrentHashMap<String, Long>()
    private val browseSeq = AtomicLong(1_000_000L)
    private val probedDetails = ConcurrentHashMap<String, TvBoxClient.Vod>()

    fun clearRemote() {
        remoteHits.clear()
    }

    fun putRemote(id: Long, hit: RemoteHit) {
        remoteHits[id] = hit
    }

    /** 浏览列表临时 id 注册：长会话浏览几千条后清一次，避免 Vod 的简介字符串常驻内存 */
    fun registerBrowse(key: String, hit: RemoteHit): Long {
        if (browseHits.size > 3000) {
            browseHits.clear()
            browseIds.clear()
        }
        val id = browseIds.getOrPut(key) { -browseSeq.getAndIncrement() }
        browseHits[id] = hit
        return id
    }

    fun remote(id: Long): RemoteHit? = remoteHits[id]

    fun browse(id: Long): RemoteHit? = browseHits[id]

    fun putProbed(remoteId: String, detail: TvBoxClient.Vod) {
        probedDetails[remoteId] = detail
    }

    fun removeProbed(remoteId: String) {
        probedDetails.remove(remoteId)
    }

    fun takeProbed(remoteId: String): TvBoxClient.Vod? = probedDetails.remove(remoteId)

    /** 把远程临时结果落库，返回真实 DB id */
    suspend fun materialize(mediaId: Long, ingest: MediaIngest): Long? {
        val hit = remoteHits[mediaId] ?: browseHits[mediaId] ?: return null
        return runCatching { ingest.saveTvBoxVods(hit.source, listOf(hit.vod)) {} }
            .getOrDefault(emptyList())
            .firstOrNull()?.id
            ?.takeIf { it > 0 }
    }
}

internal fun newRemoteHitStore(db: AppDatabase): RemoteHitStore = RemoteHitStore(db.mediaDao())
