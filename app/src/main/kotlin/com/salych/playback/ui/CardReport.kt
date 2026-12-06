package com.salych.playback.ui

import android.content.Context
import android.content.Intent
import android.hardware.usb.UsbConstants
import android.hardware.usb.UsbManager
import android.media.AudioDeviceInfo
import android.media.AudioFormat
import android.media.AudioManager
import android.os.Build
import androidx.core.content.FileProvider
import com.salych.playback.audio.UsbAudio
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** Отчёт о звуковой карте: всё, что нужно, чтобы разобраться с картой без неё самой. */
object CardReport {

    fun build(m: AppModel, ctx: Context, notes: String): String {
        val sb = StringBuilder()
        fun line(s: String = "") = sb.append(s).append('\n')
        val now = SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US).format(Date())
        line("ОТЧЁТ PLAYBACK LIVE О ЗВУКОВОЙ КАРТЕ — $now")
        val ver = try { ctx.packageManager.getPackageInfo(ctx.packageName, 0).versionName } catch (_: Exception) { "?" }
        line("Приложение: $ver")
        line("Телефон: ${Build.MANUFACTURER} ${Build.MODEL}, Android ${Build.VERSION.RELEASE} (SDK ${Build.VERSION.SDK_INT})" +
            if (Build.VERSION.SDK_INT >= 31) ", чип ${Build.SOC_MANUFACTURER} ${Build.SOC_MODEL}" else "")
        line()
        line("== ЗАМЕТКИ ==")
        line(notes.ifBlank { "(нет)" })
        line()
        val s = m.settings
        val mode = listOf("Индексный", "Quad", "Quad DSP", "Прямой USB").getOrElse(s.channelMode) { "?" }
        line("== НАСТРОЙКИ ==")
        line("Выход: ${s.deviceKey.ifBlank { "авто" }}; режим каналов: $mode; буфер ${s.bufferBlocks * 10} мс")
        line()
        val st = m.status
        line("== ОТКРЫТЫЙ ВЫВОД ==")
        line("${st.name}: ok=${st.ok}, ${st.channels} кан., ${st.sampleRate} Гц, буфер ${st.bufferMs} мс" + (st.error?.let { ", ошибка: $it" } ?: ""))
        if (st.diag.isNotBlank()) line(st.diag)
        line()
        val g = m.glitches
        line("== СБОИ (с ${SimpleDateFormat("HH:mm:ss", Locale.US).format(Date(g.since))}, ${fmtTime((System.currentTimeMillis() - g.since) / 1000.0)}) ==")
        line("Пропуски звука: ${g.underruns}; ошибки USB: ${g.usbErrors}; медленные блоки: ${g.slow}")
        m.glitchLog.forEach { line("  $it") }
        line()
        line("== ВЫХОДЫ ANDROID ==")
        val am = ctx.getSystemService(AudioManager::class.java)
        am.getDevices(AudioManager.GET_DEVICES_OUTPUTS).forEach { d ->
            line("- ${d.productName} (тип ${typeName(d.type)}, id ${d.id})")
            line("  каналы ${d.channelCounts.joinToString()}; индексные маски ${d.channelIndexMasks.joinToString { Integer.toBinaryString(it) }}; " +
                "маски ${d.channelMasks.joinToString { "0x" + Integer.toHexString(it) }}")
            line("  частоты ${d.sampleRates.joinToString()}; форматы ${d.encodings.joinToString { encName(it) }}")
        }
        line()
        line("== USB-УСТРОЙСТВА ==")
        val um = ctx.getSystemService(UsbManager::class.java)
        um.deviceList.values.forEach { d ->
            line("- ${d.manufacturerName ?: ""} ${d.productName ?: d.deviceName}: VID 0x%04x PID 0x%04x, класс %d/%d/%d, разрешение: %s".format(
                d.vendorId, d.productId, d.deviceClass, d.deviceSubclass, d.deviceProtocol, um.hasPermission(d)))
            for (i in 0 until d.interfaceCount) {
                val itf = d.getInterface(i)
                line("  интерфейс ${itf.id} alt ${itf.alternateSetting}: класс ${itf.interfaceClass}/${itf.interfaceSubclass}/${itf.interfaceProtocol}")
                for (e in 0 until itf.endpointCount) {
                    val ep = itf.getEndpoint(e)
                    val type = when (ep.type) {
                        UsbConstants.USB_ENDPOINT_XFER_ISOC -> "isoc"; UsbConstants.USB_ENDPOINT_XFER_INT -> "int"
                        UsbConstants.USB_ENDPOINT_XFER_BULK -> "bulk"; else -> "ctrl"
                    }
                    line("    EP 0x%02x %s %s, attr 0x%02x, пакет %d, интервал %d".format(ep.address, type,
                        if (ep.direction == UsbConstants.USB_DIR_IN) "IN" else "OUT", ep.attributes, ep.maxPacketSize, ep.interval))
                }
            }
            // Сырые дескрипторы: по ним видно всё (форматы, частоты, тактирование), даже без карты на руках.
            val raw = if (UsbAudio.lastRaw.isNotBlank() && UsbAudio.active?.device?.deviceName == d.deviceName) UsbAudio.lastRaw
                else if (um.hasPermission(d)) try {
                    um.openDevice(d)?.let { c -> val r = c.rawDescriptors; c.close(); r?.joinToString(" ") { "%02x".format(it.toInt() and 0xff) } }
                } catch (_: Exception) { null } else null
            if (raw != null) line("  дескрипторы: $raw")
        }
        if (um.deviceList.isEmpty()) line("(нет)")
        line()
        line("== ПРЯМОЙ USB ==")
        val a = UsbAudio.active
        if (a != null) {
            line(a.describe())
            val u = UsbAudio.stats()
            line("поток: недоборы ${u[0]}, ошибки ${u[1]}, работает ${u[2]}, отправлено ${u.getOrElse(3) { 0 } / 1000} с")
            line("громкость карты: ${UsbAudio.mixerLog}")
        } else line("не используется")
        return sb.toString()
    }

    /** Сохранить отчёт в файл и открыть «Поделиться» (Telegram, почта и т. п.). */
    fun share(ctx: Context, text: String) {
        val dir = File(ctx.cacheDir, "reports").apply { mkdirs() }
        dir.listFiles()?.forEach { it.delete() }
        val name = "card-report-" + SimpleDateFormat("yyyyMMdd-HHmm", Locale.US).format(Date()) + ".txt"
        val f = File(dir, name)
        f.writeText(text)
        val uri = FileProvider.getUriForFile(ctx, ctx.packageName + ".reports", f)
        val send = Intent(Intent.ACTION_SEND).apply {
            type = "text/plain"
            putExtra(Intent.EXTRA_STREAM, uri)
            putExtra(Intent.EXTRA_SUBJECT, "Playback Live: отчёт о карте")
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        ctx.startActivity(Intent.createChooser(send, "Отправить отчёт").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    }

    private fun typeName(t: Int) = when (t) {
        AudioDeviceInfo.TYPE_BUILTIN_SPEAKER -> "динамик"; AudioDeviceInfo.TYPE_WIRED_HEADPHONES -> "наушники"
        AudioDeviceInfo.TYPE_WIRED_HEADSET -> "гарнитура"; AudioDeviceInfo.TYPE_USB_DEVICE -> "USB"
        AudioDeviceInfo.TYPE_USB_HEADSET -> "USB-гарнитура"; AudioDeviceInfo.TYPE_BLUETOOTH_A2DP -> "Bluetooth"
        AudioDeviceInfo.TYPE_HDMI -> "HDMI"; else -> t.toString()
    }

    private fun encName(e: Int) = when (e) {
        AudioFormat.ENCODING_PCM_16BIT -> "16"; AudioFormat.ENCODING_PCM_24BIT_PACKED -> "24"
        AudioFormat.ENCODING_PCM_32BIT -> "32"; AudioFormat.ENCODING_PCM_FLOAT -> "float"; else -> e.toString()
    }
}
