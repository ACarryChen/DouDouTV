package com.chen.doudoutv.core

/** 片头/片尾时长的展示文案：1:30 / 12:30 这种分秒格式 */
fun fmtIntroMs(ms: Long): String {
    val totalSec = (ms / 1000L).coerceAtLeast(0L)
    return "%d:%02d".format(totalSec / 60, totalSec % 60)
}
