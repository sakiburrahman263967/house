@file:Suppress("unused", "MemberVisibilityCanBePrivate")

package com.lagradost.cloudstream3.plugins

import com.lagradost.cloudstream3.CloudstreamRuntimeRegistry
import com.lagradost.cloudstream3.MainAPI
import com.lagradost.cloudstream3.utils.ExtractorApi

@Target(AnnotationTarget.CLASS)
@Retention(AnnotationRetention.RUNTIME)
annotation class CloudstreamPlugin

abstract class BasePlugin {
    open fun load() {}

    protected fun registerMainAPI(api: MainAPI) {
        CloudstreamRuntimeRegistry.registeredApis.add(api)
    }

    protected fun registerExtractorAPI(extractor: ExtractorApi) {
        CloudstreamRuntimeRegistry.registeredExtractors.add(extractor)
    }
}
