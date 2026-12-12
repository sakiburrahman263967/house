package com.sakib.mymoviehouse.ui

import java.util.Locale

internal object SnifferMediaTypes {
    private val videoExtensions = listOf(".mp4", ".m3u8", ".webm", ".mkv", ".m4v", ".mov")
    private val audioExtensions = listOf(".mp3", ".m4a", ".aac", ".ogg", ".wav")

    fun isMediaUrl(url: String): Boolean {
        val path = url.substringBefore('?').substringBefore('#').lowercase(Locale.ROOT)
        return (videoExtensions + audioExtensions).any(path::endsWith)
    }


    fun isHlsUrl(url: String): Boolean =
        url.substringBefore('?').substringBefore('#').endsWith(".m3u8", true)

    fun typeLabel(url: String): String {
        val path = url.substringBefore('?').substringBefore('#').lowercase(Locale.ROOT)
        return when {
            path.endsWith(".m3u8") -> "M3U8 video"
            path.endsWith(".mp4") -> "MP4 video"
            path.endsWith(".webm") -> "WebM video"
            path.endsWith(".mkv") -> "MKV video"
            path.endsWith(".mp3") -> "MP3 audio"
            path.endsWith(".m4a") -> "M4A audio"
            else -> "Media link"
        }
    }
}
