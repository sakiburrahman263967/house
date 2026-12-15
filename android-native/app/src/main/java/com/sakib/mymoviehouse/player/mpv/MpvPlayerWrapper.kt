package com.sakib.mymoviehouse.player.mpv

import android.content.Context
import android.net.Uri
import android.os.ParcelFileDescriptor
import android.view.Surface
import android.view.SurfaceHolder
import android.view.SurfaceView
import androidx.core.content.FileProvider
import `is`.xyz.mpv.MPVLib
import java.io.File

/**
 * Unified MPV player wrapper built on the real `is.xyz.mpv.MPVLib` API
 * (mpvRex-libmpv, the same native engine MPV-infinity ships).
 *
 * One wrapper instance owns one MPVLib core. The rest of the app talks to
 * this class only — no LibVLC classes anywhere.
 *
 * Threading: MPVLib property reads/writes are thread-safe. Events arrive on
 * MPV's internal thread; [onEvent] is always invoked on the main thread.
 */
class MpvPlayerWrapper private constructor(
    private val appContext: Context,
) : MPVLib.EventObserver {

    @Volatile
    private var released = false

    /** Event listener callbacks (main thread). */
    var onEvent: ((MpvEvent) -> Unit)? = null

    private var surfaceView: SurfaceView? = null
    private var surfaceHolder: SurfaceHolder.Callback? = null

    /** True while a surface is attached to the native core. */
    @Volatile
    private var surfaceAttached = false

    /** A load requested before any surface was attached; fired on attach. */
    private data class PendingLoad(val url: String, val headers: Map<String, String>)

    @Volatile
    private var pendingLoad: PendingLoad? = null

    /** Retains ParcelFileDescriptor for fd:// sources until replaced or released. */
    @Volatile
    private var ownedFd: ParcelFileDescriptor? = null

    /** Last EQ values pushed to mpv; unchanged re-applies are skipped. */
    @Volatile
    private var lastVideoEq: List<Float>? = null

    /** Last vf filter chain pushed to mpv (null = never set). */
    @Volatile
    private var lastVf: String? = null

    /**
     * True once the current file reached FILE_LOADED. Used to tell a real
     * end-of-stream apart from a load failure: MPV fires END_FILE for both,
     * and a failed load (403, dead URL, unsupported codec) otherwise ends
     * as a silent black screen with no error shown.
     */
    @Volatile
    private var playbackStarted = false

    // ------------------------------------------------------------------
    // Properties (backed by MPVLib)
    // ------------------------------------------------------------------

    /** Current playback position in milliseconds, or -1 if unknown. */
    val currentPositionMs: Long
        get() = if (released) -1L else runCatching {
            ((MPVLib.getPropertyDouble("time-pos") ?: 0.0) * 1000.0).toLong()
        }.getOrDefault(-1L)

    /** Duration in milliseconds, or -1 if unknown. */
    val durationMs: Long
        get() = if (released) -1L else runCatching {
            ((MPVLib.getPropertyDouble("duration") ?: 0.0) * 1000.0).toLong()
        }.getOrDefault(-1L)

    /** Whether the player is currently playing. */
    val isPlaying: Boolean
        get() = if (released) false else runCatching {
            MPVLib.getPropertyBoolean("pause") == false
        }.getOrDefault(false)

    /** Whether hardware decoding is enabled (mediacodec). */
    var hwDecoderEnabled: Boolean
        get() = if (released) true else runCatching {
            MPVLib.getPropertyString("hwdec")?.contains("mediacodec") == true
        }.getOrDefault(true)
        set(value) {
            if (released) return
            runCatching {
                MPVLib.setPropertyString("hwdec", if (value) "mediacodec-copy" else "no")
            }
        }

    /** Playback rate (1.0f = normal). */
    var playbackRate: Float
        get() = if (released) 1.0f else runCatching {
            (MPVLib.getPropertyDouble("speed") ?: 1.0).toFloat()
        }.getOrDefault(1.0f)
        set(value) {
            if (released) return
            runCatching { MPVLib.setPropertyDouble("speed", value.toDouble()) }
        }

    /** Volume 0-200 (MPV volume scale). */
    var volume: Int
        get() = if (released) 100 else runCatching {
            MPVLib.getPropertyInt("volume") ?: 100
        }.getOrDefault(100)
        set(value) {
            if (released) return
            runCatching { MPVLib.setPropertyInt("volume", value.coerceIn(0, 200)) }
        }

    /** Aspect ratio string ("16:9", "4:3", "2.35:1", "-1" = auto). */
    var aspectRatio: String
        get() = if (released) "-1" else runCatching {
            MPVLib.getPropertyString("video-aspect-override") ?: "-1"
        }.getOrDefault("-1")
        set(value) {
            if (released) return
            runCatching { MPVLib.setPropertyString("video-aspect-override", value) }
        }

    /** Video width in pixels (0 if unknown). */
    val videoWidth: Int
        get() = if (released) 0 else runCatching {
            MPVLib.getPropertyInt("width") ?: 0
        }.getOrDefault(0)

    /** Video height in pixels (0 if unknown). */
    val videoHeight: Int
        get() = if (released) 0 else runCatching {
            MPVLib.getPropertyInt("height") ?: 0
        }.getOrDefault(0)

    // ------------------------------------------------------------------
    // Transport
    // ------------------------------------------------------------------

    fun play() {
        if (released) return
        runCatching { MPVLib.setPropertyBoolean("pause", false) }
    }

    fun pause() {
        if (released) return
        runCatching { MPVLib.setPropertyBoolean("pause", true) }
    }

    fun stop() {
        if (released) return
        runCatching { MPVLib.command("stop") }
    }

    fun seekToMs(positionMs: Long) {
        if (released) return
        runCatching {
            // MPVLib.command is varargs: each argument is one command token.
            MPVLib.command("seek", (positionMs / 1000.0).toString(), "absolute")
        }
    }

    /** Seek by a relative offset in milliseconds. */
    fun seekByMs(deltaMs: Long) {
        if (released) return
        runCatching {
            MPVLib.command("seek", (deltaMs / 1000.0).toString(), "relative")
        }
    }

    // ------------------------------------------------------------------
    // Media loading
    // ------------------------------------------------------------------

    /**
     * Load a media source. [uri] may be http(s), file, content or fd://.
     * [headers] are sent as HTTP headers (User-Agent, Referer, Cookie...).
     */
    fun load(uri: Uri, headers: Map<String, String> = emptyMap()) {
        if (released) return
        val prevFd = ownedFd
        ownedFd = null
        if (prevFd != null) runCatching { prevFd.close() }
        val url = uri.toString()
        // MPV needs a surface before it can render; if none is attached yet
        // (Compose AndroidView factory runs after this LaunchedEffect),
        // remember the load and fire it from attachSurface().
        if (surfaceView == null) {
            pendingLoad = PendingLoad(url, headers)
            return
        }
        doLoad(url, headers)
    }

    private fun doLoad(url: String, headers: Map<String, String>) {
        lastVideoEq = null
        runCatching {
            val ua = headers["User-Agent"] ?: headers["user-agent"]
            if (!ua.isNullOrBlank()) {
                MPVLib.setPropertyString("user-agent", ua)
            }
            val referer = headers["Referer"] ?: headers["referer"]
            if (!referer.isNullOrBlank()) {
                MPVLib.setPropertyString("referrer", referer)
            }
            // Forward every remaining header (Cookie, X-Emby-Token,
            // Authorization, Origin, ...) via http-header-fields so HLS
            // segment requests carry the same auth as the playlist.
            // MPV applies these to all HTTP requests of this load.
            val extra = headers.entries
                .filter { (k, v) ->
                    v.isNotBlank() &&
                        !k.equals("User-Agent", true) &&
                        !k.equals("Referer", true) &&
                        !k.equals("Referrer", true)
                }
                .joinToString(",") { "${it.key}: ${it.value}" }
            MPVLib.setPropertyString("http-header-fields", extra)
            // MPVLib.command is varargs — one token per argument. Passing a
            // single "loadfile \"url\"" string is parsed as one command name
            // and silently does nothing (black screen, no error).
            MPVLib.command("loadfile", url)
        }.onFailure {
            android.util.Log.e("MPV", "loadfile failed: ${it.javaClass.simpleName}: ${it.message}")
        }
    }

    /** Load from an already-open file descriptor (content:// sources). */
    fun loadFromFd(fd: ParcelFileDescriptor) {
        if (released) {
            runCatching { fd.close() }
            return
        }
        val prevFd = ownedFd
        ownedFd = fd
        if (prevFd != null && prevFd !== fd) {
            runCatching { prevFd.close() }
        }
        // Same surface rule as load(): queue until a surface is attached,
        // otherwise MPV starts with no video output and stays black.
        if (surfaceView == null) {
            pendingLoad = PendingLoad("fd://${fd.fd}", emptyMap())
            return
        }
        lastVideoEq = null
        runCatching {
            MPVLib.command("loadfile", "fd://${fd.fd}")
        }
    }

    /** Add an external subtitle file/URL. */
    fun addSubtitle(uri: Uri) {
        if (released) return
        runCatching {
            MPVLib.command("sub-add", uri.toString())
        }
    }

    // ------------------------------------------------------------------
    // Tracks
    // ------------------------------------------------------------------

    data class TrackInfo(
        val id: Int,
        val type: String, // "video" | "audio" | "sub"
        val title: String,
        val lang: String,
        val selected: Boolean,
    )

    fun tracks(type: String): List<TrackInfo> {
        if (released) return emptyList()
        return runCatching {
            val count = MPVLib.getPropertyInt("track-list/count") ?: 0
            val result = ArrayList<TrackInfo>(count)
            for (i in 0 until count) {
                val t = MPVLib.getPropertyString("track-list/$i/type") ?: continue
                if (t != type) continue
                val id = MPVLib.getPropertyInt("track-list/$i/id") ?: continue
                val title = MPVLib.getPropertyString("track-list/$i/title")
                    ?: MPVLib.getPropertyString("track-list/$i/lang")
                    ?: "Track ${id + 1}"
                val lang = MPVLib.getPropertyString("track-list/$i/lang").orEmpty()
                val selected = MPVLib.getPropertyBoolean("track-list/$i/selected") == true
                result.add(TrackInfo(id, t, title, lang, selected))
            }
            result
        }.getOrDefault(emptyList())
    }

    fun selectTrack(type: String, trackId: Int) {
        if (released) return
        runCatching {
            val prop = when (type) {
                "audio" -> "aid"
                "sub" -> "sid"
                else -> "vid"
            }
            MPVLib.setPropertyInt(prop, trackId)
        }
    }

    fun disableSubtitles() {
        if (released) return
        runCatching { MPVLib.setPropertyString("sid", "no") }
    }

    // ------------------------------------------------------------------
    // Video adjustments (brightness/contrast/saturation/gamma/hue/sharpness)
    // ------------------------------------------------------------------

    fun setVideoEq(
        brightness: Float = 1f,
        contrast: Float = 1f,
        saturation: Float = 1f,
        gamma: Float = 1f,
        hueDeg: Float = 0f,
        sharpness: Float = 0f,
        force: Boolean = false,
    ) {
        if (released) return
        val key = listOf(brightness, contrast, saturation, gamma, hueDeg, sharpness)
        if (!force && key == lastVideoEq) return
        lastVideoEq = key

        // libmpv color/equalizer properties use -100.0 .. +100.0 (0.0 = neutral),
        // and `sharpen` is vo=gpu's built-in shader unsharp mask (0.0 .. 2.0).
        val mpvBrightness = ((brightness - 1.0) * 100.0).coerceIn(-100.0, 100.0)
        val mpvContrast = ((contrast - 1.0) * 100.0).coerceIn(-100.0, 100.0)
        val mpvSaturation = ((saturation - 1.0) * 100.0).coerceIn(-100.0, 100.0)
        val mpvGamma = ((gamma - 1.0) * 100.0).coerceIn(-100.0, 100.0)
        val mpvHue = ((hueDeg / 180.0) * 100.0).coerceIn(-100.0, 100.0)
        val mpvSharpen = (sharpness * 2.0).coerceIn(0.0, 2.0)

        runCatching { MPVLib.setPropertyDouble("brightness", mpvBrightness) }
        runCatching { MPVLib.setPropertyDouble("contrast", mpvContrast) }
        runCatching { MPVLib.setPropertyDouble("saturation", mpvSaturation) }
        runCatching { MPVLib.setPropertyDouble("gamma", mpvGamma) }
        runCatching { MPVLib.setPropertyDouble("hue", mpvHue) }
        runCatching { MPVLib.setPropertyDouble("sharpen", mpvSharpen) }
    }

    /** Set an MPV audio filter chain (e.g. "equalizer=..."). Empty clears. */
    fun setAudioFilter(filter: String) {
        if (released) return
        runCatching { MPVLib.setPropertyString("af", filter) }
    }

    /** Subtitle delay in microseconds (MPV sub-delay). */
    fun setSpuDelay(delayUs: Long) {
        if (released) return
        runCatching { MPVLib.setPropertyDouble("sub-delay", delayUs / 1_000_000.0) }
    }

    /** Set a raw MPV property (escape hatch for advanced options). */
    fun setProperty(name: String, value: String) {
        if (released) return
        runCatching { MPVLib.setPropertyString(name, value) }
    }

    fun setPropertyDouble(name: String, value: Double) {
        if (released) return
        runCatching { MPVLib.setPropertyDouble(name, value) }
    }

    // ------------------------------------------------------------------
    // Surface handling
    // ------------------------------------------------------------------

    /**
     * Attach this player to a [SurfaceView]. Safe to call repeatedly with the
     * same view (Compose AndroidView update). Detaches the previous view.
     */
    fun setVideoSurface(sv: SurfaceView) {
        if (released) return
        if (surfaceView === sv) {
            // Already attached to this view. Compose calls update{} on
            // every recomposition — re-attaching the same surface each
            // time churns the VO and can crash. Only attach if we have
            // not attached yet (surfaceCreated will also fire).
            if (!surfaceAttached) {
                sv.holder.surface?.let { attachSurface(it) }
            }
            return
        }
        detachViews()
        surfaceView = sv
        val callback = object : SurfaceHolder.Callback {
            override fun surfaceCreated(holder: SurfaceHolder) {
                attachSurface(holder.surface)
            }

            override fun surfaceChanged(holder: SurfaceHolder, format: Int, width: Int, height: Int) {
                attachSurface(holder.surface)
            }

            override fun surfaceDestroyed(holder: SurfaceHolder) {
                // Detach BEFORE the surface is torn down; leaving MPV
                // holding a dead surface is a native crash. (No vo=null
                // reset: `vo` is init-time only, see attachSurface.)
                surfaceAttached = false
                runCatching { MPVLib.detachSurface() }
            }
        }
        surfaceHolder = callback
        sv.holder.addCallback(callback)
        // If the surface already exists (view was laid out before attach), use it now.
        if (sv.holder.surface != null && sv.holder.surface.isValid) {
            attachSurface(sv.holder.surface)
        }
    }

    private fun attachSurface(surface: Surface) {
        if (released) return
        // Never attach an invalid/destroyed surface: MPV's native side
        // dereferences it and a stale surface is a hard native crash.
        if (!surface.isValid) return
        // NOTE: do NOT setPropertyString("vo", "gpu") here. `vo` is an
        // init-time option (already set in applyDefaultOptions before
        // MPVLib.init()); changing it at runtime reinitialises the video
        // output and can drop the current file / freeze on black.
        // attachSurface() alone is the correct runtime call.
        if (surfaceAttached) return
        surfaceAttached = true
        runCatching { MPVLib.attachSurface(surface) }
        // Fire a load that arrived before the surface existed.
        val pending = pendingLoad
        if (pending != null) {
            pendingLoad = null
            doLoad(pending.url, pending.headers)
        }
    }

    fun detachViews() {
        // Skip the native detach when this wrapper was already released and
        // the singleton core may have been destroyed — calling into a dead
        // core is a native crash. The surface callback is still removed.
        if (!released && surfaceAttached) {
            runCatching { MPVLib.detachSurface() }
        }
        surfaceAttached = false
        surfaceHolder?.let { cb ->
            surfaceView?.holder?.removeCallback(cb)
        }
        surfaceHolder = null
        surfaceView = null
    }

    // ------------------------------------------------------------------
    // Lifecycle
    // ------------------------------------------------------------------

    fun release() {
        if (released) return
        // Detach the surface BEFORE flipping `released`: detachViews()
        // skips the native detach once released is true, which would leave
        // MPV holding a surface that is about to be destroyed.
        detachViews()
        released = true
        pendingLoad = null
        // Stop playback and unregister BEFORE the core can be destroyed:
        // destroying while a file is still loading/playing (or while this
        // observer is still registered) is a native crash — this is the
        // PiP -> fullscreen transition crash.
        runCatching { MPVLib.command("stop") }
        runCatching { MPVLib.removeObserver(this) }
        val closingFd = ownedFd
        ownedFd = null
        if (closingFd != null) runCatching { closingFd.close() }
        // MPVLib is a process-wide singleton core: only destroy it when the
        // last live wrapper is released, otherwise other players (PiP,
        // trailer, main screen) would lose their engine.
        releaseCoreIfLast()
        onEvent = null
    }

    /**
     * True while this wrapper's core is still alive. After [release] the
     * singleton core may be destroyed (when this was the last wrapper), so
     * callers must not touch MPVLib through a released wrapper — doing so
     * is a native use-after-free crash.
     */
    val isReleased: Boolean
        get() = released

    // ------------------------------------------------------------------
    // MPVLib.EventObserver
    // ------------------------------------------------------------------

    override fun event(eventId: Int, data: `is`.xyz.mpv.MPVNode) {
        // mpv_event_id (client.h): 0=NONE, 1=SHUTDOWN, 2=LOG_MESSAGE,
        // 3=GET_PROPERTY_REPLY, 4=SET_PROPERTY_REPLY, 5=COMMAND_REPLY,
        // 6=START_FILE, 7=END_FILE, 8=FILE_LOADED, 9=TRACKS_CHANGED,
        // 10=TRACK_SWITCHED, 11=IDLE, 12=PAUSE, 13=UNPAUSE,
        // 14=SCRIPT_INPUT_DRAIN, 15=CLIENT_MESSAGE, 16=VIDEO_RECONFIG,
        // 17=AUDIO_RECONFIG, 18=SEEK, 19=PLAYBACK_RESTART,
        // 20=PROPERTY_CHANGE, 21=QUEUE_OVERFLOW, 22=HOOK.
        // (Previous mapping used 2/8/11/21 as Opening/Playing/Paused —
        // all wrong: 2 is LOG_MESSAGE, 11 is IDLE, 21 is QUEUE_OVERFLOW,
        // so "Playing" fired on IDLE and real playback never registered.)
        val mapped = when (eventId) {
            6 -> {
                playbackStarted = false
                MpvEvent("Opening")
            }
            8 -> {
                playbackStarted = true
                lastVideoEq = null
                MpvEvent("Playing")
            }
            13, 19 -> MpvEvent("Playing")
            12 -> MpvEvent("Paused")
            7 -> {
                // END_FILE fires for normal end AND for load failure.
                // If the file never loaded, surface it as an error so the
                // screen shows the real reason instead of black forever.
                val wasStarted = playbackStarted
                playbackStarted = false
                if (wasStarted) {
                    MpvEvent("EndReached")
                } else {
                    MpvEvent("Error", "MPV could not open this stream (dead link, blocked, or unsupported format)")
                }
            }
            else -> null
        } ?: return
        dispatch(mapped)
    }

    override fun eventProperty(property: String) = Unit

    override fun eventProperty(property: String, value: `is`.xyz.mpv.MPVNode) {
        when (property) {
            "time-pos" -> dispatch(MpvEvent("PositionChanged", currentPositionMs))
            "duration" -> dispatch(MpvEvent("DurationChanged", durationMs))
            "pause" -> dispatch(MpvEvent(if (isPlaying) "Playing" else "Paused"))
            "demuxer-cache-duration" -> {
                val seconds = runCatching { MPVLib.getPropertyDouble(property) ?: 0.0 }.getOrDefault(0.0)
                dispatch(MpvEvent("Buffering", seconds.toFloat()))
            }
            "error" -> {
                val error = runCatching { MPVLib.getPropertyString(property) }.getOrNull()
                if (!error.isNullOrBlank()) dispatch(MpvEvent("Error", error))
            }
        }
    }

    override fun eventProperty(property: String, value: Long) {
        // time-pos/duration are DOUBLE format (observed as 5), so the Long
        // overload never fires for them; keep for safety if format changes.
        when (property) {
            "time-pos" -> dispatch(MpvEvent("PositionChanged", value))
            "duration" -> dispatch(MpvEvent("DurationChanged", value))
        }
    }

    override fun eventProperty(property: String, value: Boolean) {
        if (property == "pause") {
            dispatch(MpvEvent(if (value) "Paused" else "Playing"))
        }
    }

    override fun eventProperty(property: String, value: Double) {
        when (property) {
            "time-pos" -> dispatch(MpvEvent("PositionChanged", (value * 1000).toLong()))
            "duration" -> dispatch(MpvEvent("DurationChanged", (value * 1000).toLong()))
            "demuxer-cache-duration" -> dispatch(
                // Seconds of buffered media ahead; the screen shows the
                // spinner only while the cache is nearly empty and no
                // frame has rendered yet.
                MpvEvent("Buffering", value.toFloat())
            )
        }
    }

    override fun eventProperty(property: String, value: String) {
        if (property == "error") {
            dispatch(MpvEvent("Error", value))
        }
    }

    private fun dispatch(event: MpvEvent) {
        if (released) return
        val callback = onEvent ?: return
        // MPV events arrive on MPV's thread — hop to main for Compose state.
        // Re-check released inside the post: the wrapper may be released
        // (and the core destroyed) between posting and running.
        android.os.Handler(android.os.Looper.getMainLooper()).post {
            if (released) return@post
            runCatching { callback(event) }
        }
    }

    companion object {
        @Volatile
        private var initialized = false

        /** Number of live wrappers sharing the singleton MPVLib core. */
        @Volatile
        private var liveCount = 0

        /**
         * Create a new MPV player. [options] are MPV command-line style
         * options like "--hwdec=mediacodec-copy" (leading "--" optional).
         * Returns null if native init fails.
         */
        fun create(context: Context, options: List<String> = emptyList()): MpvPlayerWrapper? {
            // Catch Throwable, not just Exception: a missing/mismatched native
            // library throws UnsatisfiedLinkError (an Error) when MPVLib's
            // static initializer runs System.loadLibrary — that must degrade
            // to "player unavailable", never crash the app on Play.
            return try {
                val appCtx = context.applicationContext
                synchronized(this) {
                    if (!initialized) {
                        MPVLib.create(appCtx)
                        applyDefaultOptions()
                        options.forEach { raw ->
                            val opt = raw.trim().removePrefix("--")
                            val eq = opt.indexOf('=')
                            if (eq > 0) {
                                val name = opt.substring(0, eq)
                                val value = opt.substring(eq + 1)
                                runCatching { MPVLib.setOptionString(name, value) }
                            } else if (opt.isNotBlank()) {
                                runCatching { MPVLib.setOptionString(opt, "yes") }
                            }
                        }
                        MPVLib.init()
                        initialized = true
                    } else {
                        // Reusing singleton core: push mutable properties (e.g. hwdec, network-caching)
                        // so switching HW -> SW or format parameters takes effect immediately.
                        options.forEach { raw ->
                            val opt = raw.trim().removePrefix("--")
                            val eq = opt.indexOf('=')
                            if (eq > 0) {
                                val name = opt.substring(0, eq)
                                val value = opt.substring(eq + 1)
                                if (name !in setOf("ao", "vo", "gpu-context")) {
                                    runCatching { MPVLib.setPropertyString(name, value) }
                                }
                            }
                        }
                    }
                    liveCount++
                }
                val wrapper = MpvPlayerWrapper(appCtx)
                MPVLib.addObserver(wrapper)
                observePlaybackProperties()
                wrapper
            } catch (e: Throwable) {
                android.util.Log.e("MPV", "MPVLib init failed: ${e.javaClass.simpleName}: ${e.message}")
                null
            }
        }

        private fun applyDefaultOptions() {
            // Automatic HW decode via MediaCodec with built-in FFmpeg SW fallback across all containers/codecs.
            runCatching { MPVLib.setOptionString("hwdec", "mediacodec-copy") }
            runCatching { MPVLib.setOptionString("hwdec-codecs", "all") }
            runCatching { MPVLib.setOptionString("vd-lavc-threads", "4") }
            runCatching { MPVLib.setOptionString("ad-lavc-downmix", "yes") }
            runCatching { MPVLib.setOptionString("audio-channels", "stereo") }
            runCatching { MPVLib.setOptionString("vo", "gpu") }
            runCatching { MPVLib.setOptionString("gpu-context", "android") }
            runCatching { MPVLib.setOptionString("ao", "audiotrack") }
            runCatching { MPVLib.setOptionString("network-caching", "2500") }
            runCatching { MPVLib.setOptionString("http-reconnect", "1") }
            runCatching { MPVLib.setOptionString("demuxer-max-bytes", "150MiB") }
            runCatching { MPVLib.setOptionString("demuxer-max-back-bytes", "50MiB") }
            runCatching { MPVLib.setOptionString("demuxer-lavf-probesize", "10000000") }
            runCatching { MPVLib.setOptionString("demuxer-lavf-analyzeduration", "10") }
            runCatching { MPVLib.setOptionString("cache", "yes") }
            runCatching { MPVLib.setOptionString("cache-secs", "120") }
            runCatching { MPVLib.setOptionString("tls-verify", "no") }
            runCatching { MPVLib.setOptionString("sub-auto", "fuzzy") }
            runCatching { MPVLib.setOptionString("keep-open", "yes") }
        }

        /**
         * Decrement the live-wrapper count; destroy the singleton core only
         * when the last wrapper is released, and reset [initialized] so the
         * next [create] re-initializes a fresh core.
         */
        private fun releaseCoreIfLast() {
            synchronized(this) {
                if (liveCount > 0) liveCount--
                if (liveCount == 0 && initialized) {
                    runCatching { MPVLib.destroy() }
                    initialized = false
                }
            }
        }

        private fun observePlaybackProperties() {
            // mpv_format (client.h): 0=NONE, 1=STRING, 2=OSD_STRING,
            // 3=FLAG, 4=INT64, 5=DOUBLE, 6=NODE, 7=NODE_ARRAY,
            // 8=NODE_MAP, 9=BYTE_ARRAY.
            // time-pos/duration/demuxer-cache-duration are DOUBLE (5),
            // pause is FLAG (3). The previous values (3/1) observed
            // time-pos as FLAG and pause as STRING, so position/duration/
            // buffering property events never fired with usable values.
            runCatching { MPVLib.observeProperty("time-pos", 5) }
            runCatching { MPVLib.observeProperty("duration", 5) }
            runCatching { MPVLib.observeProperty("pause", 3) }
            runCatching { MPVLib.observeProperty("demuxer-cache-duration", 5) }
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
        FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", file)
            .toString()
    } catch (e: Exception) {
        Uri.fromFile(file).toString()
    }
}
