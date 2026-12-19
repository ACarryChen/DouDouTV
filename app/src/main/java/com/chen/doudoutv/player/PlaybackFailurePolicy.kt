package com.chen.doudoutv.player

/**
 * 播放失败判定与文案（双端共用）：
 *  - 片尾坏数据按「看完」处理，交给连播；
 *  - 404/403/412 视为死链，允许强制刷新解析一次；
 *  - Media3 错误码翻译成用户能看懂的中文。
 */
internal object PlaybackFailurePolicy {

    private const val TAIL_ERROR_TOLERANCE_MS = 5_000L

    fun isDeadStatus(causeMessage: String?): Boolean {
        val msg = causeMessage ?: return false
        return msg.startsWith("HTTP 404") ||
            msg.startsWith("HTTP 403") ||
            msg.startsWith("HTTP 412")
    }

    fun isTailSourceError(
        durationMs: Long,
        positionMs: Long,
        bufferedPositionMs: Long,
        toleranceMs: Long = TAIL_ERROR_TOLERANCE_MS,
    ): Boolean {
        if (durationMs <= 0L) return false
        return maxOf(positionMs, bufferedPositionMs) >= durationMs - toleranceMs
    }

    fun translate(errorCodeName: String, causeMessage: String?): String {
        val cause = causeMessage ?: ""
        return when {
            cause.startsWith("HTTP 404") -> cause
            cause.startsWith("HTTP 403") || cause.startsWith("HTTP 412") -> cause
            errorCodeName.contains("BAD_HTTP") -> "视频源不可用，请检查来源或切换其他线路"
            // 容器读到损坏数据（片尾补零、上传截断），不是网络问题
            cause.contains("varint") || cause.contains("EOF found") ->
                "视频文件不完整（读到损坏数据），可换一条线路试试"
            errorCodeName == "ERROR_CODE_IO_UNSPECIFIED" -> "网络连接异常，请检查网络设置"
            errorCodeName == "ERROR_CODE_PARSING_CONTAINER_UNSUPPORTED" -> "视频格式不支持"
            else -> "播放失败：$errorCodeName"
        }
    }
}
