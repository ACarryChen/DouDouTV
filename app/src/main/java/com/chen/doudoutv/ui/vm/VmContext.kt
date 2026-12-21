package com.chen.doudoutv.ui.vm

import android.app.Application
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.chen.doudoutv.AppGraph
import kotlinx.coroutines.CoroutineScope

/** ViewModel 拆分后各控制器共享的界面信号与进程级状态。 */
internal class VmContext(
    val app: Application,
    val scope: CoroutineScope,
    val graph: AppGraph
) {
    var message by mutableStateOf<String?>(null)
    var scanning by mutableStateOf(false)
    var scanMessage by mutableStateOf("")
    var scanFetched by mutableStateOf(0)
    var scanTotal by mutableStateOf(0)
    val syncingSourceIds = mutableStateMapOf<Long, Boolean>()

    /** 搜索刷新版本号：线路屏蔽/恢复、来源改名/改配置时自增 */
    var hideEpoch by mutableIntStateOf(0)
}
