package rocks.aston.hongguotv

import android.content.Context
import android.os.Handler
import android.os.Looper
import android.view.Surface

/** JNI ABI facade. Native calls and observer callbacks belong to the main thread. */
class MPVLib private constructor() {
    interface EventObserver {
        fun eventProperty(name: String, value: Boolean)
        fun event(value: Int)
        fun outputMessage(component: Int, level: Int)
        fun diagnosticMessage(code: Int)
        fun startFile(playlistEntryId: Long)
        fun endFile(reason: Int, error: Int, playlistEntryId: Long)
        fun commandReply(requestId: Long, error: Int)
        fun eventsDrained()
        fun error()
    }
    object MpvEvent {
        const val MPV_EVENT_LOG_MESSAGE = 2
        const val MPV_EVENT_COMMAND_REPLY = 5
        const val MPV_EVENT_START_FILE = 6
        const val MPV_EVENT_END_FILE = 7
        const val MPV_EVENT_FILE_LOADED = 8
        const val MPV_EVENT_PLAYBACK_RESTART = 21
        const val MPV_EVENT_PROPERTY_CHANGE = 22
    }
    object MpvFormat { const val MPV_FORMAT_FLAG = 3 }

    private val handler = Handler(Looper.getMainLooper())
    private val observers = mutableListOf<EventObserver>()
    private val properties = mutableListOf<String>()
    private var pointer: Long
    private var initialized = false
    init { checkMain(); pointer = nativeCreate(); check(pointer != 0L) { "Cannot create MPV" } }

    private fun handle(): Long { checkMain(); check(pointer != 0L) { "MPV released" }; return pointer }
    fun init() { nativeInit(handle()); initialized = true; handler.post(poll) }
    fun addObserver(observer: EventObserver) { handle(); observers.add(observer) }
    fun observeProperty(name: String, format: Int) {
        require(format == MpvFormat.MPV_FORMAT_FLAG) { "Only flag properties are observed" }
        nativeObserve(handle(), properties.size + 1, name); properties.add(name)
    }
    fun setOptionString(name: String, value: String): Int = nativeOption(handle(), name, value)
    fun setPropertyBoolean(name: String, value: Boolean) = nativeSet(handle(), name, if (value) "yes" else "no")
    fun setPropertyDouble(name: String, value: Double) = nativeSet(handle(), name, value.toString())
    fun setPropertyString(name: String, value: String) = nativeSet(handle(), name, value)
    fun getPropertyDouble(name: String): Double? = nativeDouble(handle(), name)
    fun getPropertyInt(name: String): Int? = getPropertyDouble(name)?.toInt()
    fun getPropertyBoolean(name: String): Boolean? = nativeFlag(handle(), name)
    fun getPropertyString(name: String): String? = nativeString(handle(), name)
    fun getMediaCodecLayout(): LongArray? = nativeMediaCodecLayout(handle())
    fun getMediaCodecDecoderName(): String? = nativeMediaCodecDecoderName(handle())
    fun requestMediaCodecSample() = nativeRequestMediaCodecSample(handle())
    fun command(args: Array<String>) = nativeCommand(handle(), args)
    fun commandAsync(args: Array<String>, requestId: Long) = nativeCommandAsync(handle(), requestId, args)
    fun attachSurface(surface: Surface) = nativeSurface(handle(), surface)
    fun detachSurface() = nativeSurface(handle(), null)
    fun destroy() {
        if (pointer == 0L) return
        val old = handle(); pointer = 0; initialized = false
        handler.removeCallbacks(poll); observers.clear(); properties.clear()
        nativeDestroy(old)
    }

    private val poll = object : Runnable {
        override fun run() {
            if (pointer == 0L || !initialized) return
            var queueEmpty = false
            try {
                // Bounded non-blocking polling shares source/Surface ownership with UI.
                for (count in 0 until 32) {
                    if (pointer == 0L) break
                    val event = nativePoll(pointer)
                    if (event == null) { queueEmpty = true; break }
                    val kind = event[0].toInt()
                    for (observer in observers.toList()) {
                        if (pointer == 0L) break
                        when (kind) {
                            MpvEvent.MPV_EVENT_PROPERTY_CHANGE -> {
                                val index = event[1].toInt() - 1
                                if (index in properties.indices && event[2] >= 0) observer.eventProperty(properties[index], event[2] != 0L)
                            }
                            MpvEvent.MPV_EVENT_LOG_MESSAGE -> {
                                if (event[3] > 0) observer.outputMessage(event[3].toInt(), event[2].toInt())
                                if (event[4] in 1L..13L) observer.diagnosticMessage(event[4].toInt())
                            }
                            MpvEvent.MPV_EVENT_START_FILE -> observer.startFile(event[4])
                            MpvEvent.MPV_EVENT_END_FILE -> observer.endFile(event[2].toInt(), event[3].toInt(), event[4])
                            MpvEvent.MPV_EVENT_COMMAND_REPLY -> observer.commandReply(event[1], event[2].toInt())
                            else -> observer.event(kind)
                        }
                    }
                }
                if (queueEmpty) observers.toList().forEach { it.eventsDrained() }
            } catch (_: RuntimeException) {
                initialized = false
                observers.toList().forEach { it.error() }
            } finally {
                if (pointer != 0L && initialized) handler.postDelayed(this, 50)
            }
        }
    }

    companion object {
        init { System.loadLibrary("mpv"); System.loadLibrary("hongguompv") }
        private fun checkMain() = check(Looper.myLooper() == Looper.getMainLooper()) { "MPV requires UI thread" }
        @JvmStatic fun create(@Suppress("UNUSED_PARAMETER") context: Context): MPVLib = MPVLib()
        @JvmStatic fun decoderReuseSupported(): Boolean = try { nativeDecoderReuseSupported() } catch (_: LinkageError) { false }
        // @JvmStatic keeps the exact Java_rocks_aston_hongguotv_MPVLib_* ABI.
        @JvmStatic private external fun nativeDecoderReuseSupported(): Boolean
        @JvmStatic private external fun nativeCreate(): Long
        @JvmStatic private external fun nativeInit(pointer: Long)
        @JvmStatic private external fun nativeDestroy(pointer: Long)
        @JvmStatic private external fun nativePoll(pointer: Long): LongArray?
        @JvmStatic private external fun nativeObserve(pointer: Long, id: Int, name: String)
        @JvmStatic private external fun nativeOption(pointer: Long, name: String, value: String): Int
        @JvmStatic private external fun nativeSet(pointer: Long, name: String, value: String)
        @JvmStatic private external fun nativeDouble(pointer: Long, name: String): Double?
        @JvmStatic private external fun nativeFlag(pointer: Long, name: String): Boolean?
        @JvmStatic private external fun nativeString(pointer: Long, name: String): String?
        @JvmStatic private external fun nativeMediaCodecLayout(pointer: Long): LongArray?
        @JvmStatic private external fun nativeMediaCodecDecoderName(pointer: Long): String?
        @JvmStatic private external fun nativeRequestMediaCodecSample(pointer: Long)
        @JvmStatic private external fun nativeCommand(pointer: Long, args: Array<String>)
        @JvmStatic private external fun nativeCommandAsync(pointer: Long, requestId: Long, args: Array<String>)
        @JvmStatic private external fun nativeSurface(pointer: Long, surface: Surface?)
    }
}
