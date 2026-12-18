package com.chen.doudoutv.player

import com.chen.doudoutv.data.model.MediaEntity

/**
 * 选集队列的纯逻辑：当前集下标、上一集 / 下一集、邻集、片尾预热时机。
 *
 * 这些判断以前散在两个播放器的 prevEpisode / nextEpisode / autoNext / prefetch 里，
 * 边界条件（-1、首集、末集、电影）各写一遍，改一处很容易只改一端。
 */
internal object EpisodeQueue {

    /** 当前集在列表里的下标；-1 = 电影，或列表还没加载出来 */
    fun indexOf(episodes: List<MediaEntity>, currentId: Long?): Int {
        if (currentId == null) return -1
        return episodes.indexOfFirst { it.id == currentId }
    }

    /** 上一集；当前是第一集、或根本不在列表里时返回 null */
    fun previous(episodes: List<MediaEntity>, currentId: Long?): MediaEntity? {
        val index = indexOf(episodes, currentId)
        if (index <= 0) return null
        return episodes.getOrNull(index - 1)
    }

    /** 下一集；当前是末集、或根本不在列表里时返回 null */
    fun next(episodes: List<MediaEntity>, currentId: Long?): MediaEntity? {
        val index = indexOf(episodes, currentId)
        if (index < 0 || index >= episodes.size - 1) return null
        return episodes.getOrNull(index + 1)
    }

    /** 当前集的前后邻集（切集预热用）：列表两端自动少一个 */
    fun neighbors(episodes: List<MediaEntity>, currentId: Long?): List<MediaEntity> {
        val index = indexOf(episodes, currentId)
        if (index < 0) return emptyList()
        return listOfNotNull(episodes.getOrNull(index - 1), episodes.getOrNull(index + 1))
    }

    /**
     * 是否该预热下一集。
     *
     * 直链带签名、有时效：一集 45 分钟，太早解析到真正切集时早就过期了，
     * 白跑一次源站还占着缓存。所以只在片尾前 [thresholdMs] 内动手。
     */
    fun shouldPrefetch(
        durationMs: Long,
        positionMs: Long,
        thresholdMs: Long = 90_000L,
    ): Boolean = durationMs > 0L && durationMs - positionMs <= thresholdMs
}