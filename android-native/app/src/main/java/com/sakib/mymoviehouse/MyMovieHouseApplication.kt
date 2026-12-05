package com.sakib.mymoviehouse

import android.app.Application
import coil.ImageLoader
import coil.ImageLoaderFactory
import coil.disk.DiskCache
import coil.memory.MemoryCache
import com.sakib.mymoviehouse.data.local.LocalCloudstreamProxy
import com.sakib.mymoviehouse.data.local.LocalSourcesStore
import com.sakib.mymoviehouse.data.local.PersistentApiCache
import com.sakib.mymoviehouse.data.local.PrefsStore
import com.sakib.mymoviehouse.data.local.cache.HttpCacheRepository
import com.sakib.mymoviehouse.data.remote.CloudstreamPluginLoader
import com.sakib.mymoviehouse.util.NetworkUtils

import okhttp3.ConnectionPool
import okhttp3.OkHttpClient
import java.util.concurrent.TimeUnit

/**
 * Application entry point initializing SharedPreferences store, persistent API/addon disk cache,
 * Coil image memory+disk cache, native .cs3 DexClassLoader runtime, and local 127.0.0.1:8080 CloudStream proxy.
 */
class MyMovieHouseApplication : Application(), ImageLoaderFactory {

    override fun onCreate() {
        super.onCreate()
        PrefsStore.init(this)
        NetworkUtils.init(this)
        PersistentApiCache.init(this)
        HttpCacheRepository.init(this)
        LocalSourcesStore.init(this)
        CloudstreamPluginLoader.init(this)
        Thread { LocalCloudstreamProxy.ensureStarted() }.start()
    }

    override fun newImageLoader(): ImageLoader {
        val imageHttpClient = OkHttpClient.Builder()
            .connectionPool(ConnectionPool(16, 2, TimeUnit.MINUTES))
            .connectTimeout(10, TimeUnit.SECONDS)
            .readTimeout(15, TimeUnit.SECONDS)
            .retryOnConnectionFailure(true)
            .build()

        return ImageLoader.Builder(this)
            .okHttpClient(imageHttpClient)
            .memoryCache {
                MemoryCache.Builder(this)
                    .maxSizePercent(0.28)
                    .build()
            }
            .diskCache {
                DiskCache.Builder()
                    .directory(cacheDir.resolve("coil_poster_cache"))
                    .maxSizeBytes(180L * 1024L * 1024L)
                    .build()
            }
            .bitmapFactoryMaxParallelism(4)
            .allowRgb565(true)
            .crossfade(false)
            .build()
    }
}
