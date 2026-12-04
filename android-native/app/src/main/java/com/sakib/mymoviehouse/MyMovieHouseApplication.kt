package com.sakib.mymoviehouse

import android.app.Application
import coil.ImageLoader
import coil.ImageLoaderFactory
import coil.disk.DiskCache
import coil.memory.MemoryCache
import com.sakib.mymoviehouse.data.local.LocalCloudstreamProxy
import com.sakib.mymoviehouse.data.local.LocalSourcesStore
import com.sakib.mymoviehouse.data.local.PrefsStore
import com.sakib.mymoviehouse.data.remote.CloudstreamPluginLoader

/**
 * Application entry point initializing SharedPreferences store, Coil image memory+disk cache,
 * native .cs3 DexClassLoader runtime, and local 127.0.0.1:8080 CloudStream proxy.
 */
class MyMovieHouseApplication : Application(), ImageLoaderFactory {

    override fun onCreate() {
        super.onCreate()
        PrefsStore.init(this)
        LocalSourcesStore.init(this)
        CloudstreamPluginLoader.init(this)
        Thread { LocalCloudstreamProxy.ensureStarted() }.start()
    }

    override fun newImageLoader(): ImageLoader {
        return ImageLoader.Builder(this)
            .memoryCache {
                MemoryCache.Builder(this)
                    .maxSizePercent(0.22)
                    .build()
            }
            .diskCache {
                DiskCache.Builder()
                    .directory(cacheDir.resolve("coil_poster_cache"))
                    .maxSizeBytes(120L * 1024L * 1024L)
                    .build()
            }
            .allowRgb565(true)
            .crossfade(false)
            .build()
    }
}
