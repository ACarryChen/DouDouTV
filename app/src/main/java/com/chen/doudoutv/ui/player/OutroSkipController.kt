package com.chen.doudoutv.ui.player

/**
 * 跳过片尾的共用状态机（手机 / TV 两端播放器共用）。
 *
 * 用户设的是绝对时间点 [outroPositionMs]：
 *  · 播到该位置前 [leadMs] 毫秒进入倒计时窗口，返回剩余秒数；
 *  · 播到该位置返回 [Action.FireNext]，每集只切一次；
 *  · 用户往回拖出窗口时返回 [Action.ClearCountdown]，撤销顶部提示。
 *
 * 条件不满足（开关关、暂停、时长未知、没有下一集）时保持内部状态不变并返回 [Action.None]。
 */
internal class OutroSkipController(
    private val leadMs: Long = 5_000L,
) {

    sealed interface Action {
        data object None : Action
        data object ClearCountdown : Action
        data class Countdown(val seconds: Long) : Action
        data object FireNext : Action
    }

    /** 正在倒计时片尾的分集 id（-1=没有） */
    private var countdownId = -1L

    /** 已经为片尾切过集的分集 id：同一集只切一次，避免末帧反复触发 */
    private var firedId = 0L

    /** 切集 / 重播时复位：同一集重新播到片尾可以再次倒数与切集 */
    fun reset() {
        countdownId = -1L
        firedId = 0L
    }

    fun nextAction(
        enabled: Boolean,
        episodeId: Long,
        positionMs: Long,
        durationMs: Long,
        isPlaying: Boolean,
        outroPositionMs: Long,
        hasNext: Boolean,
    ): Action {
        if (!enabled || outroPositionMs <= 0L || durationMs <= 0L || !isPlaying || !hasNext) {
            return Action.None
        }
        val leadStart = outroPositionMs - leadMs
        return when {
            positionMs < leadStart -> {
                if (countdownId == episodeId) {
                    countdownId = -1L
                    Action.ClearCountdown
                } else {
                    Action.None
                }
            }
            positionMs < outroPositionMs -> {
                countdownId = episodeId
                Action.Countdown(seconds = (outroPositionMs - positionMs + 999L) / 1000L)
            }
            else -> {
                if (countdownId == episodeId && firedId != episodeId) {
                    firedId = episodeId
                    countdownId = -1L
                    Action.FireNext
                } else {
                    Action.None
                }
            }
        }
    }
}
