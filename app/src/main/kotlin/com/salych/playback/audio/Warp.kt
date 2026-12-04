package com.salych.playback.audio

import java.io.File

/**
 * Варпинг заранее: файл клипа пересчитывается в новый файл с другим темпом и/или тоном.
 * Во время игры звучит готовый файл — нагрузки на процессор нет.
 */
object Warp {
    init { System.loadLibrary("linkbridge") }

    fun interface Progress { fun onProgress(p: Float): Boolean }

    /**
     * [timeRatio] — во сколько раз длиннее станет звук (исходный темп / новый темп).
     * [semitones] — сдвиг тона. Возвращает число кадров или -1.
     */
    fun render(input: File, output: File, channels: Int, rate: Int, timeRatio: Double, semitones: Double, progress: Progress?): Long =
        nativeRender(input.absolutePath, output.absolutePath, channels, rate, timeRatio, semitones, progress)

    private external fun nativeRender(
        input: String, output: String, channels: Int, rate: Int, timeRatio: Double, semitones: Double, progress: Progress?,
    ): Long
}
