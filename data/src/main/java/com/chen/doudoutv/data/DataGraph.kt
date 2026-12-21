package com.chen.doudoutv.data

import android.app.Application
import com.chen.doudoutv.data.db.AppDatabase

/**
 * 数据舱内的装配入口：仓储构造与中间协作对象都保持模块内可见，
 * 应用层只通过这里拿到仓储单例。
 */
class DataGraph(app: Application) {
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
}
