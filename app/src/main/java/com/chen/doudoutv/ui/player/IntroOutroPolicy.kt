package com.chen.doudoutv.ui.player

/**
 * 片头 / 片尾手动配置的校验与存储键规则（双端播放器共用）。
 *
 * 片头存在剧集壳行（走 LibraryRepository），片尾只在播放器里用、按 seriesKey 存 player_prefs。
 */
internal object IntroOutroPolicy {

    private const val MAX_INTRO_POSITION_MS = 600_000L
    private const val MIN_INTRO_POSITION_MS = 1_000L

    enum class IntroPositionIssue { TooEarly, TooLate }

    /** 片头设置位置校验：null 表示可以写入 */
    fun introPositionIssue(positionMs: Long): IntroPositionIssue? = when {
        positionMs > MAX_INTRO_POSITION_MS -> IntroPositionIssue.TooLate
        positionMs < MIN_INTRO_POSITION_MS -> IntroPositionIssue.TooEarly
        else -> null
    }

    fun introPositionMessage(issue: IntroPositionIssue): String = when (issue) {
        IntroPositionIssue.TooLate -> "片头位置超过 10 分钟，请回退到片头附近再设置"
        IntroPositionIssue.TooEarly -> "等画面播到片头结尾时再按"
    }

    /** 片尾绝对位置合法性：必须在 (0, duration] 内，否则按清除处理（0） */
    fun safeOutroPosition(positionMs: Long, durationMs: Long): Long =
        if (positionMs > 0L && durationMs > 0L && positionMs <= durationMs) positionMs else 0L

    /** 片尾配置在 player_prefs 里的键：按 seriesKey 存，全剧生效 */
    fun outroKey(seriesKey: String): String = "outro_pos_$seriesKey"
}
