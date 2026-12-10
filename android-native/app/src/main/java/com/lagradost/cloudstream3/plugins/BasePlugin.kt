@file:Suppress("unused", "MemberVisibilityCanBePrivate")

package com.lagradost.cloudstream3.plugins

import android.content.Context
import android.content.res.Resources
import com.lagradost.cloudstream3.CloudstreamRuntimeRegistry
import com.lagradost.cloudstream3.MainAPI
import com.lagradost.cloudstream3.utils.ExtractorApi

@Target(AnnotationTarget.CLASS)
@Retention(AnnotationRetention.RUNTIME)
annotation class CloudstreamPlugin

abstract class BasePlugin {
    open var filename: String? = null

    open fun load() {}

    @Throws(Throwable::class)
    open fun load(context: Context) {
        load()
    }

    open fun beforeUnload() {}

    protected fun registerMainAPI(api: MainAPI) {
        CloudstreamRuntimeRegistry.registeredApis.add(api)
    }

    protected fun registerExtractorAPI(extractor: ExtractorApi) {
        CloudstreamRuntimeRegistry.registeredExtractors.add(extractor)
    }
}

abstract class Plugin : BasePlugin() {
    var resources: Resources? = null
    var openSettings: ((context: Context) -> Unit)? = null
}

