package com.sakib.mymoviehouse.player.mpv

import android.content.Context
import android.net.Uri
import android.os.ParcelFileDescriptor
import android.view.ViewGroup
import androidx.core.content.FileProvider
import java.io.File

/**
 * MPV-infinity player wrapper.
 * Provides a unified API over the MPV-infinity native player so the rest of the app
 * does not depend directly on LibVLC classes.
 */
class MpvPlayerWrapper private constructor(
    private val context: Context,
    private val nativePlayer: Any
) {

    /** Current playback position in milliseconds, or -1 if unknown. */
    var currentPositionMs: Long
        get() = try {
            nativePlayer.javaClass.getMethod("getCurrentPositionMs").invoke(nativePlayer) as Long
        } catch (e: Exception) {
            -1L
        }

    /** Duration in milliseconds, or -1 if unknown. */
    var durationMs: Long
        get() = try {
            nativePlayer.javaClass.getMethod("getDurationMs").invoke(nativePlayer) as Long
        } catch (e: Exception) {
            -1L
        }

    /** Whether the player is currently playing. */
    var isPlaying: Boolean
        get() = try {
            nativePlayer.javaClass.getMethod("isPlaying").invoke(nativePlayer) as Boolean
        } catch (e: Exception) {
            false
        }

    /** Whether hardware decoding is enabled. */
    var hwDecoderEnabled: Boolean
        get() = true
        set(value) {
            try {
                nativePlayer.javaClass.getMethod("setHWDecoderEnabled", Boolean::class.java)
                    .invoke(nativePlayer, value)
            } catch (e: Exception) {
                // MPV-infinity may not expose this; ignore silently.
            }
        }

    /** Playback rate (1.0f = normal). */
    var playbackRate: Float
        get() = try {
            nativePlayer.javaClass.getMethod("getPlaybackRate").invoke(nativePlayer) as Float
        } catch (e: Exception) {
            1.0f
        }
        set(value) {
            try {
                nativePlayer.javaClass.getMethod("setPlaybackRate", Float::class.java)
                    .invoke(nativePlayer, value)
            } catch (e: Exception) {
                // ignore
            }
        }

    /** Volume 0-200. */
    var volume: Int
        get() = try {
            nativePlayer.javaClass.getMethod("getVolume").invoke(nativePlayer) as Int
        } catch (e: Exception) {
            100
        }
        set(value) {
            try {
                nativePlayer.javaClass.getMethod("setVolume", Int::class.java)
                    .invoke(nativePlayer, value.coerceIn(0, 200))
            } catch (e: Exception) {
                // ignore
            }
        }

    /** Aspect ratio mode. */
    var aspectRatio: String
        get() = try {
            nativePlayer.javaClass.getMethod("getAspectRatio").invoke(nativePlayer) as String
        } catch (e: Exception) {
            "default"
        }
        set(value) {
            try {
                nativePlayer.javaClass.getMethod("setAspectRatio", String::class.java)
                    .invoke(nativePlayer, value)
            } catch (e: Exception) {
                // ignore
            }
        }

    /** Event listener callbacks. */
    var onEvent: ((MpvEvent) -> Unit)? = null

    fun play() {
        try {
            nativePlayer.javaClass.getMethod("play").invoke(nativePlayer)
        } catch (e: Exception) {
            // ignore
        }
    }

    fun pause() {
        try {
            nativePlayer.javaClass.getMethod("pause").invoke(nativePlayer)
        } catch (e: Exception) {
            // ignore
        }
    }

    fun stop() {
        try {
            nativePlayer.javaClass.getMethod("stop").invoke(nativePlayer)
        } catch (e: Exception) {
            // ignore
        }
    }

    fun release() {
        try {
            nativePlayer.javaClass.getMethod("release").invoke(nativePlayer)
        } catch (e: Exception) {
            // ignore
        }
    }

    fun seekToMs(positionMs: Long) {
        try {
            nativePlayer.javaClass.getMethod("seekToMs", Long::class.java)
                .invoke(nativePlayer, positionMs)
        } catch (e: Exception) {
            // ignore
        }
    }

    fun setVideoSurface(view: ViewGroup) {
        try {
            nativePlayer.javaClass.getMethod("setVideoSurface", ViewGroup::class.java)
                .invoke(nativePlayer, view)
        } catch (e: Exception) {
            // ignore
        }
    }

    fun detachViews() {
        try {
            nativePlayer.javaClass.getMethod("detachViews").invoke(nativePlayer)
        } catch (e: Exception) {
            // ignore
        }
    }

    /** Create a new MPV player instance. */
    companion object {
        fun create(context: Context, options: List<String> = emptyList()): MpvPlayerWrapper? {
            return try {
                val clazz = Class.forName("com.zhinfinity.mpvinfinity.MpvPlayer")
                val constructor = clazz.getConstructor(Context::class.java, List::class.java)
                val instance = constructor.newInstance(context, options)
                MpvPlayerWrapper(context, instance)
            } catch (e: Exception) {
                null
            }
        }

        fun createMedia(nativePlayer: Any, uri: Uri, headers: Map<String, String> = emptyMap()): Any {
            return try {
                val clazz = Class.forName("com.zhinfinity.mpvinfinity.MpvMedia")
                val ctor = clazz.getConstructor(Any::class.java, Uri::class.java, Map::class.java)
                ctor.newInstance(nativePlayer, uri, headers)
            } catch (e: Exception) {
                // Fallback: try simpler constructor
                try {
                    val clazz = Class.forName("com.zhinfinity.mpvinfinity.MpvMedia")
                    val ctor = clazz.getConstructor(Any::class.java, Uri::class.java)
                    ctor.newInstance(nativePlayer, uri)
                } catch (e2: Exception) {
                    null
                }
            }
        }

        fun createMediaFromFd(nativePlayer: Any, fd: ParcelFileDescriptor): Any {
            return try {
                val clazz = Class.forName("com.zhinfinity.mpvinfinity.MpvMedia")
                val ctor = clazz.getConstructor(Any::class.java, ParcelFileDescriptor::class.java)
                ctor.newInstance(nativePlayer, fd)
            } catch (e: Exception) {
                null
            }
        }
    }
}

data class MpvEvent(
    val type: String,
    val value: Any? = null
)

/** Build a content:// URI for a file so MPV can open it via FileProvider. */
fun buildContentUri(context: Context, filePath: String): String {
    val file = File(filePath)
    return try {
        FileProvider.getUriForFile(context, "${context.packageName}.provider", file).toString()
    } catch (e: Exception) {
        Uri.fromFile(file).toString()
    }
}