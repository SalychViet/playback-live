package com.salych.playback.data

import org.json.JSONArray
import org.json.JSONObject
import java.util.UUID

const val MAX_TRACKS = 8
const val MIN_TRACKS = 1

fun newId(): String = UUID.randomUUID().toString().substring(0, 8)

/**
 * Куда идёт трек: стерео-пара (first, first+1) или один моно-канал first.
 * Каналы считаются с 0; на экране — с 1.
 */
data class Output(val first: Int, val mono: Boolean) {
    val label: String get() = if (mono) "${first + 1}" else "${first + 1}-${first + 2}"
    /** Последний занятый канал (с 0). */
    val last: Int get() = if (mono) first else first + 1

    fun encode() = label

    companion object {
        val MAIN = Output(0, false)

        fun decode(s: String?): Output {
            if (s.isNullOrBlank()) return MAIN
            val parts = s.split("-")
            val a = parts[0].toIntOrNull() ?: return MAIN
            return if (parts.size == 1) Output(a - 1, true) else Output(a - 1, false)
        }

        /** Все варианты для карты с [channels] выходами. */
        fun options(channels: Int): List<Output> {
            val n = channels.coerceAtLeast(2)
            val pairs = (0 until n - 1 step 2).map { Output(it, false) }
            val monos = (0 until n).map { Output(it, true) }
            return pairs + monos
        }
    }
}

data class Track(
    val id: String = newId(),
    val name: String,
    val color: Int,
    /** Положение фейдера 0..1 (0.85 = 0 дБ). */
    val volume: Float = Fader.UNITY,
    val pan: Float = 0f,
    val mute: Boolean = false,
    val solo: Boolean = false,
    val output: Output = Output.MAIN,
    /** Трек слышен и на выходе CUE (наушники). */
    val cue: Boolean = false,
) {
    fun toJson() = JSONObject()
        .put("id", id).put("name", name).put("color", color)
        .put("volume", volume.toDouble()).put("pan", pan.toDouble())
        .put("mute", mute).put("solo", solo).put("output", output.encode()).put("cue", cue)

    companion object {
        fun fromJson(o: JSONObject) = Track(
            id = o.optString("id", newId()),
            name = o.optString("name", "Track"),
            color = o.optInt("color", Palette.colors[0]),
            volume = o.optDouble("volume", Fader.UNITY.toDouble()).toFloat(),
            pan = o.optDouble("pan", 0.0).toFloat(),
            mute = o.optBoolean("mute"),
            solo = o.optBoolean("solo"),
            output = Output.decode(o.optString("output")),
            cue = o.optBoolean("cue"),
        )
    }
}

/** Выход для наушников: на него идут треки с включённым CUE. */
data class CueBus(
    val output: Output = Output(2, false),
    val volume: Float = Fader.UNITY,
) {
    fun toJson() = JSONObject().put("output", output.encode()).put("volume", volume.toDouble())

    companion object {
        fun fromJson(o: JSONObject?) = if (o == null) CueBus() else CueBus(
            output = Output.decode(o.optString("output", "3-4")),
            volume = o.optDouble("volume", Fader.UNITY.toDouble()).toFloat(),
        )
    }
}

const val MIN_CLIP_SEC = 0.1
const val CLIP_DB_MIN = -30.0
const val CLIP_DB_MAX = 12.0

/** Аудиофайл, перекодированный в 16-bit PCM (файл [file] в папке audio/). */
data class Clip(
    val id: String = newId(),
    val name: String,
    val file: String,
    val channels: Int,
    val sampleRate: Int,
    val frames: Long,
    /** Начало воспроизведения в файле, сек. */
    val startSec: Double = 0.0,
    /** Конец воспроизведения в файле, сек; 0 — до конца файла. */
    val endSec: Double = 0.0,
    /** Громкость клипа, дБ. */
    val gainDb: Double = 0.0,
) {
    val gain: Float get() = Math.pow(10.0, gainDb / 20.0).toFloat()

    /** Длина всего файла, сек. */
    val fullSeconds: Double get() = frames.toDouble() / sampleRate
    /** Конец с учётом «до конца файла». */
    val endEff: Double get() = if (endSec <= 0.0 || endSec > fullSeconds) fullSeconds else endSec
    /** Сколько звучит (между флажками начала и конца). */
    val seconds: Double get() = (endEff - startSec).coerceAtLeast(0.0)
    val startFrame: Long get() = (startSec * sampleRate).toLong().coerceIn(0L, frames)
    val endFrame: Long get() = (endEff * sampleRate).toLong().coerceIn(startFrame, frames)
    val trimmed: Boolean get() = startSec > 0.0 || endEff < fullSeconds

    /** Новые начало/конец с проверкой границ (минимум [MIN_CLIP_SEC] звука). */
    fun withTrim(start: Double, end: Double): Clip {
        val full = fullSeconds
        val s = start.coerceIn(0.0, (full - MIN_CLIP_SEC).coerceAtLeast(0.0))
        val e = end.coerceIn((s + MIN_CLIP_SEC).coerceAtMost(full), full)
        return copy(startSec = s, endSec = if (e >= full - 1e-6) 0.0 else e)
    }

    fun toJson() = JSONObject()
        .put("id", id).put("name", name).put("file", file)
        .put("channels", channels).put("sampleRate", sampleRate).put("frames", frames)
        .put("startSec", startSec).put("endSec", endSec).put("gainDb", gainDb)

    companion object {
        fun fromJson(o: JSONObject) = Clip(
            id = o.optString("id", newId()),
            name = o.optString("name"),
            file = o.getString("file"),
            channels = o.optInt("channels", 2),
            sampleRate = o.optInt("sampleRate", 48000),
            frames = o.optLong("frames"),
            startSec = o.optDouble("startSec", 0.0),
            endSec = o.optDouble("endSec", 0.0),
            gainDb = o.optDouble("gainDb", 0.0).coerceIn(CLIP_DB_MIN, CLIP_DB_MAX),
        )
    }
}

/** Локатор (как в Ableton): метка в песне. [sec] — секунды исходного аудио от флажка начала (без варпа). */
data class Locator(val id: String = newId(), val name: String, val sec: Double) {
    fun toJson() = JSONObject().put("id", id).put("name", name).put("sec", sec)

    companion object {
        fun fromJson(o: JSONObject) = Locator(o.optString("id", newId()), o.optString("name", "Локатор"), o.optDouble("sec", 0.0).coerceAtLeast(0.0))
    }
}

/** Сцена = песня: строка в Live, кнопка в Stage. */
data class Song(
    val id: String = newId(),
    val title: String,
    val artist: String = "",
    val bpm: Double = 120.0,
    /** Размер такта, например 4/4, 3/4, 6/8. */
    val sigNum: Int = 4,
    val sigDen: Int = 4,
    /** trackId -> clip */
    val clips: Map<String, Clip> = emptyMap(),
    /** Синхронизация: флажки начала (и конца) всех треков сцены двигаются вместе. */
    val syncTrim: Boolean = true,
    /** Варпинг: исходный темп аудиофайлов; 0 — ещё не задан (запомнится при первой смене темпа). */
    val origBpm: Double = 0.0,
    /** Аудио следует темпу сцены (по умолчанию да). */
    val followTempo: Boolean = true,
    /** Варпинг: сдвиг тона в полутонах (без смены темпа). */
    val transpose: Int = 0,
    /** Локаторы песни, по возрастанию времени. */
    val locators: List<Locator> = emptyList(),
) {
    /** Длина такта в секундах исходного аудио (не зависит от варпа). */
    val barSecOrig: Double get() = 60.0 * 4.0 * sigNum / (sigDen * bpm.coerceAtLeast(1.0) * timeRatio)
    /** Длина песни в секундах исходного аудио. */
    val secondsOrig: Double get() = clips.values.maxOfOrNull { it.seconds } ?: 0.0

    /** Во сколько раз длиннее звучит аудио (исходный темп / темп сцены). */
    val timeRatio: Double get() = if (followTempo && origBpm > 0) origBpm / bpm.coerceAtLeast(1.0) else 1.0
    /** Нужен пересчёт аудио (темп отличается от исходного или есть сдвиг тона). */
    val warped: Boolean get() = Math.abs(timeRatio - 1.0) > 1e-4 || transpose != 0
    /** Имя готового файла клипа для текущего темпа и тона (или null, если варп не нужен). */
    fun warpFile(c: Clip): String? = if (!warped) null
        else c.file.substringBeforeLast('.') + "_w" + Math.round(timeRatio * 100000) + "_t" + transpose + ".pcm"
    val seconds: Double get() = (clips.values.maxOfOrNull { it.seconds } ?: 0.0) * timeRatio
    val sig: String get() = "$sigNum/$sigDen"

    fun toJson(): JSONObject {
        val c = JSONObject()
        clips.forEach { (k, v) -> c.put(k, v.toJson()) }
        return JSONObject().put("id", id).put("title", title).put("artist", artist)
            .put("bpm", bpm).put("sigNum", sigNum).put("sigDen", sigDen).put("clips", c).put("syncTrim", syncTrim)
            .put("origBpm", origBpm).put("transpose", transpose).put("followTempo", followTempo)
            .put("locators", JSONArray(locators.map { it.toJson() }))
    }

    companion object {
        fun fromJson(o: JSONObject): Song {
            val c = o.optJSONObject("clips") ?: JSONObject()
            val clips = c.keys().asSequence().associateWith { Clip.fromJson(c.getJSONObject(it)) }
            return Song(
                id = o.optString("id", newId()),
                title = o.optString("title"),
                artist = o.optString("artist"),
                bpm = o.optDouble("bpm", 120.0),
                sigNum = o.optInt("sigNum", 4).coerceIn(1, 32),
                sigDen = o.optInt("sigDen", 4).let { if (it in listOf(1, 2, 4, 8, 16)) it else 4 },
                clips = clips,
                syncTrim = o.optBoolean("syncTrim", true),
                origBpm = o.optDouble("origBpm", 0.0).let { if (it < 20.0) 0.0 else it.coerceAtMost(999.0) },
                transpose = o.optInt("transpose", 0).coerceIn(-12, 12),
                followTempo = o.optBoolean("followTempo", true),
                locators = o.optJSONArray("locators")?.let { a -> (0 until a.length()).map { Locator.fromJson(a.getJSONObject(it)) } }
                    ?.sortedBy { it.sec } ?: emptyList(),
            )
        }
    }
}

/** Встроенный метроном. Звучит во время сцены, в её темпе и размере. */
data class Metronome(
    val volume: Float = Fader.UNITY,
    val mute: Boolean = false,
    val output: Output = Output.MAIN,
    /** ON/OFF: клик звучит всю песню (OFF — только отсчёт, если он задан). */
    val inSong: Boolean = false,
    /** Тактов отсчёта перед песней (0 — без отсчёта). */
    val countInBars: Int = 0,
) {
    fun toJson() = JSONObject().put("volume", volume.toDouble()).put("mute", mute).put("output", output.encode())
        .put("inSong", inSong).put("countInBars", countInBars)

    companion object {
        fun fromJson(o: JSONObject?) = if (o == null) Metronome() else Metronome(
            volume = o.optDouble("volume", Fader.UNITY.toDouble()).toFloat(),
            mute = o.optBoolean("mute"),
            output = Output.decode(o.optString("output")),
            inSong = o.optBoolean("inSong", false),
            countInBars = o.optInt("countInBars", 0).coerceIn(0, 4),
        )
    }
}

/** Размеры такта на выбор. */
val SIGNATURES = listOf(2 to 4, 3 to 4, 4 to 4, 5 to 4, 6 to 4, 7 to 4, 3 to 8, 5 to 8, 6 to 8, 7 to 8, 9 to 8, 12 to 8)

data class Library(
    val tracks: List<Track>,
    val songs: List<Song>,
    val metro: Metronome = Metronome(),
    val cue: CueBus = CueBus(),
) {
    fun toJson(): JSONObject = JSONObject()
        .put("version", 1)
        .put("tracks", JSONArray(tracks.map { it.toJson() }))
        .put("songs", JSONArray(songs.map { it.toJson() }))
        .put("metronome", metro.toJson())
        .put("cue", cue.toJson())

    companion object {
        fun default() = Library(
            tracks = (0 until 4).map { Track(name = "Track ${it + 1}", color = Palette.colors[it * 3 % Palette.colors.size]) },
            songs = emptyList(),
        )

        fun fromJson(o: JSONObject): Library {
            val t = o.optJSONArray("tracks") ?: JSONArray()
            val s = o.optJSONArray("songs") ?: JSONArray()
            val tracks = (0 until t.length()).map { Track.fromJson(t.getJSONObject(it)) }
            return Library(
                tracks = tracks.ifEmpty { default().tracks },
                songs = (0 until s.length()).map { Song.fromJson(s.getJSONObject(it)) },
                metro = Metronome.fromJson(o.optJSONObject("metronome")),
                cue = CueBus.fromJson(o.optJSONObject("cue")),
            )
        }
    }
}

/** Порядок песен на концерт. */
data class Playlist(
    val name: String,
    val songIds: List<String>,
) {
    fun toJson(): JSONObject = JSONObject().put("name", name).put("songs", JSONArray(songIds))

    companion object {
        fun fromJson(o: JSONObject): Playlist {
            val a = o.optJSONArray("songs") ?: JSONArray()
            return Playlist(o.optString("name", "Playlist"), (0 until a.length()).map { a.getString(it) })
        }
    }
}

object Palette {
    val colors = listOf(
        0xFFFF9F1A.toInt(), 0xFFFFD43B.toInt(), 0xFFB5E550.toInt(), 0xFF5FD3A3.toInt(),
        0xFF4DD0E1.toInt(), 0xFF63A7FF.toInt(), 0xFF8C7CFF.toInt(), 0xFFD37DFF.toInt(),
        0xFFFF6FAE.toInt(), 0xFFFF5A4E.toInt(), 0xFFC98B5A.toInt(), 0xFFB0B0B0.toInt(),
    )
}

/** Кривая фейдера: позиция 0..1 -> множитель. 0.85 = 0 дБ, 1.0 ≈ +4 дБ. */
object Fader {
    const val UNITY = 0.85f

    fun gain(pos: Float): Float {
        if (pos <= 0f) return 0f
        val x = pos / UNITY
        return x * x * x
    }

    fun db(pos: Float): String {
        val g = gain(pos)
        if (g <= 0.00001f) return "-∞"
        val d = 20.0 * kotlin.math.log10(g.toDouble())
        return (if (d >= 0) "+" else "") + String.format("%.1f", d)
    }
}
