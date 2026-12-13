package com.sakib.mymoviehouse.player.mpv

import `is`.xyz.mpv.MPVLib

object MpvProbe {
    fun create() = MPVLib.create()

    fun init() = MPVLib.init()

    fun destroy() = MPVLib.destroy()
}
