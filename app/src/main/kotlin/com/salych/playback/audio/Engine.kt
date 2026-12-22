package com.salych.playback.audio

import android.media.AudioAttributes
import android.media.AudioDeviceInfo
import android.media.AudioFormat
import android.media.AudioTrack
import android.os.Process
import com.salych.playback.data.MAX_TRACKS
import java.io.File
import java.io.RandomAccessFile
import java.nio.ByteOrder
import java.nio.ShortBuffer
import java.nio.channels.FileChannel
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.ConcurrentLinkedQueue
import kotlin.math.max
import kotlin.math.min

/** Аудиоданные клипа, отображённые в память прямо из файла (не занимают кучу). */
class ClipData(val buf: ShortBuffer, val channels: Int, val rate: Int, val frames: Long) {
    /** Кусок клипа между кадрами [from] и [to] (без копирования данных). */
    fun slice(from: Long, to: Long): ClipData {
        val a = from.coerceIn(0L, frames)
        val b = to.coerceIn(a, frames)
        if (a == 0L && b == frames) return this
        val d = buf.duplicate()
        d.limit((b * channels).toInt())
        d.position((a * channels).toInt())
        return ClipData(d.slice(), channels, rate, b - a)
    }
}

/** Открытые клипы по имени файла. Отображение в память дешёвое, страницы подгружаются заранее. */
class ClipCache(private val dir: File) {
    private val map = ConcurrentHashMap<String, ClipData>()

    fun get(file: String, channels: Int, rate: Int): ClipData? {
        map[file]?.let { return it }
        val f = File(dir, file)
        if (!f.exists()) return null
        return try {
            RandomAccessFile(f, "r").use { raf ->
                val mb = raf.channel.map(FileChannel.MapMode.READ_ONLY, 0, raf.length())
                mb.order(ByteOrder.LITTLE_ENDIAN)
                val sb = mb.asShortBuffer()
                val cd = ClipData(sb, channels, rate, sb.capacity().toLong() / channels)
                map[file] = cd
                cd
            }
        } catch (e: Exception) {
            null
        }
    }

    /** Прочитать файл целиком, чтобы при старте не ждать диск. Вызывать не из UI-потока. */
    fun warm(file: String, channels: Int, rate: Int) {
        val cd = get(file, channels, rate) ?: return
        val b = cd.buf
        var sum = 0
        var i = 0
        val n = b.capacity()
        while (i < n) { sum += b.get(i); i += 2048 }
        if (sum == Int.MIN_VALUE) println()
    }

    fun forget(file: String) { map.remove(file) }
}

/** Параметры микшера, которые аудиопоток читает раз в блок. Объект неизменяемый. */
class MixParams(
    val count: Int,
    val gainL: FloatArray,
    val gainR: FloatArray,
    /** Первый канал выхода (с 0). */
    val outA: IntArray,
    /** Второй канал или -1 для моно. */
    val outB: IntArray,
    /** Уровень трека на выходе CUE (0 — трек не в CUE). */
    val cueGain: FloatArray = FloatArray(MAX_TRACKS),
    val cueA: Int = 2,
    val cueB: Int = 3,
    val metroGain: Float = 0.7f,
    val metroA: Int = 0,
    val metroB: Int = 1,
)

/** Темп и размер: [bpm] в четвертях (как в Ableton), клик на каждую 1/[den]. */
data class Tempo(val bpm: Double, val num: Int, val den: Int) {
    fun beatFrames(rate: Int): Double = rate * 60.0 / bpm.coerceIn(20.0, 999.0) * 4.0 / den
    fun barFrames(rate: Int): Double = beatFrames(rate) * num
}

data class DeviceStatus(
    val name: String,
    val channels: Int,
    val sampleRate: Int,
    val bufferMs: Int,
    val ok: Boolean,
    val error: String? = null,
    /** Что Android сообщает о карте и открытом потоке — для поиска проблем с выходами. */
    val diag: String = "",
)

/**
 * Плеер сцен. Каждому треку — один клип сцены. Звук пишется в AudioTrack с нужным числом
 * каналов (у USB-карт это индексная маска: каналы 1..N карты). Смешивание — в своём потоке.
 */
/** Затухание при STOP и при автоостановке, сек. */
const val STOP_FADE_SEC = 0.25f

class Engine {
    private sealed class Cmd {
        class Launch(
            val sceneId: String, val clips: Array<ClipData?>, val quantized: Boolean,
            val tempo: Tempo, val countInBars: Int, val gains: FloatArray,
            /** С какого места песни начать, кадры карты (0 — с начала). */
            val startFrames: Long = 0,
        ) : Cmd()
        /** Перейти в место песни [target] (кадры карты): сразу или на начале следующего такта. */
        class Seek(val sceneId: String, val target: Long, val quantized: Boolean) : Cmd()
        /** Пауза на начале следующего такта. */
        class Pause(val sceneId: String) : Cmd()
        class ClipGains(val sceneId: String, val gains: FloatArray) : Cmd()
        class Swap(val sceneId: String, val clips: Array<ClipData?>, val scale: Double, val tempo: Tempo) : Cmd()
        object Stop : Cmd()
        class SetTempo(val tempo: Tempo) : Cmd()
    }

    private class Voice {
        var clip: ClipData? = null
        var pos = 0.0
        var step = 1.0
        var fade = 1f
        var fadeStep = 0f
        var active = false
        /** Громкость клипа (линейная): цель и текущая (плавно догоняет цель). */
        var gain = 1f
        var gainCur = 1f

        fun copyFrom(o: Voice) {
            clip = o.clip; pos = o.pos; step = o.step; fade = o.fade; fadeStep = o.fadeStep; active = o.active
            gain = o.gain; gainCur = o.gainCur
        }
    }

    private val queue = ConcurrentLinkedQueue<Cmd>()
    private val main = Array(MAX_TRACKS) { Voice() }
    private val tail = Array(MAX_TRACKS) { Voice() }
    private val curL = FloatArray(MAX_TRACKS)
    private val curR = FloatArray(MAX_TRACKS)

    @Volatile var mix = MixParams(0, FloatArray(MAX_TRACKS), FloatArray(MAX_TRACKS), IntArray(MAX_TRACKS), IntArray(MAX_TRACKS) { -1 })

    /** Пиковые уровни треков после фейдера; аудиопоток пишет, UI читает. */
    val meters = FloatArray(MAX_TRACKS + 1)   // последний — метроном

    // ---- метроном (только аудиопоток, кроме @Volatile) ----
    private var metroTempo = Tempo(120.0, 4, 4)
    private var metroPos = 0L
    /** До этого кадра идёт отсчёт: клик звучит, даже если метроном выключен. */
    private var metroCountIn = 0L
    /** Сетка долей идёт, пока играет сцена. */
    private var metroOn = false
    /** Метроном включён (ON): клик звучит всю песню. Меняется в любой момент. */
    @Volatile var metroEnabled = false
    /** Текущая доля (с 0) или -1, если метроном молчит. */
    @Volatile var metroBeat = -1
        private set
    /** Сейчас идёт отсчёт перед песней. */
    @Volatile var countingIn = false
        private set
    private var clickHi = FloatArray(0)
    private var clickLo = FloatArray(0)

    @Volatile var playingScene: String? = null
        private set
    /** Сцена ждёт начала такта Link. */
    @Volatile var pendingScene: String? = null
        private set
    private var pending: Cmd.Launch? = null
    /** Ручная поправка задержки для Link, мс (плюс — звук раньше). */
    @Volatile var linkOffsetMs = 0f
    private var trackLatencyUs = 0L
    @Volatile private var playedFrames = 0L
    @Volatile var outRate = 48000
        private set
    @Volatile var status: DeviceStatus = DeviceStatus("—", 2, 48000, 0, false)

    /** Сдвиг позиции песни относительно playedFrames (после запуска с места или перехода), кадры карты. */
    @Volatile private var posOffset = 0L
    /** Полные клипы играющей сцены — для переходов назад. */
    private val sceneClips = arrayOfNulls<ClipData>(MAX_TRACKS)
    private var pendingSeek: Cmd.Seek? = null
    /** Место песни (кадры), где сработает ожидающий переход. */
    private var seekAt = 0L
    /** Куда перейдём на следующем такте, сек; -1 — перехода не ждём. */
    @Volatile var seekTargetSec = -1.0
        private set
    private var pauseAt = -1L
    /** Пауза ждёт конца такта. */
    @Volatile var pausePending = false
        private set
    /** Место песни, где встали на паузу, сек (-1 — паузы не было). Читает UI. */
    @Volatile var pausedSec = -1.0
        private set
    @Volatile var pausedScene: String? = null
        private set

    val positionSec: Double get() {
        val pf = playedFrames
        return max(0L, if (pf < 0) posOffset else pf + posOffset).toDouble() / outRate
    }

    private var thread: Thread? = null
    @Volatile private var running = false
    private var track: AudioTrack? = null
    private var outCh = 2
    private val lock = Any()

    /** [quantized] — старт с начала следующего такта Ableton Link (если Link включён). */
    fun launch(sceneId: String, clips: Array<ClipData?>, quantized: Boolean, tempo: Tempo, countInBars: Int,
               gains: FloatArray = FloatArray(MAX_TRACKS) { 1f }, startSec: Double = 0.0) {
        queue.add(Cmd.Launch(sceneId, clips, quantized, tempo, countInBars, gains, (startSec * outRate).toLong().coerceAtLeast(0L)))
    }

    /** Пауза играющей сцены на начале следующего такта (повторно — отменить ожидание). */
    fun pause(sceneId: String) { queue.add(Cmd.Pause(sceneId)) }

    /** Отменить переход, который ждёт такта. */
    fun cancelSeek() { queue.add(Cmd.Seek("", -1L, false)) }

    /** Переход внутри играющей сцены на [sec] секунд песни; [quantized] — на начале следующего такта. */
    fun seek(sceneId: String, sec: Double, quantized: Boolean) {
        queue.add(Cmd.Seek(sceneId, (sec * outRate).toLong().coerceAtLeast(0L), quantized))
    }

    /**
     * Подменить аудио играющей сцены на пересчитанное (новый темп/тон) с того же места песни.
     * [scale] — во сколько раз новая позиция дальше старой (новое растяжение / старое).
     * Метроном переходит на [tempo] в тот же момент, чтобы не разойтись с музыкой.
     */
    fun swap(sceneId: String, clips: Array<ClipData?>, scale: Double, tempo: Tempo) {
        queue.add(Cmd.Swap(sceneId, clips, scale, tempo))
    }

    /** Тактов отсчёта у играющей сцены. */
    private var lastCountInBars = 0

    /** Темп метронома сейчас. */
    val currentBpm: Double get() = metroTempo.bpm

    /** Громкости клипов играющей сцены (по трекам), меняются на лету. */
    fun setClipGains(sceneId: String, gains: FloatArray) { queue.add(Cmd.ClipGains(sceneId, gains)) }

    /** После окончания всех клипов сцены остановить всё (и метроном). Выкл — метроном играет до STOP. */
    @Volatile var autoStop = false
    /** Сцена с клипами: только такая может закончиться сама. */
    private var sceneHasClips = false
    /** Затухание метронома при STOP: множитель и шаг на кадр. */
    private var metroFade = 1f
    private var metroFadeStep = 0f

    /** Сменить темп/размер играющей сцены (метроном не сбивается со счёта). */
    fun setTempo(tempo: Tempo) { queue.add(Cmd.SetTempo(tempo)) }

    fun stop() {
        queue.add(Cmd.Stop)
    }

    /** (Пере)открыть вывод на устройстве [device] (null — по умолчанию) с [channels] каналами. */
    /**
     * [mode]: 0 — индексная маска (каналы 1..N как есть), 1 — Quad/5.1/7.1 через микшер Android,
     * 2 — Quad напрямую в DSP (offload, 16 бит), минуя микшер Android.
     */
    fun open(device: AudioDeviceInfo?, channels: Int, rate: Int, bufferBlocks: Int, mode: Int = 0) {
        synchronized(lock) {
            closeLocked()
            var ch = channels.coerceIn(2, 16)
            var t: AudioTrack? = null
            var err: String? = null
            while (t == null) {
                try {
                    t = build(ch, rate, bufferBlocks, mode)
                } catch (e: Exception) {
                    err = e.message
                    if (ch == 2) break
                    ch = 2
                }
            }
            if (t == null) {
                status = DeviceStatus(device?.productName?.toString() ?: "—", 2, rate, 0, false, err ?: "AudioTrack error")
                return
            }
            if (device != null) t.setPreferredDevice(device)
            outCh = ch
            outRate = t.sampleRate
            trackLatencyUs = t.bufferSizeInFrames * 1_000_000L / max(1, t.sampleRate)
            track = t
            t.play()
            val name = device?.productName?.toString() ?: "Телефон"
            status = DeviceStatus(name, ch, t.sampleRate, t.bufferSizeInFrames * 1000 / max(1, t.sampleRate), true,
                if (ch < channels) "Карта не открылась на $channels каналов — работаем в стерео" else null,
                diag(device, t, mode))
            running = true
            val th = Thread({ loop(t, ch, t.audioFormat == AudioFormat.ENCODING_PCM_16BIT) }, "PlaybackAudio")
            thread = th
            th.start()
        }
    }

    /** Прямой вывод в USB-карту (минуя Android). Бросает исключение с понятным текстом. */
    fun openUsb(context: android.content.Context, device: android.hardware.usb.UsbDevice, rate: Int, bufferBlocks: Int) {
        synchronized(lock) {
            closeLocked()
            val ring = rate / 100 * bufferBlocks
            val f = UsbAudio.open(context, device, rate, ring)
            val r = UsbAudio.activeRate
            outCh = f.channels
            outRate = r
            trackLatencyUs = ring * 1_000_000L / r + 32_000L
            status = DeviceStatus("${f.name} · USB напрямую", f.channels, r, ring * 1000 / r + 32, true, null, f.describe())
            running = true
            val th = Thread({ loop(null, f.channels, false) }, "PlaybackAudio")
            thread = th
            th.start()
        }
    }

    /** Блоков, которые считались слишком долго (с запуска приложения). */
    @Volatile var slowBlocks = 0
        private set

    /**
     * Счётчики сбоев с открытия вывода: [пропуски звука, ошибки USB, медленные блоки].
     * Пропуски: у Android — underrun AudioTrack, у прямого USB — пакеты, отправленные без звука.
     */
    fun glitchCounters(): IntArray {
        val u = if (UsbAudio.active != null) UsbAudio.stats() else null
        val under = u?.get(0) ?: (try { track?.underrunCount } catch (_: Exception) { null } ?: 0)
        return intArrayOf(under, u?.get(1) ?: 0, slowBlocks)
    }

    /** Карта отключилась или поток USB упал. */
    val usbFailed: Boolean get() = UsbAudio.active != null && UsbAudio.stats()[2] == 0

    fun close() = synchronized(lock) { closeLocked() }

    private fun closeLocked() {
        running = false
        thread?.let { try { it.join(1000) } catch (_: InterruptedException) {} }
        thread = null
        if (UsbAudio.active != null) UsbAudio.close()
        track?.let {
            try { it.pause(); it.flush(); it.release() } catch (_: Exception) {}
        }
        track = null
    }

    private fun positionalMask(ch: Int): Int = when (ch) {
        4 -> AudioFormat.CHANNEL_OUT_QUAD
        6 -> AudioFormat.CHANNEL_OUT_5POINT1
        8 -> AudioFormat.CHANNEL_OUT_7POINT1_SURROUND
        else -> 0
    }

    private val attrs: AudioAttributes = AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA)
        .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC).build()

    private fun build(ch: Int, rate: Int, bufferBlocks: Int, mode: Int): AudioTrack {
        val pm = positionalMask(ch)
        if (mode == 2 && ch > 2 && pm != 0) {
            val f = AudioFormat.Builder().setEncoding(AudioFormat.ENCODING_PCM_16BIT).setSampleRate(rate).setChannelMask(pm).build()
            if (!android.media.AudioManager.isOffloadedPlaybackSupported(f, attrs)) throw IllegalStateException("offload не поддерживается")
            return AudioTrack.Builder().setAudioAttributes(attrs).setAudioFormat(f)
                .setBufferSizeInBytes(rate / 100 * bufferBlocks * ch * 2 * 2)
                .setTransferMode(AudioTrack.MODE_STREAM).setOffloadedPlayback(true).build()
        }
        val fb = AudioFormat.Builder().setEncoding(AudioFormat.ENCODING_PCM_FLOAT).setSampleRate(rate)
        when {
            ch == 2 -> fb.setChannelMask(AudioFormat.CHANNEL_OUT_STEREO)
            mode == 1 && pm != 0 -> fb.setChannelMask(pm)
            else -> fb.setChannelIndexMask((1 shl ch) - 1)
        }
        val minStereo = AudioTrack.getMinBufferSize(rate, AudioFormat.CHANNEL_OUT_STEREO, AudioFormat.ENCODING_PCM_FLOAT)
        val block = rate / 100
        val bytes = max(minStereo / 2 * ch, block * bufferBlocks * ch * 4)
        return AudioTrack.Builder()
            .setAudioAttributes(attrs)
            .setAudioFormat(fb.build())
            .setBufferSizeInBytes(bytes)
            .setTransferMode(AudioTrack.MODE_STREAM)
            .build()
    }

    private fun diag(device: AudioDeviceInfo?, t: AudioTrack, mode: Int): String {
        val sb = StringBuilder()
        if (device != null) {
            sb.append("Карта: ${device.productName} (тип ${device.type})\n")
            sb.append("каналы: ${device.channelCounts.joinToString()}; ")
            sb.append("индексные маски: ${device.channelIndexMasks.joinToString { Integer.toBinaryString(it) }}; ")
            sb.append("маски: ${device.channelMasks.joinToString { "0x" + Integer.toHexString(it) }}\n")
            sb.append("частоты: ${device.sampleRates.joinToString()}\n")
        }
        val f = t.format
        sb.append("Поток: ${t.channelCount} кан., режим $mode, формат ${t.audioFormat}, offload ${t.isOffloadedPlayback}, ")
        sb.append("маска 0x${Integer.toHexString(f.channelMask)}, индекс 0x${Integer.toHexString(f.channelIndexMask)}\n")
        val r = t.routedDevice
        sb.append("Android вывел на: ${r?.productName ?: "?"} (тип ${r?.type ?: "?"})\n")
        val q16 = AudioFormat.Builder().setEncoding(AudioFormat.ENCODING_PCM_16BIT).setSampleRate(t.sampleRate)
            .setChannelMask(AudioFormat.CHANNEL_OUT_QUAD).build()
        sb.append("offload Quad 16 бит: ${android.media.AudioManager.isOffloadedPlaybackSupported(q16, attrs)}")
        return sb.toString()
    }

    // ---- тест выходов: три коротких сигнала в один канал ----
    @Volatile private var testCh = -1
    private var testPos = 0

    fun testOutput(channel: Int) { testPos = 0; testCh = channel }

    private fun renderTest(out: FloatArray, frames: Int, ch: Int) {
        val c = testCh
        if (c < 0) return
        val rate = outRate
        if (c >= ch) { testCh = -1; return }
        for (i in 0 until frames) {
            val p = testPos + i
            if (p >= rate * 3 / 2) { testCh = -1; break }
            val inBeep = (p % (rate / 2)) < rate / 5
            if (inBeep) out[i * ch + c] += (0.3 * Math.sin(2 * Math.PI * 880.0 * p / rate)).toFloat()
        }
        testPos += frames
    }

    private fun loop(t: AudioTrack?, ch: Int, pcm16: Boolean) {
        Process.setThreadPriority(Process.THREAD_PRIORITY_URGENT_AUDIO)
        val rate = t?.sampleRate ?: outRate
        val frames = max(64, rate / 100)
        val out = FloatArray(frames * ch)
        val out16 = ShortArray(frames * ch)
        val bufL = FloatArray(frames)
        val bufR = FloatArray(frames)
        clickHi = click(rate, 1760.0, 0.9f)
        clickLo = click(rate, 1175.0, 0.6f)
        while (running) {
            drain(rate)
            pending?.let { startPending(it, rate, frames) }
            val t0 = System.nanoTime()
            render(out, frames, ch, bufL, bufR)
            // Расчёт блока дольше, чем он звучит, — процессор не успевает (буфер это сглаживает, но риск пропусков).
            if (System.nanoTime() - t0 > frames * 1_000_000_000L / rate) slowBlocks++
            if (t == null) {
                if (!UsbAudio.write(out, frames)) break
                continue
            }
            var off = 0
            if (pcm16) {
                for (i in out.indices) out16[i] = (out[i] * 32767f).toInt().toShort()
                while (off < out.size && running) {
                    val n = t.write(out16, off, out.size - off, AudioTrack.WRITE_BLOCKING)
                    if (n <= 0) break
                    off += n
                }
                continue
            }
            while (off < out.size && running) {
                val n = t.write(out, off, out.size - off, AudioTrack.WRITE_BLOCKING)
                if (n <= 0) break
                off += n
            }
        }
    }

    private fun drain(rate: Int) {
        while (true) {
            val c = queue.poll() ?: break
            val fadeOut = -1f / (0.02f * rate)
            when (c) {
                is Cmd.Launch -> {
                    pending = c
                    pendingScene = c.sceneId
                }
                is Cmd.Swap -> if (c.sceneId == playingScene) swapNow(c, rate)
                is Cmd.Pause -> if (c.sceneId == playingScene) {
                    if (pausePending) { pausePending = false; pauseAt = -1L }
                    else if (playedFrames < 0) pauseNow(posOffset, rate)
                    else {
                        val bar = metroTempo.barFrames(rate)
                        val song = playedFrames + posOffset
                        pauseAt = (Math.ceil(song / bar - 1e-9) * bar).toLong()
                        pausePending = true
                    }
                }
                is Cmd.Seek -> if (c.target < 0) { pendingSeek = null; seekTargetSec = -1.0 }
                else if (c.sceneId == playingScene) {
                    val song = playedFrames + posOffset
                    if (c.quantized && playedFrames >= 0) {
                        val bar = metroTempo.barFrames(rate)
                        seekAt = (Math.ceil(song / bar - 1e-9) * bar).toLong()
                        pendingSeek = c
                        seekTargetSec = c.target.toDouble() / rate
                    } else {
                        seekNow(c.target, 0, rate)
                    }
                }
                is Cmd.ClipGains -> if (c.sceneId == playingScene) {
                    for (t in 0 until MAX_TRACKS) main[t].gain = c.gains.getOrElse(t) { 1f }
                }
                is Cmd.SetTempo -> {
                    if (metroOn && metroPos > 0 && c.tempo != metroTempo) {
                        // сохраняем позицию в долях, чтобы смена темпа не сбивала счёт
                        val beats = metroPos / metroTempo.beatFrames(rate)
                        metroPos = (beats * c.tempo.beatFrames(rate)).toLong()
                    }
                    metroTempo = c.tempo
                }
                Cmd.Stop -> {
                    pending = null
                    pendingScene = null
                    pendingSeek = null; seekTargetSec = -1.0
                    pausePending = false; pauseAt = -1L; pausedScene = null; pausedSec = -1.0
                    stopAll(rate)
                }
            }
        }
    }

    private fun swapNow(c: Cmd.Swap, rate: Int) {
        val xf = 1f / (0.03f * rate)
        val counting = playedFrames < 0
        posOffset = (posOffset * c.scale).toLong()
        if (!counting) playedFrames = (playedFrames * c.scale).toLong()
        val song = playedFrames + posOffset
        for (t in 0 until MAX_TRACKS) {
            val clip = c.clips.getOrNull(t)
            sceneClips[t] = clip
            val m = main[t]
            if (!m.active || clip == null) continue
            tail[t].copyFrom(m); tail[t].fadeStep = -xf
            m.step = clip.rate.toDouble() / rate
            if (counting) {
                // ещё идёт отсчёт: голос ждёт, звук начнётся с места запуска
                m.clip = clip.slice((posOffset * m.step).toLong(), clip.frames)
            } else {
                m.clip = clip
                m.pos = song * m.step
            }
            m.fade = 0f; m.fadeStep = xf
        }
        if (pendingSeek != null) seekAt = (seekAt * c.scale).toLong()
        metroTempo = c.tempo
        val countIn = (lastCountInBars * c.tempo.barFrames(rate)).toLong()
        metroCountIn = if (counting) countIn + posOffset else 0L
        metroPos = song + countIn
    }

    /** Встать на паузу: всё затихает за 5 мс, место [at] (кадры песни) запоминается. */
    private fun pauseNow(at: Long, rate: Int) {
        val scene = playingScene
        pausePending = false; pauseAt = -1L
        pendingSeek = null; seekTargetSec = -1.0
        val step = -1f / (0.005f * rate)
        for (t in 0 until MAX_TRACKS) {
            val m = main[t]
            if (m.active) { tail[t].copyFrom(m); tail[t].fadeStep = step }
            m.active = false; m.clip = null
        }
        metroOn = false; metroBeat = -1; meters[MAX_TRACKS] = 0f
        countingIn = false
        pausedSec = at.toDouble() / rate
        pausedScene = scene
        playingScene = null
    }

    /** Переход: в начале этого блока песня оказывается в [target] − [d] (переход ровно через [d] кадров). */
    private fun seekNow(target: Long, d: Int, rate: Int) {
        pendingSeek = null; seekTargetSec = -1.0
        val countIn = (lastCountInBars * metroTempo.barFrames(rate)).toLong()
        if (playedFrames < 0) {
            // во время отсчёта: песня начнётся с нового места
            posOffset = target
            for (t in 0 until MAX_TRACKS) {
                val m = main[t]
                val clip = sceneClips[t]
                if (clip == null) { m.active = false; m.clip = null; continue }
                m.step = clip.rate.toDouble() / rate
                val from = (target * m.step).toLong()
                if (from >= clip.frames) { m.active = false; m.clip = null; continue }
                m.clip = clip.slice(from, clip.frames)
                if (!m.active) { m.pos = playedFrames * m.step; m.fade = 0f; m.fadeStep = 1f / (0.002f * rate); m.active = true }
            }
            metroCountIn = countIn + posOffset
            metroPos = playedFrames + posOffset + countIn
            return
        }
        val song = target - d
        posOffset = song - playedFrames
        val xf = 1f / (0.005f * rate)
        for (t in 0 until MAX_TRACKS) {
            val m = main[t]
            if (m.active) { tail[t].copyFrom(m); tail[t].fadeStep = -xf }
            val clip = sceneClips[t]
            if (clip == null) { m.active = false; m.clip = null; continue }
            m.step = clip.rate.toDouble() / rate
            m.pos = song * m.step
            if (m.pos >= clip.frames) { m.active = false; m.clip = null; continue }
            m.clip = clip
            m.fade = 0f; m.fadeStep = xf; m.active = true
        }
        countingIn = false
        metroCountIn = 0L
        metroPos = song + countIn
    }

    /** Остановить всё с быстрым затуханием [STOP_FADE_SEC] (клипы и метроном). */
    private fun stopAll(rate: Int) {
        pendingSeek = null; seekTargetSec = -1.0
        pausePending = false; pauseAt = -1L
        val step = -1f / (STOP_FADE_SEC * rate)
        for (t in 0 until MAX_TRACKS) {
            val m = main[t]
            if (m.active) { tail[t].copyFrom(m); tail[t].fadeStep = step }
            m.active = false; m.clip = null
        }
        if (metroOn) metroFadeStep = step else metroBeat = -1
        countingIn = false
        playingScene = null
    }

    /** Запустить ожидающую сцену: сразу или на границе такта Link внутри этого блока. */
    private fun startPending(c: Cmd.Launch, rate: Int, frames: Int) {
        var delay = 0
        if (c.quantized && LinkBridge.enabled) {
            val lat = trackLatencyUs - (linkOffsetMs * 1000f).toLong()
            val b0 = LinkBridge.beatAt(lat)
            val tempo = LinkBridge.audioTempo()
            val b1 = b0 + frames.toDouble() / rate * tempo / 60.0
            val q = LinkBridge.QUANTUM
            val next = Math.ceil(b0 / q) * q
            if (next >= b1) return   // такт ещё не наступил — ждём следующего блока
            delay = (((next - b0) / (b1 - b0)) * frames).toInt().coerceIn(0, frames - 1)
        }
        pending = null
        pendingScene = null
        pendingSeek = null; seekTargetSec = -1.0
        pausePending = false; pauseAt = -1L; pausedScene = null; pausedSec = -1.0
        val fadeOut = -1f / (0.02f * rate)
        val start = c.startFrames
        // Отсчёт: метроном начинает с доли 1 вместе с ним, песня — после countIn тактов.
        val countIn = (c.countInBars * c.tempo.barFrames(rate)).toLong()
        metroTempo = c.tempo
        metroPos = start - delay.toLong()
        metroOn = true
        metroFade = 1f; metroFadeStep = 0f
        sceneHasClips = c.clips.any { it != null && it.frames > 0 }
        metroCountIn = countIn + start
        lastCountInBars = c.countInBars
        countingIn = countIn > 0
        val songDelay = delay + countIn
        run {
                    for (t in 0 until MAX_TRACKS) {
                        val m = main[t]
                        if (m.active) { tail[t].copyFrom(m); tail[t].fadeStep = fadeOut }
                        val clip = c.clips.getOrNull(t)
                        sceneClips[t] = clip
                        val from = if (clip != null) (start * clip.rate.toDouble() / rate).toLong() else 0L
                        if (clip != null && clip.frames > from) {
                            m.step = clip.rate.toDouble() / rate
                            m.clip = clip.slice(from, clip.frames); m.pos = -songDelay * m.step
                            m.gain = c.gains.getOrElse(t) { 1f }; m.gainCur = m.gain
                            m.fade = 0f; m.fadeStep = 1f / (0.002f * rate); m.active = true
                        } else {
                            m.active = false; m.clip = null
                        }
                    }
                    posOffset = start
                    playedFrames = -songDelay
                    playingScene = c.sceneId
        }
    }

    /** Добавить голос [v] в bufL/bufR (frames кадров). */
    private fun voice(v: Voice, bufL: FloatArray, bufR: FloatArray, frames: Int) {
        val c = v.clip ?: run { v.active = false; return }
        val b = c.buf
        val chs = c.channels
        val total = c.frames
        val scale = 1f / 32768f
        var pos = v.pos
        var fade = v.fade
        val fs = v.fadeStep
        val endFade = (c.rate * 0.005).toLong().coerceAtLeast(1L)
        var vg = v.gainCur
        val dvg = (v.gain - vg) / frames
        if (v.step == 1.0) {
            var p = pos.toLong()
            for (i in 0 until frames) {
                if (p < 0) { p++; continue }
                if (p >= total) { v.active = false; break }
                val idx = (p * chs).toInt()
                val left = total - p
                vg += dvg
                val g = (if (left < endFade) fade * left / endFade else fade) * vg
                val l = b.get(idx) * scale
                val r = if (chs > 1) b.get(idx + 1) * scale else l
                bufL[i] += l * g; bufR[i] += r * g
                p++
                if (fs != 0f) {
                    fade += fs
                    if (fade >= 1f) { fade = 1f; v.fadeStep = 0f }
                    if (fade <= 0f) { v.active = false; break }
                }
            }
            pos = p.toDouble()
        } else {
            // Ресемплинг кубическим Эрмитом (частота файла ≠ частоте карты).
            val step = v.step
            for (i in 0 until frames) {
                if (pos < 0) { pos += step; continue }
                val p = pos.toLong()
                if (p >= total) { v.active = false; break }
                val x = (pos - p).toFloat()
                val left = total - p
                vg += dvg
                val g = (if (left < endFade) left.toFloat() / endFade else 1f) * vg
                for (ch in 0 until 2) {
                    val cc = if (chs > 1) ch else 0
                    val y0 = at(b, p - 1, total, chs, cc)
                    val y1 = at(b, p, total, chs, cc)
                    val y2 = at(b, p + 1, total, chs, cc)
                    val y3 = at(b, p + 2, total, chs, cc)
                    val c1 = 0.5f * (y2 - y0)
                    val c2 = y0 - 2.5f * y1 + 2f * y2 - 0.5f * y3
                    val c3 = 0.5f * (y3 - y0) + 1.5f * (y1 - y2)
                    val s = (((c3 * x + c2) * x + c1) * x + y1) * scale * fade * g
                    if (ch == 0) bufL[i] += s else bufR[i] += s
                }
                pos += step
                if (fs != 0f) {
                    fade += fs
                    if (fade >= 1f) { fade = 1f; v.fadeStep = 0f }
                    if (fade <= 0f) { v.active = false; break }
                }
            }
        }
        v.pos = pos
        v.fade = fade
        v.gainCur = v.gain
        if (!v.active) v.clip = null
    }

    private fun at(b: ShortBuffer, p: Long, total: Long, chs: Int, ch: Int): Float =
        if (p < 0 || p >= total) 0f else b.get((p * chs).toInt() + ch).toFloat()

    private fun render(out: FloatArray, frames: Int, ch: Int, bufL: FloatArray, bufR: FloatArray) {
        java.util.Arrays.fill(out, 0f)
        if (pausePending && playingScene != null && pauseAt < playedFrames + posOffset + frames) pauseNow(pauseAt, outRate)
        pendingSeek?.let { ps ->
            val song = playedFrames + posOffset
            if (playingScene != ps.sceneId) { pendingSeek = null; seekTargetSec = -1.0 }
            else if (seekAt < song + frames) seekNow(ps.target, (seekAt - song).coerceIn(0L, frames - 1L).toInt(), outRate)
        }
        val m = mix
        var anyMain = false
        for (t in 0 until MAX_TRACKS) {
            val mv = main[t]
            val tv = tail[t]
            if (!mv.active && !tv.active) { meters[t] = 0f; continue }
            java.util.Arrays.fill(bufL, 0, frames, 0f)
            java.util.Arrays.fill(bufR, 0, frames, 0f)
            if (mv.active) voice(mv, bufL, bufR, frames)
            if (tv.active) voice(tv, bufL, bufR, frames)
            if (mv.active) anyMain = true
            if (t >= m.count) { meters[t] = 0f; continue }

            val tgL = m.gainL[t]
            val tgR = m.gainR[t]
            var gl = curL[t]
            var gr = curR[t]
            val dl = (tgL - gl) / frames
            val dr = (tgR - gr) / frames
            // Выхода нет на карте (например, 3-4 при стерео) — музыка уходит на 1-2, а не пропадает.
            val a = if (m.outA[t] >= ch) m.outA[t] % ch else m.outA[t]
            val bch = if (m.outB[t] >= ch) m.outB[t] % ch else m.outB[t]
            val okA = a in 0 until ch
            val okB = bch in 0 until ch
            // CUE: сигнал до фейдера и Mute, на выход наушников (если он есть на карте).
            val cg = m.cueGain[t]
            val ca = m.cueA
            val cb = m.cueB
            val cueA = cg > 0f && ca in 0 until ch
            val cueB = cg > 0f && cb in 0 until ch
            var peak = 0f
            for (i in 0 until frames) {
                gl += dl; gr += dr
                val l = bufL[i] * gl
                val r = bufR[i] * gr
                if (bch < 0) {
                    if (okA) out[i * ch + a] += 0.5f * (l + r)
                } else {
                    if (okA) out[i * ch + a] += l
                    if (okB) out[i * ch + bch] += r
                }
                if (cueA || cueB) {
                    if (cb < 0) {
                        if (cueA) out[i * ch + ca] += 0.5f * cg * (bufL[i] + bufR[i])
                    } else {
                        if (cueA) out[i * ch + ca] += cg * bufL[i]
                        if (cueB) out[i * ch + cb] += cg * bufR[i]
                    }
                }
                val pk = max(if (l < 0) -l else l, if (r < 0) -r else r)
                if (pk > peak) peak = pk
            }
            curL[t] = tgL
            curR[t] = tgR
            meters[t] = max(meters[t] * 0.0f, peak)
        }
        if (metroOn) metronome(out, frames, ch, m) else meters[MAX_TRACKS] = 0f
        renderTest(out, frames, ch)
        for (i in out.indices) out[i] = min(1f, max(-1f, out[i]))
        if (playingScene != null) {
            if (!anyMain && sceneHasClips && autoStop) {
                // Все клипы доиграли — останавливаем всё, метроном затухает.
                stopAll(outRate)
            } else {
                // Выкл: клипы доиграли, а метроном и время идут до STOP.
                playedFrames += frames
                if (countingIn && playedFrames >= 0) countingIn = false
            }
        }
    }

    private fun metronome(out: FloatArray, frames: Int, ch: Int, m: MixParams) {
        val rate = outRate
        val t = metroTempo
        val beatF = t.beatFrames(rate)
        val g = m.metroGain
        val a = m.metroA
        val b = m.metroB
        val okA = a in 0 until ch
        val okB = b in 0 until ch
        val len = clickLo.size
        var peak = 0f
        for (i in 0 until frames) {
            if (metroFadeStep != 0f) {
                metroFade += metroFadeStep
                if (metroFade <= 0f) {
                    metroFade = 1f; metroFadeStep = 0f
                    metroOn = false; metroBeat = -1; meters[MAX_TRACKS] = 0f
                    return
                }
            }
            val p = metroPos + i
            if (p < 0) continue
            if (!metroEnabled && p >= metroCountIn) continue
            val bi = Math.floor(p / beatF).toLong()
            val off = (p - bi * beatF).toInt()
            if (off >= len) continue
            val v = (if (bi % t.num == 0L) clickHi else clickLo)[off] * g * metroFade
            if (b < 0) { if (okA) out[i * ch + a] += v } else { if (okA) out[i * ch + a] += v; if (okB) out[i * ch + b] += v }
            val av = if (v < 0) -v else v
            if (av > peak) peak = av
        }
        metroPos += frames
        meters[MAX_TRACKS] = peak
        metroBeat = if (!metroOn || metroPos < 0) -1 else (Math.floor(metroPos / beatF).toLong() % t.num).toInt()
    }

    private fun click(rate: Int, freq: Double, amp: Float): FloatArray {
        val n = (rate * 0.035).toInt()
        return FloatArray(n) { i ->
            val tt = i.toDouble() / rate
            val env = Math.exp(-tt / 0.007) * minOf(1.0, i / (rate * 0.0005))
            (amp * env * Math.sin(2 * Math.PI * freq * tt)).toFloat()
        }
    }
}
