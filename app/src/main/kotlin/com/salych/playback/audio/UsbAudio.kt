package com.salych.playback.audio

import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.hardware.usb.UsbConstants
import android.hardware.usb.UsbDevice
import android.hardware.usb.UsbDeviceConnection
import android.hardware.usb.UsbInterface
import android.hardware.usb.UsbManager
import android.os.Build

/**
 * Прямой вывод в USB-звуковую карту (USB Audio Class 1/2) — минуя звуковую систему Android.
 * Нужен, когда драйвер телефона портит многоканальный звук (у Poco/Qualcomm выходы 3-4 Traktor пропадали).
 */
object UsbAudio {
    init { System.loadLibrary("linkbridge") }

    private const val ACTION_PERMISSION = "com.salych.playback.USB_PERMISSION"

    /** Что удалось узнать о карте из дескрипторов. */
    data class Format(
        val device: UsbDevice,
        val iface: UsbInterface,
        val endpoint: Int,
        val maxPacket: Int,
        val intervalUs: Int,
        val channels: Int,
        val subslot: Int,
        val bits: Int,
        val rates: List<Int>,
        val uac2: Boolean,
        val clockId: Int,
        val controlIface: Int,
    ) {
        val name: String get() = device.productName ?: "USB"
        fun describe() = "$name: ${if (uac2) "UAC2" else "UAC1"}, $channels кан., $bits бит (по $subslot байт), " +
            "частоты ${rates.joinToString().ifEmpty { "?" }}, эндпоинт 0x${Integer.toHexString(endpoint)}, пакет $maxPacket, ${intervalUs} мкс"
    }

    @Volatile var lastRaw = ""
    private var controlClaimed: UsbInterface? = null
    private var connection: UsbDeviceConnection? = null
    private var claimed: UsbInterface? = null
    @Volatile var active: Format? = null
        private set
    @Volatile var activeRate = 48000
        private set

    /** USB-карты с изохронным OUT-эндпоинтом. */
    fun findDevices(context: Context): List<UsbDevice> {
        val um = context.getSystemService(UsbManager::class.java) ?: return emptyList()
        return um.deviceList.values.filter { d ->
            (0 until d.interfaceCount).any { i ->
                val itf = d.getInterface(i)
                itf.interfaceClass == UsbConstants.USB_CLASS_AUDIO && itf.interfaceSubclass == 2 &&
                    (0 until itf.endpointCount).any { e ->
                        val ep = itf.getEndpoint(e)
                        ep.type == UsbConstants.USB_ENDPOINT_XFER_ISOC && ep.direction == UsbConstants.USB_DIR_OUT
                    }
            }
        }
    }

    fun hasPermission(context: Context, d: UsbDevice) =
        context.getSystemService(UsbManager::class.java).hasPermission(d)

    /** Спросить у пользователя доступ к карте; [onResult] — в главном потоке. */
    fun requestPermission(context: Context, d: UsbDevice, onResult: (Boolean) -> Unit) {
        val um = context.getSystemService(UsbManager::class.java)
        if (um.hasPermission(d)) { onResult(true); return }
        val app = context.applicationContext
        val receiver = object : BroadcastReceiver() {
            override fun onReceive(c: Context, i: Intent) {
                if (i.action != ACTION_PERMISSION) return
                try { app.unregisterReceiver(this) } catch (_: Exception) {}
                onResult(i.getBooleanExtra(UsbManager.EXTRA_PERMISSION_GRANTED, false) || um.hasPermission(d))
            }
        }
        val filter = IntentFilter(ACTION_PERMISSION)
        if (Build.VERSION.SDK_INT >= 33) app.registerReceiver(receiver, filter, Context.RECEIVER_NOT_EXPORTED)
        else app.registerReceiver(receiver, filter)
        val intent = Intent(ACTION_PERMISSION).setPackage(app.packageName)
        val pi = PendingIntent.getBroadcast(app, 0, intent, PendingIntent.FLAG_MUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        um.requestPermission(d, pi)
    }

    /**
     * Открыть карту и начать поток. [rate] — желаемая частота (48000/44100).
     * [ringFrames] — размер буфера в кадрах. Бросает исключение с понятным текстом.
     */
    fun open(context: Context, d: UsbDevice, rate: Int, ringFrames: Int): Format {
        close()
        val um = context.getSystemService(UsbManager::class.java)
        val conn = um.openDevice(d) ?: throw IllegalStateException("Нет доступа к ${d.productName}")
        try {
            val raw = conn.rawDescriptors ?: ByteArray(0)
            lastRaw = raw.joinToString(" ") { "%02x".format(it.toInt() and 0xff) }
            val fmt = parse(d, raw)
                ?: throw IllegalStateException("Не нашёл выход звука в дескрипторах карты")
            // Отбираем интерфейс у драйвера Android (force = true): ALSA-карта на время пропадёт.
            if (!conn.claimInterface(fmt.iface, true)) throw IllegalStateException("Не удалось захватить интерфейс карты")
            claimed = fmt.iface
            (0 until d.interfaceCount).map { d.getInterface(it) }
                .firstOrNull { it.interfaceClass == UsbConstants.USB_CLASS_AUDIO && it.interfaceSubclass == 1 }
                ?.let { if (conn.claimInterface(it, true)) controlClaimed = it }
            unmute(conn, raw)
            val alt0 = (0 until d.interfaceCount).map { d.getInterface(it) }
                .firstOrNull { it.id == fmt.iface.id && it.alternateSetting == 0 }
            val r = if (fmt.rates.isEmpty() || rate in fmt.rates) rate else fmt.rates.max()
            connection = conn
            // До 3 попыток: выключить и снова включить режим вывода, если карта не принимает пакеты.
            var ok = false
            for (attempt in 0 until 3) {
                alt0?.let { conn.setInterface(it) }
                if (attempt > 0) Thread.sleep(150)
                if (!conn.setInterface(fmt.iface)) continue
                setRate(conn, fmt, r)
                if (!nativeStart(conn.fileDescriptor, fmt.endpoint, fmt.channels, fmt.subslot, r, fmt.maxPacket, fmt.intervalUs, ringFrames)) {
                    throw IllegalStateException("Поток USB уже запущен")
                }
                Thread.sleep(120)
                if (nativeStats()[2] == 1) { ok = true; break }
                nativeStop()
            }
            if (!ok) throw IllegalStateException("Карта не принимает звук — переподключите её")
            active = fmt
            activeRate = r
            return fmt
        } catch (e: Exception) {
            nativeStop()
            controlClaimed?.let { conn.releaseInterface(it) }
            controlClaimed = null
            claimed?.let { conn.releaseInterface(it) }
            claimed = null
            conn.close()
            connection = null
            throw e
        }
    }

    fun close() {
        nativeStop()
        val c = connection
        claimed?.let { c?.releaseInterface(it) }
        claimed = null
        controlClaimed?.let { c?.releaseInterface(it) }
        controlClaimed = null
        c?.close()
        connection = null
        active = null
    }

    /** Блокирующая запись; false — поток остановлен или карта отключена. */
    fun write(data: FloatArray, frames: Int): Boolean = nativeWrite(data, frames) >= 0

    /** [недоборы, ошибки, работает(1/0), мс отправлено] */
    fun stats(): IntArray = nativeStats()

    @Volatile var mixerLog = ""

    /** Текущие mute/громкость всех каналов блока громкости карты (для диагностики ручек). */
    fun readMixer(): String {
        val conn = connection ?: return "нет соединения"
        val ctl = controlClaimed?.id ?: 0
        val sb = StringBuilder()
        for (ch in 0..4) {
            val m = ByteArray(1); val v = ByteArray(2)
            val rm = conn.controlTransfer(0xA1, 0x81, (1 shl 8) or ch, (2 shl 8) or ctl, m, 1, 200)
            val rv = conn.controlTransfer(0xA1, 0x81, (2 shl 8) or ch, (2 shl 8) or ctl, v, 2, 200)
            val db = ((v[0].toInt() and 0xff) or (v[1].toInt() shl 8)).toShort() / 256f
            sb.append("ch$ch:${if (rm < 0) "?" else m[0]}/${if (rv < 0) "?" else db} ")
        }
        return sb.toString()
    }

    /**
     * Блок громкости в самой карте (UAC1 FEATURE_UNIT): снять mute и поставить 0 дБ на всех каналах.
     * Иначе выходы 3-4 могут быть приглушены внутри карты.
     */
    private fun unmute(conn: UsbDeviceConnection, raw: ByteArray) {
        val log = StringBuilder()
        fun u8(k: Int) = raw[k].toInt() and 0xff
        var i = 0
        var ctlIface = -1
        var curClass = -1; var curSub = -1
        while (i + 1 < raw.size) {
            val len = u8(i)
            if (len < 2 || i + len > raw.size) break
            when (u8(i + 1)) {
                0x04 -> { curClass = u8(i + 5); curSub = u8(i + 6); if (curClass == 1 && curSub == 1) ctlIface = u8(i + 2) }
                0x24 -> if (curClass == 1 && curSub == 1 && u8(i + 2) == 0x06 && len >= 7) {
                    val unit = u8(i + 3)
                    val size = u8(i + 5).coerceAtLeast(1)
                    val n = (len - 7) / size          // master + каналы
                    for (ch in 0 until n) {
                        val bits = u8(i + 6 + ch * size)
                        val idx = (unit shl 8) or ctlIface
                        if (bits and 0x01 != 0) {     // MUTE
                            val b = ByteArray(1)
                            conn.controlTransfer(0xA1, 0x81, (1 shl 8) or ch, idx, b, 1, 500)
                            val set = conn.controlTransfer(0x21, 0x01, (1 shl 8) or ch, idx, byteArrayOf(0), 1, 500)
                            log.append("u$unit ch$ch mute ${b[0]}→0 ($set); ")
                        }
                        if (bits and 0x02 != 0) {     // VOLUME
                            val b = ByteArray(2)
                            conn.controlTransfer(0xA1, 0x81, (2 shl 8) or ch, idx, b, 2, 500)
                            val max = ByteArray(2)
                            conn.controlTransfer(0xA1, 0x83, (2 shl 8) or ch, idx, max, 2, 500)
                            val cur = ((b[0].toInt() and 0xff) or (b[1].toInt() shl 8)).toShort() / 256f
                            val mx = ((max[0].toInt() and 0xff) or (max[1].toInt() shl 8)).toShort()
                            // Громкость не трогаем: каналы 3-4 — это ручка громкости наушников на карте.
                            log.append("vol ch$ch ${cur}дБ (макс ${mx / 256f}); ")
                        }
                    }
                }
            }
            i += len
        }
        mixerLog = log.toString()
    }

    private fun setRate(conn: UsbDeviceConnection, f: Format, rate: Int) {
        if (f.uac2) {
            // CUR SAM_FREQ на источнике тактирования: bmRequestType 0x21, bRequest 1, wValue 0x0100
            val data = byteArrayOf(rate.toByte(), (rate shr 8).toByte(), (rate shr 16).toByte(), (rate shr 24).toByte())
            conn.controlTransfer(0x21, 0x01, 0x0100, (f.clockId shl 8) or f.controlIface, data, 4, 1000)
        } else {
            // UAC1: SET_CUR SAMPLING_FREQ на эндпоинте: bmRequestType 0x22, bRequest 1, wValue 0x0100
            val data = byteArrayOf(rate.toByte(), (rate shr 8).toByte(), (rate shr 16).toByte())
            conn.controlTransfer(0x22, 0x01, 0x0100, f.endpoint, data, 3, 1000)
        }
    }

    /** Разбор конфигурационных дескрипторов: ищем AS-интерфейс с изохронным OUT и его формат. */
    private fun parse(d: UsbDevice, raw: ByteArray): Format? {
        var i = 0
        var curIface = -1
        var curAlt = -1
        var curClass = -1
        var curSub = -1
        var curProto = 0
        var controlIface = 0
        var clockId = 0
        var channels = 0
        var subslot = 0
        var bits = 0
        val rates = mutableListOf<Int>()
        var epAddr = -1
        var epMax = 0
        var epInterval = 1
        var found: Format? = null
        var highSpeed = false
        fun u8(k: Int) = raw[k].toInt() and 0xff
        fun u16(k: Int) = u8(k) or (u8(k + 1) shl 8)
        fun finish() {
            if (found == null && epAddr >= 0 && channels > 0 && subslot > 0 && curClass == 1 && curSub == 2) {
                val itf = (0 until d.interfaceCount).map { d.getInterface(it) }
                    .firstOrNull { it.id == curIface && it.alternateSetting == curAlt } ?: return
                // bcdUSB 2.0 ещё не значит high-speed: UAC1-карты (Traktor) работают на full-speed с пакетом раз в 1 мс.
                // Если пакет вмещает целую миллисекунду звука на 48 кГц — считаем 1 мс.
                val msFits = epMax / (channels * subslot) >= 48
                val hs = highSpeed && curProto == 0x20 && !(msFits && epInterval == 1 && epMax / (channels * subslot) < 96)
                val intervalUs = if (hs) 125 * (1 shl (epInterval - 1).coerceIn(0, 15))
                    else 1000 * (1 shl (epInterval - 1).coerceIn(0, 4))
                found = Format(d, itf, epAddr, epMax, intervalUs, channels, subslot, bits, rates.toList(), curProto == 0x20, clockId, controlIface)
            }
        }
        while (i + 1 < raw.size) {
            val len = u8(i)
            if (len < 2 || i + len > raw.size) break
            when (u8(i + 1)) {
                0x01 -> highSpeed = u16(i + 2) >= 0x0200   // DEVICE: bcdUSB
                0x04 -> {                                   // INTERFACE
                    finish()
                    curIface = u8(i + 2); curAlt = u8(i + 3); curClass = u8(i + 5); curSub = u8(i + 6); curProto = u8(i + 7)
                    if (curClass == 1 && curSub == 1) controlIface = curIface
                    channels = 0; subslot = 0; bits = 0; rates.clear(); epAddr = -1
                }
                0x24 -> {                                   // CS_INTERFACE
                    val sub = u8(i + 2)
                    if (curClass == 1 && curSub == 1 && sub == 0x0A && clockId == 0 && len >= 4) clockId = u8(i + 3) // UAC2 CLOCK_SOURCE
                    if (curClass == 1 && curSub == 2) {
                        if (curProto == 0x20) {
                            if (sub == 0x01 && len >= 11) channels = u8(i + 10)                       // AS_GENERAL (UAC2)
                            if (sub == 0x02 && len >= 6) { subslot = u8(i + 4); bits = u8(i + 5) }    // FORMAT_TYPE I (UAC2)
                        } else if (sub == 0x02 && len >= 8) {                                          // FORMAT_TYPE I (UAC1)
                            channels = u8(i + 4); subslot = u8(i + 5); bits = u8(i + 6)
                            val n = u8(i + 7)
                            if (n == 0 && len >= 14) {
                                rates += u8(i + 8) or (u8(i + 9) shl 8) or (u8(i + 10) shl 16)
                                rates += u8(i + 11) or (u8(i + 12) shl 8) or (u8(i + 13) shl 16)
                            } else for (k in 0 until n) {
                                val o = i + 8 + k * 3
                                if (o + 2 < i + len) rates += u8(o) or (u8(o + 1) shl 8) or (u8(o + 2) shl 16)
                            }
                        }
                    }
                }
                0x05 -> {                                   // ENDPOINT
                    val addr = u8(i + 2)
                    val attr = u8(i + 3)
                    if (curClass == 1 && curSub == 2 && (addr and 0x80) == 0 && (attr and 0x03) == 1) {
                        epAddr = addr
                        epMax = u16(i + 4) and 0x7ff
                        epInterval = u8(i + 6).coerceAtLeast(1)
                    }
                }
            }
            i += len
        }
        finish()
        return found
    }

    private external fun nativeStart(fd: Int, endpoint: Int, channels: Int, subslot: Int, rate: Int, maxPacket: Int, intervalUs: Int, ringFrames: Int): Boolean
    private external fun nativeStop()
    private external fun nativeWrite(data: FloatArray, frames: Int): Int
    private external fun nativeStats(): IntArray
}
