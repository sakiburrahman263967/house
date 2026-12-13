package com.sakib.mymoviehouse.player.mpv

import android.content.Context
import `is`.xyz.mpv.MPVLib

object MpvProbe {
    fun create(appctx: Context) = MPVLib.create(appctx)

    fun init() = MPVLib.init()

    fun destroy() = MPVLib.destroy()
}
