package com.sakib.mymoviehouse

import android.app.Application
import coil.ImageLoader
import coil.ImageLoaderFactory
import coil.disk.DiskCache
import coil.memory.MemoryCache
import com.sakib.mymoviehouse.startup.AppStartupCoordinator
import com.sakib.mymoviehouse.util.MediaImageUrl
import com.sakib.mymoviehouse.util.NetworkUtils
import okhttp3.ConnectionPool
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.ResponseBody.Companion.toResponseBody
import java.util.concurrent.TimeUnit

/**
 * Application entry point delegating storage/cache initialization to [AppStartupCoordinator] on IO
 * so Application.onCreate stays fast on the main thread, while heavy warmups run after the first Home frame.
 */
class MyMovieHouseApplication : Application(), ImageLoaderFactory {

    override fun onCreate() {
        super.onCreate()
        AppStartupCoordinator.onProcessStart()
        NetworkUtils.init(this)
        AppStartupCoordinator.startCoreStorageInit(this)
    }

    override fun newImageLoader(): ImageLoader {
        val imageHttpClient = OkHttpClient.Builder()
            .connectionPool(ConnectionPool(16, 2, TimeUnit.MINUTES))
            .connectTimeout(10, TimeUnit.SECONDS)
            .readTimeout(15, TimeUnit.SECONDS)
            .retryOnConnectionFailure(true)
            .addInterceptor { chain ->
                val response = chain.proceed(chain.request())
                val finalUrl = response.request.url.toString()
                val contentType = response.header("Content-Type")
                val contentLength = response.body?.contentLength() ?: -1L
                if (MediaImageUrl.isKnownPlaceholderResponse(finalUrl, contentType, contentLength)) {
                    response.close()
                    response.newBuilder()
                        .code(404)
                        .message("Placeholder image rejected")
                        .body(ByteArray(0).toResponseBody("text/plain".toMediaType()))
                        .build()
                } else {
                    response
                }
            }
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
