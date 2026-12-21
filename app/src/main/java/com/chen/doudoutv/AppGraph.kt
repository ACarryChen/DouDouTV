package com.chen.doudoutv

import android.app.Application
import android.content.Context
import com.chen.doudoutv.data.DataGraph
import com.chen.doudoutv.data.db.AppDatabase

/**
 * 手写依赖图：应用级单例集中在这里创建与持有，替代全局 `DouDouTvApp.instance` 取依赖。
 * 不引入 DI 框架（Hilt 等），装配关系一眼看完。
 */
class AppGraph(app: Application) {

    private val data = DataGraph(app)

    val db: AppDatabase get() = data.db
    val library get() = data.library
    val sources get() = data.sources
    val search get() = data.search
    val scrape get() = data.scrape
    val emby get() = data.emby
    val tvbox get() = data.tvbox
    val playback get() = data.playback

    companion object {
        fun of(context: Context): AppGraph =
            (context.applicationContext as DouDouTvApp).graph
    }
}
