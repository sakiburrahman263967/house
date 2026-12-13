package com.sakib.mymoviehouse.player.mpv

import android.content.Context
import `is`.xyz.mpv.MPVLib

object MpvProbe {
    // Catch Throwable: a missing native lib throws UnsatisfiedLinkError
    // (an Error, not Exception) from MPVLib's static initializer.
    fun create(appctx: Context) = runCatching { MPVLib.create(appctx) }

    fun init() = runCatching { MPVLib.init() }

    fun destroy() = runCatching { MPVLib.destroy() }
}
