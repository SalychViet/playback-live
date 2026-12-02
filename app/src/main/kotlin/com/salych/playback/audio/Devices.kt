package com.salych.playback.audio

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.media.AudioDeviceInfo
import android.media.AudioManager
import android.os.IBinder
import com.salych.playback.MainActivity

data class OutDevice(
    val key: String,
    val label: String,
    val info: AudioDeviceInfo?,
    val channels: Int,
    val rate: Int,
    val usb: Boolean,
)

object Devices {
    private val usbTypes = setOf(AudioDeviceInfo.TYPE_USB_DEVICE, AudioDeviceInfo.TYPE_USB_HEADSET, AudioDeviceInfo.TYPE_USB_ACCESSORY)

    private fun typeName(t: Int) = when (t) {
        AudioDeviceInfo.TYPE_USB_DEVICE, AudioDeviceInfo.TYPE_USB_HEADSET, AudioDeviceInfo.TYPE_USB_ACCESSORY -> "USB"
        AudioDeviceInfo.TYPE_BUILTIN_SPEAKER -> "Динамик"
        AudioDeviceInfo.TYPE_WIRED_HEADPHONES, AudioDeviceInfo.TYPE_WIRED_HEADSET -> "Наушники"
        AudioDeviceInfo.TYPE_BLUETOOTH_A2DP -> "Bluetooth"
        else -> null
    }

    fun list(context: Context): List<OutDevice> {
        val am = context.getSystemService(Context.AUDIO_SERVICE) as AudioManager
        val out = mutableListOf(OutDevice("", "Авто (USB, если подключена)", null, 2, 48000, false))
        for (d in am.getDevices(AudioManager.GET_DEVICES_OUTPUTS)) {
            val tn = typeName(d.type) ?: continue
            val counts = d.channelCounts.toList() + d.channelIndexMasks.map { Integer.bitCount(it) }
            val ch = (counts.maxOrNull() ?: 2).coerceIn(2, 16)
            val rates = d.sampleRates
            val rate = when {
                rates.isEmpty() || 48000 in rates -> 48000
                44100 in rates -> 44100
                else -> rates.max()
            }
            val usb = d.type in usbTypes
            val chLabel = if (usb) " · $ch вых." else ""
            out += OutDevice("${d.type}:${d.productName}", "$tn: ${d.productName}$chLabel", d, if (usb) ch else 2, rate, usb)
        }
        return out.distinctBy { it.key }
    }

    /** Что открыть для ключа из настроек. Авто = первая USB-карта, иначе телефон. */
    fun resolve(context: Context, key: String): OutDevice {
        val all = list(context)
        if (key.isNotEmpty()) all.firstOrNull { it.key == key }?.let { return it }
        return all.firstOrNull { it.usb } ?: all.first()
    }
}

/** Держит процесс живым, пока приложение открыто: звук не прервётся при выключенном экране. */
class PlaybackService : Service() {
    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val nm = getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(NotificationChannel("play", "Playback", NotificationManager.IMPORTANCE_LOW))
        val pi = PendingIntent.getActivity(this, 0, Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE)
        val n = Notification.Builder(this, "play")
            .setSmallIcon(android.R.drawable.ic_media_play)
            .setContentTitle("Playback Live")
            .setContentText("Звук работает в фоне")
            .setContentIntent(pi)
            .setOngoing(true)
            .build()
        try {
            startForeground(1, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK)
        } catch (_: Exception) {
        }
        return START_STICKY
    }

    companion object {
        fun start(context: Context) {
            try { context.startForegroundService(Intent(context, PlaybackService::class.java)) } catch (_: Exception) {}
        }

        fun stop(context: Context) {
            context.stopService(Intent(context, PlaybackService::class.java))
        }
    }
}
