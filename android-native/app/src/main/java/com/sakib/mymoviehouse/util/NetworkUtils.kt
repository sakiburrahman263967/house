package com.sakib.mymoviehouse.util

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import com.sakib.mymoviehouse.data.local.PrefsStore

object NetworkUtils {

    @Volatile
    private var appContext: Context? = null

    fun init(context: Context) {
        appContext = context.applicationContext
    }

    /**
     * Returns true when background prefetching is permitted under the user's
     * "Wi-Fi only prefetch" setting (default ON).
     */
    fun isPrefetchAllowed(context: Context? = appContext): Boolean {
        if (!PrefsStore.prefetchWifiOnly.value) return true
        val ctx = context ?: return true
        return !isActiveNetworkMetered(ctx)
    }

    fun isActiveNetworkMetered(context: Context): Boolean {
        val cm = context.applicationContext.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
            ?: return false
        if (cm.isActiveNetworkMetered) return true
        val active = cm.activeNetwork ?: return true
        val caps = cm.getNetworkCapabilities(active) ?: return false
        if (!caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)) return true
        return !caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_METERED)
    }
}
