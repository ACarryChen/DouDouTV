package com.chen.doudoutv

import android.app.Application
import android.content.Context
import com.chen.doudoutv.data.EmbyRepository
import com.chen.doudoutv.data.LibraryRepository
import com.chen.doudoutv.data.MediaIngest
import com.chen.doudoutv.data.PlaybackUrlRepository
import com.chen.doudoutv.data.RemoteHitStore
import com.chen.doudoutv.data.ScrapeRepository
import com.chen.doudoutv.data.SearchRepository
import com.chen.doudoutv.data.SearchResultCache
import com.chen.doudoutv.data.SourceRepository
import com.chen.doudoutv.data.TvBoxRepository
import com.chen.doudoutv.data.db.AppDatabase

/**
 * 手写依赖图：应用级单例集中在这里创建与持有，替代全局 `DouDouTvApp.instance` 取依赖。
 * 不引入 DI 框架（Hilt 等），装配关系一眼看完。
 */
class AppGraph(app: Application) {

    val db: AppDatabase = AppDatabase.get(app)
    private val ingest = MediaIngest(db)
    private val hits = RemoteHitStore(db.mediaDao())
    private val searchCache = SearchResultCache()

    val library = LibraryRepository(app, db)
    val sources = SourceRepository(app, db, searchCache)
    val search = SearchRepository(app, db, hits, ingest, searchCache)
    val scrape = ScrapeRepository(db)
    val emby = EmbyRepository(app, db, ingest) { library.clearEmbyDetailCache() }
    val tvbox = TvBoxRepository(app, db, ingest, hits)
    val playback = PlaybackUrlRepository(app, db)

    companion object {
        fun of(context: Context): AppGraph =
            (context.applicationContext as DouDouTvApp).graph
    }
}
