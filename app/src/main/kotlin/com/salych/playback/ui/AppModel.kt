package com.salych.playback.ui

import android.app.Application
import android.media.AudioDeviceCallback
import android.media.AudioDeviceInfo
import android.media.AudioManager
import android.net.Uri
import android.os.Handler
import android.os.Looper
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.salych.playback.PlaybackApp
import com.salych.playback.audio.ClipData
import com.salych.playback.audio.Decoder
import com.salych.playback.audio.DeviceStatus
import com.salych.playback.audio.Devices
import com.salych.playback.audio.LinkBridge
import com.salych.playback.audio.UsbAudio
import com.salych.playback.audio.Warp
import com.salych.playback.audio.MixParams
import com.salych.playback.audio.OutDevice
import com.salych.playback.audio.PlaybackService
import com.salych.playback.audio.Tempo
import com.salych.playback.data.Metronome
import com.salych.playback.data.Clip
import com.salych.playback.data.CueBus
import com.salych.playback.data.MIN_CLIP_SEC
import com.salych.playback.data.CLIP_DB_MIN
import com.salych.playback.data.CLIP_DB_MAX
import com.salych.playback.data.Fader
import com.salych.playback.data.Library
import com.salych.playback.data.Locator
import com.salych.playback.data.MAX_TRACKS
import com.salych.playback.data.Output
import com.salych.playback.data.Palette
import com.salych.playback.data.Playlist
import com.salych.playback.data.Settings
import com.salych.playback.data.Song
import com.salych.playback.data.Track
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

data class PlayInfo(
    val sceneId: String? = null,
    val pendingId: String? = null,
    val posSec: Double = 0.0,
    /** Доля метронома (с 0) или -1. */
    val beat: Int = -1,
    val countingIn: Boolean = false,
    /** Пауза ждёт начала такта. */
    val pausePending: Boolean = false,
    /** Переход ждёт начала такта: куда (сек песни), иначе -1. */
    val seekTarget: Double = -1.0,
)

/** Откуда продолжить песню (после паузы или выбора места на остановленной песне); [sec] — секунды исходного аудио. */
data class StartPoint(val songId: String, val sec: Double, val paused: Boolean)
/** Пробная версия: сколько песен можно (0 — без ограничения). */
val MAX_SONGS = com.salych.playback.BuildConfig.MAX_SONGS
const val TRIAL_MSG = "Playback Live TRY: до 5 песен. Полная версия без ограничений — в том же Telegram-боте, где вы скачали TRY."

/** Точек волны STAGE на секунду исходного аудио. */
const val WAVE_RATE = 25

data class ImportJob(val label: String, val progress: Float)

class AppModel(app: Application) : AndroidViewModel(app) {
    private val ctx = app
    private val pa = app as PlaybackApp
    private val store = pa.store
    private val engine = pa.engine
    private val cache = pa.clips

    var lib by mutableStateOf(store.loadLibrary()); private set
    var playlist by mutableStateOf(Playlist("Setlist", emptyList())); private set
    var settings by mutableStateOf(Settings()); private set
    var savedLists by mutableStateOf(store.savedPlaylists()); private set
    var devices by mutableStateOf<List<OutDevice>>(emptyList()); private set
    var status by mutableStateOf(DeviceStatus("—", 2, 48000, 0, false)); private set
    var play by mutableStateOf(PlayInfo()); private set
    var meters by mutableStateOf(FloatArray(MAX_TRACKS + 1)); private set
    var importing by mutableStateOf<ImportJob?>(null); private set
    var message by mutableStateOf<String?>(null)

    /** Сбои звука с момента [since]: пропуски, ошибки USB, медленные блоки. */
    data class Glitches(val underruns: Int = 0, val usbErrors: Int = 0, val slow: Int = 0, val since: Long = System.currentTimeMillis()) {
        /** Слышимые сбои; медленные блоки — справочно (буфер обычно их сглаживает). */
        val total get() = underruns + usbErrors
    }
    var glitches by mutableStateOf(Glitches()); private set
    /** Последние события сбоев (время, что и во время какой песни). */
    val glitchLog = ArrayDeque<String>()
    private var glitchBase = IntArray(3)
    private var glitchLast = IntArray(3)
    /** До этого момента счётчики не считаются: поток только открылся и заполняет буфер. */
    private var glitchWarmUntil = 0L
    private var glitchTick = 0

    /** Обнулить счётчики сбоев. */
    fun resetGlitches() {
        glitchBase = engine.glitchCounters()
        glitchLast = glitchBase.copyOf()
        glitchLog.clear()
        glitches = Glitches()
    }

    private fun pollGlitches() {
        val raw = engine.glitchCounters()
        val now = System.currentTimeMillis()
        // Вывод переоткрыли (счётчики начались заново) или он ещё прогревается — берём новую точку отсчёта.
        if (now < glitchWarmUntil || (0 until 3).any { raw[it] < glitchLast[it] }) {
            for (i in 0 until 3) glitchBase[i] = raw[i] - (glitchLast[i] - glitchBase[i]).coerceAtLeast(0)
        } else {
            val names = arrayOf("пропуск звука", "ошибка USB", "долгий блок (справочно)")
            for (i in 0 until 3) if (raw[i] > glitchLast[i]) {
                val t = java.text.SimpleDateFormat("HH:mm:ss", java.util.Locale.US).format(java.util.Date(now))
                val where = song(play.sceneId)?.let { "«${it.title}» ${fmtTime(play.posSec)}" } ?: "тишина"
                glitchLog.addLast("$t ${names[i]} ×${raw[i] - glitchLast[i]} — $where (${status.name})")
                while (glitchLog.size > 100) glitchLog.removeFirst()
            }
        }
        glitchLast = raw
        val g = Glitches(raw[0] - glitchBase[0], raw[1] - glitchBase[1], raw[2] - glitchBase[2], glitches.since)
        if (g != glitches) glitches = g
    }

    /** Отчёт о карте: собрать и открыть «Поделиться». */
    fun shareCardReport(notes: String) {
        try {
            CardReport.share(ctx, CardReport.build(this, ctx, notes))
        } catch (e: Exception) {
            message = "Отчёт не отправлен: ${e.message}"
        }
    }
    var linkPeers by mutableStateOf(0); private set
    var linkTempo by mutableStateOf(120.0); private set

    private var saveJob: Job? = null
    private var openedKey: String? = null

    private val deviceCallback = object : AudioDeviceCallback() {
        override fun onAudioDevicesAdded(added: Array<out AudioDeviceInfo>?) = reopenIfNeeded()
        override fun onAudioDevicesRemoved(removed: Array<out AudioDeviceInfo>?) = reopenIfNeeded()
    }

    init {
        val (p, s) = store.loadState()
        playlist = p.copy(songIds = p.songIds.filter { id -> lib.songs.any { it.id == id } })
        settings = s
        engine.linkOffsetMs = s.linkOffsetMs
        engine.autoStop = s.autoStop
        LinkBridge.setStartStopSync(s.linkStartStop)
        if (s.linkEnabled) LinkBridge.setEnabled(ctx, true)
        pushMix()
        openOutput(force = true)
        val am = ctx.getSystemService(AudioManager::class.java)
        am.registerAudioDeviceCallback(deviceCallback, Handler(Looper.getMainLooper()))
        viewModelScope.launch { ticker() }
    }

    override fun onCleared() {
        ctx.getSystemService(AudioManager::class.java).unregisterAudioDeviceCallback(deviceCallback)
    }

    // ---------- Вывод звука ----------

    private fun reopenIfNeeded() {
        // Прямой USB: карта сама пропадает из списка Android, когда мы её захватываем.
        if (settings.channelMode == 3 && (usbOpening || UsbAudio.active != null)) return
        devices = Devices.list(ctx)
        val d = Devices.resolve(ctx, settings.deviceKey)
        if (d.key != openedKey) openOutput(force = true)
    }

    fun openOutput(force: Boolean = false) {
        devices = Devices.list(ctx)
        val d = Devices.resolve(ctx, settings.deviceKey)
        if (settings.channelMode == 3) {
            val u = UsbAudio.findDevices(ctx).firstOrNull()
            if (u != null) {
                val key = "usbdirect:" + u.deviceName
                if (!force && key == openedKey && UsbAudio.active != null) return
                openedKey = key
                openUsbDirect(u, d)
                return
            }
        }
        if (!force && d.key == openedKey) return
        openedKey = d.key
        viewModelScope.launch(Dispatchers.Default) {
            val pos = settings.channelMode
            engine.open(d.info, d.channels, d.rate, settings.bufferBlocks, pos)
            try {
                java.io.File(ctx.filesDir, "diag.txt").writeText(
                    "device=${d.key} ch=${d.channels} rate=${d.rate} mode=$pos\n${engine.status}\n${engine.status.diag}\n")
            } catch (_: Exception) {}
            withContext(Dispatchers.Main) { status = engine.status; glitchWarmUntil = System.currentTimeMillis() + 2000 }
        }
    }

    @Volatile private var usbOpening = false
    private var lastUsbRetry = 0L

    private fun openUsbDirect(u: android.hardware.usb.UsbDevice, fallback: com.salych.playback.audio.OutDevice) {
        usbOpening = true
        UsbAudio.requestPermission(ctx, u) { ok ->
            viewModelScope.launch(Dispatchers.Default) {
                var err: String? = null
                if (ok) {
                    try {
                        engine.openUsb(ctx, u, 48000, settings.bufferBlocks)
                    } catch (e: Exception) {
                        err = e.message ?: e.toString()
                    }
                } else err = "Нет разрешения на доступ к ${u.productName}"
                if (err != null) {
                    engine.open(fallback.info, fallback.channels, fallback.rate, settings.bufferBlocks, 0)
                    engine.status = engine.status.copy(error = "Прямой USB: $err")
                }
                val st = UsbAudio.stats()
                try {
                    java.io.File(ctx.filesDir, "diag.txt").writeText(
                        "usbdirect ok=$ok err=$err stats=${st.joinToString()}\nmixer=${UsbAudio.mixerLog}\nraw=${UsbAudio.lastRaw}\n${engine.status}\n${engine.status.diag}\n")
                } catch (_: Exception) {}
                usbOpening = false
                withContext(Dispatchers.Main) { status = engine.status; glitchWarmUntil = System.currentTimeMillis() + 2000 }
            }
        }
    }

    /** Сколько выходов у открытой карты. */
    val outChannels: Int get() = status.channels

    // ---------- Сохранение ----------

    private fun changed(newLib: Library = lib) {
        lib = newLib
        pushMix()
        scheduleSave()
    }

    private fun scheduleSave() {
        saveJob?.cancel()
        saveJob = viewModelScope.launch(Dispatchers.IO) {
            delay(400)
            store.saveLibrary(lib)
            store.saveState(playlist, settings)
        }
    }

    private fun pushMix() {
        val tr = lib.tracks
        val anySolo = tr.any { it.solo }
        val gl = FloatArray(MAX_TRACKS)
        val gr = FloatArray(MAX_TRACKS)
        val oa = IntArray(MAX_TRACKS)
        val ob = IntArray(MAX_TRACKS) { -1 }
        tr.forEachIndexed { i, t ->
            val audible = !t.mute && (!anySolo || t.solo)
            val g = if (audible) Fader.gain(t.volume) else 0f
            gl[i] = g * minOf(1f, 1f - t.pan)
            gr[i] = g * minOf(1f, 1f + t.pan)
            oa[i] = t.output.first
            ob[i] = if (t.output.mono) -1 else t.output.first + 1
        }
        val mt = lib.metro
        val cue = lib.cue
        val cg = FloatArray(MAX_TRACKS)
        tr.forEachIndexed { i, t -> if (t.cue) cg[i] = Fader.gain(cue.volume) }
        engine.mix = MixParams(
            tr.size, gl, gr, oa, ob,
            cueGain = cg,
            cueA = cue.output.first,
            cueB = if (cue.output.mono) -1 else cue.output.first + 1,
            metroGain = if (mt.mute) 0f else Fader.gain(mt.volume),
            metroA = mt.output.first,
            metroB = if (mt.output.mono) -1 else mt.output.first + 1,
        )
        engine.metroEnabled = mt.inSong
    }

    // ---------- Треки ----------

    fun addTrack() {
        if (lib.tracks.size >= MAX_TRACKS) return
        val n = lib.tracks.size
        changed(lib.copy(tracks = lib.tracks + Track(name = "Track ${n + 1}", color = Palette.colors[(n * 3) % Palette.colors.size])))
    }

    fun removeTrack(id: String) {
        if (lib.tracks.size <= 1) return
        changed(lib.copy(tracks = lib.tracks.filter { it.id != id }, songs = lib.songs.map { it.copy(clips = it.clips - id) }))
        cleanup()
    }

    fun updateTrack(id: String, f: (Track) -> Track) {
        changed(lib.copy(tracks = lib.tracks.map { if (it.id == id) f(it) else it }))
    }

    fun moveTrack(id: String, delta: Int) {
        val i = lib.tracks.indexOfFirst { it.id == id }
        val j = i + delta
        if (i < 0 || j !in lib.tracks.indices) return
        val l = lib.tracks.toMutableList()
        l.add(j, l.removeAt(i))
        changed(lib.copy(tracks = l))
    }

    // ---------- Сцены (песни) ----------

    fun addSong(): String? {
        if (trialFull) { message = TRIAL_MSG; return null }
        val s = Song(title = "Song ${lib.songs.size + 1}")
        changed(lib.copy(songs = lib.songs + s))
        return s.id
    }

    fun song(id: String?) = lib.songs.firstOrNull { it.id == id }

    fun updateSong(id: String, f: (Song) -> Song) {
        changed(lib.copy(songs = lib.songs.map { if (it.id == id) f(it) else it }))
    }

    fun deleteSong(id: String) {
        if (play.sceneId == id) stop()
        changed(lib.copy(songs = lib.songs.filter { it.id != id }))
        playlist = playlist.copy(songIds = playlist.songIds.filter { it != id })
        cleanup()
    }

    fun moveSong(id: String, delta: Int) {
        val i = lib.songs.indexOfFirst { it.id == id }
        val j = i + delta
        if (i < 0 || j !in lib.songs.indices) return
        val l = lib.songs.toMutableList()
        l.add(j, l.removeAt(i))
        changed(lib.copy(songs = l))
    }

    fun importClips(songId: String, firstTrackId: String, uris: List<Uri>) {
        if (uris.isEmpty() || importing != null) return
        viewModelScope.launch {
            val start = lib.tracks.indexOfFirst { it.id == firstTrackId }.coerceAtLeast(0)
            for ((k, uri) in uris.withIndex()) {
                val track = lib.tracks.getOrNull(start + k) ?: break
                val label = Decoder.displayName(ctx, uri)
                importing = ImportJob(label, 0f)
                try {
                    val clip = withContext(Dispatchers.IO) {
                        Decoder.decode(ctx, uri, store.audioDir) { p -> importing = ImportJob(label, p) }
                    }
                    updateSong(songId) { s ->
                        val title = if (s.title.startsWith("Song ") && s.clips.isEmpty()) clip.name else s.title
                        // Темп из имени файла («(115 Bpm)», «_124_») — для пустой сцены сразу темп и исходный темп.
                        val nameBpm = if (s.clips.isEmpty()) bpmFromName(clip.name) else null
                        s.copy(title = title, clips = s.clips + (track.id to clip),
                            bpm = nameBpm ?: s.bpm, origBpm = nameBpm ?: s.origBpm)
                    }
                } catch (e: Exception) {
                    message = "$label: ${e.message}"
                }
            }
            importing = null
            if (song(songId)?.warped == true) scheduleWarp(songId, immediate = true)
            cleanup()
        }
    }

    fun removeClip(songId: String, trackId: String) {
        updateSong(songId) { it.copy(clips = it.clips - trackId) }
        cleanup()
    }

    // ---------- Начало и конец клипов ----------

    /**
     * Сдвинуть флажок начала ([start]) или конца ([end]) клипа трека [trackId], сек от начала файла.
     * При синхронизации сцены флажки всех треков сдвигаются на ту же величину.
     */
    fun setTrim(songId: String, trackId: String, start: Double? = null, end: Double? = null) = updateSong(songId) { s ->
        val c = s.clips[trackId] ?: return@updateSong s
        if (!s.syncTrim || s.clips.size < 2) {
            return@updateSong s.copy(clips = s.clips + (trackId to c.withTrim(start ?: c.startSec, end ?: c.endEff)))
        }
        var lo = Double.NEGATIVE_INFINITY
        var hi = Double.POSITIVE_INFINITY
        val d0: Double
        if (start != null) {
            d0 = start - c.startSec
            for (o in s.clips.values) { lo = maxOf(lo, -o.startSec); hi = minOf(hi, o.endEff - MIN_CLIP_SEC - o.startSec) }
        } else {
            d0 = (end ?: c.endEff) - c.endEff
            for (o in s.clips.values) { lo = maxOf(lo, o.startSec + MIN_CLIP_SEC - o.endEff); hi = minOf(hi, o.fullSeconds - o.endEff) }
        }
        val d = if (lo > hi) 0.0 else d0.coerceIn(lo, hi)
        s.copy(clips = s.clips.mapValues { (_, o) ->
            if (start != null) o.withTrim(o.startSec + d, o.endEff) else o.withTrim(o.startSec, o.endEff + d)
        })
    }

    // ---------- Варпинг ----------

    /** Прогресс пересчёта сцены 0..1 (нет ключа — готово или не нужно). */
    val warpProgress = androidx.compose.runtime.mutableStateMapOf<String, Float>()
    private val warpQueue = kotlinx.coroutines.channels.Channel<String>(kotlinx.coroutines.channels.Channel.UNLIMITED)
    private var warpDebounce: Job? = null

    // Отдельный init после полей варпа: блоки init и поля инициализируются по порядку в файле.
    init {
        viewModelScope.launch { warpWorker() }
        lib.songs.filter { it.warped }.forEach { s -> warpQueue.trySend(s.id) }
    }

    /** Готов ли пересчитанный звук всех клипов сцены. */
    fun warpReady(s: Song): Boolean = !s.warped || s.clips.values.all { c -> s.warpFile(c)?.let { store.audioFile(it).exists() } ?: true }

    /** Аудио клипа для запуска: пересчитанный файл (если варп) и обрезка по флажкам. */
    private fun clipFor(s: Song, c: Clip): ClipData? {
        val wf = s.warpFile(c)
        if (wf != null && store.audioFile(wf).exists()) {
            val d = cache.get(wf, c.channels, c.sampleRate) ?: return null
            val r = s.timeRatio
            val from = (c.startSec * r * c.sampleRate).toLong()
            val to = (c.endEff * r * c.sampleRate).toLong()
            return d.slice(from, to)
        }
        if (wf != null) message = "«${s.title}»: пересчёт ещё идёт — сейчас исходный темп, переключится сам"
        return cache.get(c.file, c.channels, c.sampleRate)?.slice(c.startFrame, c.endFrame)
    }

    /** Поставить сцену в очередь на пересчёт (с задержкой, пока крутят темп). */
    fun scheduleWarp(id: String, immediate: Boolean = false) {
        warpDebounce?.cancel()
        warpDebounce = viewModelScope.launch {
            if (!immediate) delay(800)
            warpQueue.send(id)
        }
    }

    private suspend fun warpWorker() {
        for (id in warpQueue) {
            val s = song(id) ?: continue
            if (warpReady(s)) { warpProgress.remove(id); syncPlaying(id); cleanup(); continue }
            val clips = s.clips.values.toList()
            warpProgress[id] = 0f
            val ok = withContext(Dispatchers.Default) {
                var good = true
                clips.forEachIndexed { k, c ->
                    val name = s.warpFile(c) ?: return@forEachIndexed
                    val out = store.audioFile(name)
                    if (out.exists()) return@forEachIndexed
                    val tmp = store.audioFile("$name.tmp")
                    val n = Warp.render(store.audioFile(c.file), tmp, c.channels, c.sampleRate, s.timeRatio, s.transpose.toDouble()) { p ->
                        warpProgress[id] = (k + p) / clips.size
                        // отменяем, если темп/тон уже снова поменяли
                        song(id)?.warpFile(c) == name
                    }
                    if (n > 0 && tmp.renameTo(out)) Unit else { tmp.delete(); good = false }
                }
                good
            }
            warpProgress.remove(id)
            val now = song(id)
            if (now != null && !warpReady(now)) warpQueue.send(id)   // настройки поменялись, пока считали
            else if (!ok) message = "«${s.title}»: не удалось пересчитать аудио"
            else syncPlaying(id)
            cleanup()
        }
    }

    /** Что сейчас загружено в играющую сцену: растяжение и тон. */
    private var playingKey = "1.0|0"
    private var playingRatio = 1.0

    /** Во сколько раз растянуто звучащее аудио сцены (для перевода секунд исходника в секунды песни). */
    fun ratioFor(s: Song): Double = when {
        play.sceneId == s.id -> playingRatio
        warpReady(s) -> s.timeRatio
        else -> 1.0
    }
    private fun warpKey(s: Song) = if (s.warped) "${s.timeRatio}|${s.transpose}" else "1.0|0"

    /** Играющая сцена переходит на актуальный темп/тон (когда пересчёт готов). */
    private fun syncPlaying(id: String) {
        val s = song(id) ?: return
        if (engine.playingScene != id || !warpReady(s)) return
        val key = warpKey(s)
        if (key == playingKey) {
            engine.setTempo(Tempo(s.bpm, s.sigNum, s.sigDen))
            return
        }
        val arr = arrayOfNulls<ClipData>(MAX_TRACKS)
        lib.tracks.forEachIndexed { i, t -> s.clips[t.id]?.let { c -> arr[i] = clipFor(s, c) } }
        val ratio = if (s.warped) s.timeRatio else 1.0
        engine.swap(id, arr, ratio / playingRatio, Tempo(s.bpm, s.sigNum, s.sigDen))
        playingKey = key
        playingRatio = ratio
        if (settings.linkEnabled && settings.linkSendTempo) LinkBridge.setTempo(s.bpm)
    }

    /** Варпинг сцены: [follow] — аудио следует темпу сцены; [origBpm] — исходный темп; [transpose] — полутоны. */
    fun setWarp(id: String, follow: Boolean? = null, origBpm: Double? = null, transpose: Int? = null) {
        updateSong(id) { s ->
            var o = s.origBpm
            val f = follow ?: s.followTempo
            if (follow == true) o = s.bpm          // включили: аудио сейчас в темпе сцены
            if (follow == false) o = 0.0
            if (origBpm != null && f) o = origBpm.coerceIn(20.0, 999.0)
            s.copy(origBpm = o, followTempo = f, transpose = (transpose ?: s.transpose).coerceIn(-12, 12))
        }
        scheduleWarp(id)
    }

    /** Громкости клипов сцены по номеру трека. */
    private fun clipGains(s: Song) = FloatArray(MAX_TRACKS) { i -> lib.tracks.getOrNull(i)?.let { s.clips[it.id]?.gain } ?: 1f }

    /**
     * Громкость клипа, дБ. При синхронизации сцены громкости всех клипов меняются на ту же величину.
     */
    fun setClipGain(songId: String, trackId: String, db: Double) {
        updateSong(songId) { s ->
            val c = s.clips[trackId] ?: return@updateSong s
            if (!s.syncTrim || s.clips.size < 2) {
                return@updateSong s.copy(clips = s.clips + (trackId to c.copy(gainDb = db.coerceIn(CLIP_DB_MIN, CLIP_DB_MAX))))
            }
            var lo = Double.NEGATIVE_INFINITY
            var hi = Double.POSITIVE_INFINITY
            for (o in s.clips.values) { lo = maxOf(lo, CLIP_DB_MIN - o.gainDb); hi = minOf(hi, CLIP_DB_MAX - o.gainDb) }
            val d = (db - c.gainDb).coerceIn(minOf(lo, 0.0), maxOf(hi, 0.0))
            s.copy(clips = s.clips.mapValues { (_, o) -> o.copy(gainDb = (o.gainDb + d).coerceIn(CLIP_DB_MIN, CLIP_DB_MAX)) })
        }
        song(songId)?.let { if (play.sceneId == it.id) engine.setClipGains(it.id, clipGains(it)) }
    }

    /** Вернуть клипу весь файл (с синхронизацией — всем клипам сцены). */
    fun resetTrim(songId: String, trackId: String) = updateSong(songId) { s ->
        if (s.syncTrim) s.copy(clips = s.clips.mapValues { it.value.copy(startSec = 0.0, endSec = 0.0) })
        else s.copy(clips = s.clips.mapValues { (k, o) -> if (k == trackId) o.copy(startSec = 0.0, endSec = 0.0) else o })
    }

    /** Аудио клипа для рисования волны в увеличении. */
    fun clipData(c: Clip): ClipData? = cache.get(c.file, c.channels, c.sampleRate)

    /** Пики волны для рисования: [file] → массив 0..1. */
    val peaks = androidx.compose.runtime.mutableStateMapOf<String, FloatArray>()
    private val peaksLoading = mutableSetOf<String>()

    fun requestPeaks(c: Clip) {
        if (peaks.containsKey(c.file) || !peaksLoading.add(c.file)) return
        viewModelScope.launch(Dispatchers.Default) {
            val d = cache.get(c.file, c.channels, c.sampleRate)
            val n = 800
            val out = FloatArray(n)
            if (d != null && d.frames > 0) {
                val b = d.buf
                val ch = d.channels
                for (k in 0 until n) {
                    val a = d.frames * k / n
                    val e = (d.frames * (k + 1) / n).coerceAtLeast(a + 1)
                    val stride = ((e - a) / 64).coerceAtLeast(1)
                    var mx = 0
                    var f = a
                    while (f < e) {
                        val i = (f * ch).toInt()
                        val v = Math.abs(b.get(i).toInt())
                        if (v > mx) mx = v
                        if (ch > 1) { val r = Math.abs(b.get(i + 1).toInt()); if (r > mx) mx = r }
                        f += stride
                    }
                    out[k] = mx / 32768f
                }
            }
            withContext(Dispatchers.Main) { peaks[c.file] = out; peaksLoading.remove(c.file) }
        }
    }

    private fun bpmFromName(name: String): Double? {
        Regex("(\\d{2,3}(?:[.,]\\d+)?)\\s*bpm", RegexOption.IGNORE_CASE).find(name)?.let {
            it.groupValues[1].replace(',', '.').toDoubleOrNull()?.takeIf { v -> v in 40.0..250.0 }?.let { v -> return v }
        }
        Regex("(?:^|[_\\s-])(\\d{2,3})(?=[_\\s-]|$)").findAll(name).forEach {
            it.groupValues[1].toDoubleOrNull()?.takeIf { v -> v in 60.0..200.0 }?.let { v -> return v }
        }
        return null
    }

    private fun cleanup() {
        val l = lib
        viewModelScope.launch(Dispatchers.IO) {
            delay(500)
            store.cleanupAudio(l)
        }
    }

    // ---------- Воспроизведение ----------

    /** Точная позиция для плавной прокрутки волны (не ждёт тикера). */
    fun livePos(): Double = engine.positionSec

    var startPoint by mutableStateOf<StartPoint?>(null); private set

    /** В пробной версии песен уже максимум. */
    val trialFull: Boolean get() = MAX_SONGS > 0 && lib.songs.size >= MAX_SONGS

    /** Отладка: переключить вкладку (0 LIVE, 1 STAGE, 2 PLAYLIST, 3 ⚙). */
    var debugTab by mutableStateOf<Int?>(null)
    /** Отладка/запись уроков: "scene:N", "trim:N", "close", "scroll:PX". */
    var debugUi by mutableStateOf<String?>(null)

    /** Запуск песни с начала (кнопки сцен). */
    fun launch(songId: String) = launchAt(songId, 0.0)

    /** Запуск песни с места [origSec] (секунды исходного аудио). */
    fun launchAt(songId: String, origSec: Double) {
        val s = song(songId) ?: return
        if (MAX_SONGS > 0 && lib.songs.indexOfFirst { it.id == songId } >= MAX_SONGS) { message = TRIAL_MSG; return }
        startPoint = null
        val arr = arrayOfNulls<ClipData>(MAX_TRACKS)
        lib.tracks.forEachIndexed { i, t ->
            s.clips[t.id]?.let { c -> arr[i] = clipFor(s, c) }
        }
        // Пересчёт ещё не готов — играем исходник, и метроном в исходном темпе, чтобы совпадали.
        val ready = warpReady(s)
        val bpm = if (!ready && s.timeRatio != 1.0) s.origBpm else s.bpm
        playingKey = if (ready) warpKey(s) else "1.0|0"
        playingRatio = if (ready) s.timeRatio else 1.0
        if (settings.linkEnabled && settings.linkSendTempo) LinkBridge.setTempo(bpm)
        val mt = lib.metro
        // Без ожидания такта: сцена стартует сразу.
        engine.launch(s.id, arr, false,
            Tempo(bpm, s.sigNum, s.sigDen), mt.countInBars, clipGains(s), origSec.coerceAtLeast(0.0) * playingRatio)
        PlaybackService.start(ctx)
        warm(nextAfter(s.id))
    }

    // ---------- Метроном ----------

    fun updateMetro(f: (Metronome) -> Metronome) = changed(lib.copy(metro = f(lib.metro)))
    fun updateCue(f: (CueBus) -> CueBus) = changed(lib.copy(cue = f(lib.cue)))

    /** Сцена, чей темп показывает и меняет канал CLICK: играющая, ждущая, последняя или первая. */
    val focusScene: Song?
        get() = song(play.sceneId) ?: song(play.pendingId) ?: song(lastScene) ?: lib.songs.firstOrNull()

    /** Темп/размер сцены. Если она играет — метроном и Link меняются сразу. */
    fun setSceneTempo(id: String, bpm: Double? = null, sig: Pair<Int, Int>? = null) {
        updateSong(id) { s ->
            // Первая смена темпа: запоминаем, в каком темпе записано аудио.
            val o = if (bpm != null && s.followTempo && s.origBpm <= 0 && s.clips.isNotEmpty()) s.bpm else s.origBpm
            s.copy(bpm = bpm ?: s.bpm, sigNum = sig?.first ?: s.sigNum, sigDen = sig?.second ?: s.sigDen, origBpm = o)
        }
        val s = song(id) ?: return
        if (bpm != null && s.followTempo && s.origBpm > 0) {
            // Темп аудио: метроном перейдёт вместе с музыкой, когда пересчёт будет готов.
            scheduleWarp(id)
            if (play.sceneId == id && sig != null) engine.setTempo(Tempo(engine.currentBpm, s.sigNum, s.sigDen))
            return
        }
        if (play.sceneId == id) {
            engine.setTempo(Tempo(s.bpm, s.sigNum, s.sigDen))
            if (bpm != null && settings.linkEnabled && settings.linkSendTempo) LinkBridge.setTempo(s.bpm)
        }
    }

    /** Замер скорости варпа: клипы сцены [index] → временные файлы (темп 90%, +2 полутона), результат в files/warp.txt. */
    fun debugWarpBench(index: Int) {
        val s = lib.songs.getOrNull(index) ?: return
        viewModelScope.launch(Dispatchers.Default) {
            val sb = StringBuilder()
            for (c in s.clips.values) {
                val tmp = java.io.File(ctx.cacheDir, "bench.pcm")
                val t0 = System.nanoTime()
                val n = Warp.render(store.audioFile(c.file), tmp, c.channels, c.sampleRate, 1.0 / 0.9, 2.0, null)
                val ms = (System.nanoTime() - t0) / 1_000_000
                sb.append("${c.name}: ${"%.1f".format(c.fullSeconds)} с аудио, ${c.channels} кан → ${ms} мс, кадров $n (ожидалось ${(c.frames / 0.9).toLong()})\n")
                tmp.delete()
            }
            java.io.File(ctx.filesDir, "warp.txt").writeText(sb.toString())
        }
    }

    fun debugStatus(): String = "scene=${engine.playingScene} pos=${"%.2f".format(engine.positionSec)} metroBpm=${engine.currentBpm} " +
        "beat=${engine.metroBeat} key=$playingKey ratio=$playingRatio warp=${warpProgress.toMap()} " +
        "meters=" + engine.meters.take(4).joinToString(",") { "%.3f".format(it) } + "\n"

    fun debugLaunch(index: Int) {
        val s = lib.songs.getOrNull(index) ?: return
        launch(s.id)
        viewModelScope.launch(Dispatchers.IO) {
            val sb = StringBuilder()
            repeat(6) {
                delay(1000)
                sb.append("t=${"%.1f".format(engine.positionSec)} scene=${engine.playingScene} beat=${engine.metroBeat} ")
                sb.append("meters=" + engine.meters.joinToString(",") { "%.3f".format(it) })
                sb.append(" status=${engine.status}\n")
            }
            java.io.File(ctx.filesDir, "debug.txt").writeText(sb.toString())
            withContext(Dispatchers.Main) { stop() }
        }
    }

    // ---------- Пауза, переходы, локаторы (STAGE) ----------

    /** Пауза на начале следующего такта; на паузе — продолжить с того же такта. */
    fun pauseToggle(focusId: String?) {
        val sc = play.sceneId
        if (sc != null) { engine.pause(sc); return }
        val sp = startPoint
        if (sp != null && song(sp.songId) != null) launchAt(sp.songId, sp.sec)
        else focusId?.let { launch(it) }
    }

    /** Перейти к месту [origSec] песни [songId]: если играет — на начале следующего такта, иначе — запомнить точку старта. */
    fun jumpTo(songId: String, origSec: Double) {
        val s = song(songId) ?: return
        val t = origSec.coerceIn(0.0, (s.secondsOrig - 0.05).coerceAtLeast(0.0))
        if (play.sceneId == songId) engine.seek(songId, t * playingRatio, quantized = true)
        else startPoint = StartPoint(songId, t, startPoint?.let { it.paused && it.songId == songId } ?: false)
    }

    /** Отменить переход в ожидании (на играющей сцене). */
    fun cancelJump() = engine.cancelSeek()

    fun addLocator(songId: String, origSec: Double) = updateSong(songId) { s ->
        val bar = s.barSecOrig
        val t = (Math.round(origSec / bar) * bar).coerceIn(0.0, s.secondsOrig)
        if (s.locators.any { Math.abs(it.sec - t) < bar * 0.25 }) s
        else s.copy(locators = (s.locators + Locator(name = "Локатор ${s.locators.size + 1}", sec = t)).sortedBy { it.sec })
    }

    fun renameLocator(songId: String, id: String, name: String) = updateSong(songId) { s ->
        s.copy(locators = s.locators.map { if (it.id == id) it.copy(name = name.ifBlank { it.name }) else it })
    }

    fun moveLocator(songId: String, id: String, origSec: Double) = updateSong(songId) { s ->
        s.copy(locators = s.locators.map { if (it.id == id) it.copy(sec = origSec.coerceIn(0.0, s.secondsOrig)) else it }.sortedBy { it.sec })
    }

    fun deleteLocator(songId: String, id: String) = updateSong(songId) { s -> s.copy(locators = s.locators.filter { it.id != id }) }

    /** Волна всей сцены для STAGE: максимум по клипам, [WAVE_RATE] точек на секунду исходного аудио. */
    val sceneWaves = androidx.compose.runtime.mutableStateMapOf<String, FloatArray>()
    private val sceneWaveKeys = mutableMapOf<String, String>()

    fun requestSceneWave(s: Song) {
        val key = s.clips.values.joinToString("|") { "${it.file}:${it.startSec}:${it.endSec}" }
        if (sceneWaveKeys[s.id] == key) return
        sceneWaveKeys[s.id] = key
        val clips = s.clips.values.toList()
        viewModelScope.launch(Dispatchers.Default) {
            val n = (s.secondsOrig * WAVE_RATE).toInt().coerceAtLeast(1)
            val out = FloatArray(n)
            for (c in clips) {
                val d = cache.get(c.file, c.channels, c.sampleRate)?.slice(c.startFrame, c.endFrame) ?: continue
                val b = d.buf
                val ch = d.channels
                val per = d.rate.toDouble() / WAVE_RATE
                for (k in 0 until n) {
                    val a = (k * per).toLong()
                    if (a >= d.frames) break
                    val e = ((k + 1) * per).toLong().coerceAtMost(d.frames).coerceAtLeast(a + 1)
                    val stride = ((e - a) / 48).coerceAtLeast(1)
                    var mx = 0
                    var f = a
                    while (f < e) {
                        val i = (f * ch).toInt()
                        val v = Math.abs(b.get(i).toInt())
                        if (v > mx) mx = v
                        if (ch > 1) { val rr = Math.abs(b.get(i + 1).toInt()); if (rr > mx) mx = rr }
                        f += stride
                    }
                    val v = mx / 32768f
                    if (v > out[k]) out[k] = v
                }
            }
            withContext(Dispatchers.Main) { if (sceneWaveKeys[s.id] == key) sceneWaves[s.id] = out }
        }
    }

    fun stop() {
        startPoint = null
        engine.stop()
        if (settings.linkEnabled && settings.linkStartStop) LinkBridge.setPlaying(false)
    }

    /** Порядок для Stage: плейлист, а если он пуст — все песни. */
    val stageOrder: List<Song>
        get() = if (playlist.songIds.isEmpty()) lib.songs else playlist.songIds.mapNotNull { song(it) }

    fun nextAfter(id: String?): Song? {
        val order = stageOrder
        if (order.isEmpty()) return null
        val i = order.indexOfFirst { it.id == id }
        return if (i < 0) order.first() else order.getOrNull(i + 1)
    }

    /** Песня, которая сейчас «в фокусе» (играет, ждёт или играла последней). */
    var lastScene by mutableStateOf<String?>(null); private set

    fun launchNext() {
        nextAfter(play.pendingId ?: play.sceneId ?: lastScene)?.let { launch(it.id) }
    }

    private fun warm(s: Song?) {
        s ?: return
        viewModelScope.launch(Dispatchers.IO) { s.clips.values.forEach { cache.warm(it.file, it.channels, it.sampleRate) } }
    }

    private suspend fun ticker() {
        var prevScene: String? = null
        while (currentCoroutineContextActive()) {
            val sc = engine.playingScene
            val pend = engine.pendingScene
            val pos = engine.positionSec
            if (sc != play.sceneId || pend != play.pendingId || engine.metroBeat != play.beat ||
                engine.countingIn != play.countingIn || (sc != null && kotlin.math.abs(pos - play.posSec) > 0.09) ||
                engine.pausePending != play.pausePending || engine.seekTargetSec != play.seekTarget) {
                play = PlayInfo(sc, pend, pos, engine.metroBeat, engine.countingIn, engine.pausePending, engine.seekTargetSec)
            }
            // Встали на паузу на конце такта — запоминаем, откуда продолжить.
            val ps = engine.pausedScene
            if (ps != null && sc == null && startPoint == null && prevScene == ps) {
                startPoint = StartPoint(ps, engine.pausedSec / playingRatio, paused = true)
            }
            if (sc != null) lastScene = sc
            if (++glitchTick % 12 == 0) pollGlitches()   // ~2 раза в секунду
            if (sc != prevScene && settings.linkEnabled && settings.linkStartStop) {
                if (sc != null && prevScene == null) LinkBridge.setPlaying(true)
                if (sc == null && pend == null) LinkBridge.setPlaying(false)
            }
            prevScene = sc
            if (sc == null && pend == null && meters.all { it == 0f }) {
                // тишина — не трогаем состояние
            } else {
                meters = engine.meters.copyOf()
            }
            if (settings.linkEnabled) {
                val p = LinkBridge.peers()
                if (p != linkPeers) linkPeers = p
                val t = LinkBridge.tempo()
                if (kotlin.math.abs(t - linkTempo) > 0.01) linkTempo = t
            }
            if (status != engine.status) status = engine.status
            val now = System.currentTimeMillis()
            if (engine.usbFailed && !usbOpening && now - lastUsbRetry > 3000) {
                // Поток USB упал (карту отключили или она перестала принимать звук) — переоткрываем не в главном потоке.
                lastUsbRetry = now
                usbOpening = true
                viewModelScope.launch(Dispatchers.Default) {
                    engine.close()
                    withContext(Dispatchers.Main) { usbOpening = false; openedKey = null; openOutput(force = true) }
                }
            }
            delay(40)
        }
    }

    private suspend fun currentCoroutineContextActive() = kotlin.coroutines.coroutineContext.isActive

    // ---------- Плейлист ----------

    private fun applyPlaylist(p: Playlist) {
        playlist = p
        scheduleSave()
    }

    fun addToPlaylist(songId: String) = applyPlaylist(playlist.copy(songIds = playlist.songIds + songId))
    fun removeFromPlaylist(index: Int) =
        applyPlaylist(playlist.copy(songIds = playlist.songIds.filterIndexed { i, _ -> i != index }))

    fun movePlaylist(from: Int, to: Int) {
        val l = playlist.songIds.toMutableList()
        if (from !in l.indices || to !in l.indices) return
        l.add(to, l.removeAt(from))
        applyPlaylist(playlist.copy(songIds = l))
    }

    fun newPlaylist(name: String) = applyPlaylist(Playlist(name.ifBlank { "Setlist" }, emptyList()))

    fun savePlaylist(name: String) {
        val p = playlist.copy(name = name.ifBlank { playlist.name })
        applyPlaylist(p)
        viewModelScope.launch(Dispatchers.IO) {
            store.savePlaylist(p)
            val l = store.savedPlaylists()
            withContext(Dispatchers.Main) { savedLists = l; message = "Сохранено: ${p.name}" }
        }
    }

    fun loadPlaylist(name: String) {
        val p = store.loadPlaylist(name) ?: return
        val missing = p.songIds.count { id -> lib.songs.none { it.id == id } }
        applyPlaylist(p.copy(songIds = p.songIds.filter { id -> lib.songs.any { it.id == id } }))
        if (missing > 0) message = "Не найдено песен: $missing"
    }

    fun deletePlaylist(name: String) {
        store.deletePlaylist(name)
        savedLists = store.savedPlaylists()
    }

    // ---------- Настройки ----------

    fun updateSettings(f: (Settings) -> Settings) {
        val old = settings
        val s = f(old)
        settings = s
        engine.linkOffsetMs = s.linkOffsetMs
        engine.autoStop = s.autoStop
        if (s.linkEnabled != old.linkEnabled) LinkBridge.setEnabled(ctx, s.linkEnabled)
        if (s.linkStartStop != old.linkStartStop) LinkBridge.setStartStopSync(s.linkStartStop)
        if (s.deviceKey != old.deviceKey || s.bufferBlocks != old.bufferBlocks || s.channelMode != old.channelMode) openOutput(force = true)
        scheduleSave()
    }

    fun testOutput(channel: Int) = engine.testOutput(channel)

    fun setTrackOutput(id: String, o: Output) = updateTrack(id) { it.copy(output = o) }
}
