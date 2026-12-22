package com.salych.playback.data

import android.content.Context
import org.json.JSONObject
import java.io.File

data class Settings(
    /** Ключ выбранного выхода (тип + имя устройства); "" — автоматически (USB, если есть). */
    val deviceKey: String = "",
    /** Размер буфера в блоках по 10 мс. */
    val bufferBlocks: Int = 4,
    val keepScreenOn: Boolean = true,
    /** Вкл: после окончания сцены всё останавливается (и метроном). Выкл: метроном играет до STOP. */
    val autoStop: Boolean = false,
    val linkEnabled: Boolean = false,
    /** Запуск сцены на начало такта Link. */
    val linkQuantize: Boolean = true,
    /** Темп песни передаётся в Link-сессию при запуске. */
    val linkSendTempo: Boolean = true,
    /** Старт/стоп вместе с Link (Start Stop Sync). */
    val linkStartStop: Boolean = true,
    val linkOffsetMs: Float = 0f,
    /** Каналы карты: 0 — индексные, 1 — Quad через микшер, 2 — Quad напрямую в DSP (offload), 3 — прямой USB (минуя Android). */
    val channelMode: Int = 0,
    /** Ширина колонки сцен в LIVE, dp. */
    val sceneWidth: Float = 108f,
    /** Сколько тактов видно на волне в STAGE. */
    val stageBars: Int = 8,
) {
    fun toJson() = JSONObject().put("deviceKey", deviceKey).put("bufferBlocks", bufferBlocks)
        .put("keepScreenOn", keepScreenOn).put("autoStop", autoStop).put("linkEnabled", linkEnabled).put("linkQuantize", linkQuantize)
        .put("linkSendTempo", linkSendTempo).put("linkStartStop", linkStartStop).put("linkOffsetMs", linkOffsetMs.toDouble())
        .put("channelMode", channelMode).put("sceneWidth", sceneWidth.toDouble()).put("stageBars", stageBars)

    companion object {
        fun fromJson(o: JSONObject) = Settings(
            deviceKey = o.optString("deviceKey"),
            bufferBlocks = o.optInt("bufferBlocks", 4).coerceIn(2, 16),
            keepScreenOn = o.optBoolean("keepScreenOn", true),
            autoStop = o.optBoolean("autoStop", false),
            linkEnabled = o.optBoolean("linkEnabled", false),
            linkQuantize = o.optBoolean("linkQuantize", true),
            linkSendTempo = o.optBoolean("linkSendTempo", true),
            linkStartStop = o.optBoolean("linkStartStop", true),
            linkOffsetMs = o.optDouble("linkOffsetMs", 0.0).toFloat(),
            channelMode = o.optInt("channelMode", 0).coerceIn(0, 3),
            sceneWidth = o.optDouble("sceneWidth", 108.0).toFloat().coerceIn(108f, 600f),
            stageBars = o.optInt("stageBars", 8).coerceIn(2, 64),
        )
    }
}

/** Всё хранится во внутренней памяти приложения: JSON + перекодированные аудиофайлы. */
class Store(context: Context) {
    private val root = context.filesDir
    val audioDir = File(root, "audio").apply { mkdirs() }
    private val playlistDir = File(root, "playlists").apply { mkdirs() }
    private val libraryFile = File(root, "library.json")
    private val stateFile = File(root, "state.json")

    fun loadLibrary(): Library = try {
        if (libraryFile.exists()) Library.fromJson(JSONObject(libraryFile.readText())) else Library.default()
    } catch (e: Exception) {
        Library.default()
    }

    fun saveLibrary(lib: Library) = writeAtomic(libraryFile, lib.toJson().toString(1))

    /** Текущий (рабочий) плейлист и настройки. */
    fun loadState(): Pair<Playlist, Settings> = try {
        val o = JSONObject(stateFile.readText())
        Playlist.fromJson(o.getJSONObject("playlist")) to Settings.fromJson(o.optJSONObject("settings") ?: JSONObject())
    } catch (e: Exception) {
        Playlist("Setlist", emptyList()) to Settings()
    }

    fun saveState(p: Playlist, s: Settings) =
        writeAtomic(stateFile, JSONObject().put("playlist", p.toJson()).put("settings", s.toJson()).toString(1))

    fun savedPlaylists(): List<String> =
        playlistDir.listFiles { f -> f.extension == "json" }?.map { it.nameWithoutExtension }?.sortedBy { it.lowercase() }
            ?: emptyList()

    fun savePlaylist(p: Playlist) = writeAtomic(File(playlistDir, safe(p.name) + ".json"), p.toJson().toString(1))

    fun loadPlaylist(name: String): Playlist? = try {
        Playlist.fromJson(JSONObject(File(playlistDir, "$name.json").readText()))
    } catch (e: Exception) {
        null
    }

    fun deletePlaylist(name: String) {
        File(playlistDir, "$name.json").delete()
    }

    fun audioFile(name: String) = File(audioDir, name)

    /** Удаляет аудиофайлы, на которые больше не ссылается ни одна песня. */
    fun cleanupAudio(lib: Library) {
        val used = lib.songs.flatMap { s -> s.clips.values.flatMap { listOfNotNull(it.file, s.warpFile(it)) } }.toSet()
        audioDir.listFiles()?.forEach { if (it.name !in used && !it.name.endsWith(".tmp")) it.delete() }
    }

    private fun safe(name: String) = name.replace(Regex("[\\\\/:*?\"<>|]"), "_").trim().ifEmpty { "Playlist" }

    private fun writeAtomic(f: File, text: String) {
        val tmp = File(f.parentFile, f.name + ".tmp")
        tmp.writeText(text)
        if (!tmp.renameTo(f)) {
            f.delete()
            tmp.renameTo(f)
        }
    }
}
