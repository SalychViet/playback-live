package com.salych.playback.audio

import android.content.Context
import android.net.wifi.WifiManager

/**
 * Ableton Link. Участники ищутся через multicast в Wi-Fi; многие телефоны его отбрасывают,
 * поэтому пока Link включён, держим MulticastLock.
 */
object LinkBridge {
    init { System.loadLibrary("linkbridge") }

    const val QUANTUM = 4.0

    @Volatile var enabled = false
        private set
    private var lock: WifiManager.MulticastLock? = null

    fun setEnabled(context: Context, on: Boolean) {
        enabled = on
        if (on) acquire(context) else release()
        nativeSetEnabled(on)
    }

    fun peers(): Int = if (enabled) nativePeers() else 0
    fun tempo(): Double = nativeTempo()
    fun setTempo(bpm: Double) { if (enabled && bpm in 20.0..999.0) nativeSetTempo(bpm) }
    fun setPlaying(p: Boolean) { if (enabled) nativeSetPlaying(p) }
    fun setStartStopSync(on: Boolean) = nativeSetStartStopSync(on)

    /** Для аудиопотока. */
    fun beatAt(latencyUs: Long): Double = nativeBeatAt(latencyUs, QUANTUM)
    fun audioTempo(): Double = nativeAudioTempo()

    private fun acquire(context: Context) {
        if (lock?.isHeld == true) return
        val wifi = context.applicationContext.getSystemService(Context.WIFI_SERVICE) as? WifiManager ?: return
        lock = wifi.createMulticastLock("playback-link").apply { setReferenceCounted(false); acquire() }
    }

    private fun release() {
        lock?.let { if (it.isHeld) it.release() }
        lock = null
    }

    private external fun nativeSetEnabled(on: Boolean)
    private external fun nativeSetStartStopSync(on: Boolean)
    private external fun nativePeers(): Int
    private external fun nativeTempo(): Double
    private external fun nativeSetTempo(bpm: Double)
    private external fun nativeSetPlaying(playing: Boolean)
    private external fun nativeBeatAt(latencyUs: Long, quantum: Double): Double
    private external fun nativeAudioTempo(): Double
    private external fun nativeIsPlaying(): Boolean
}
