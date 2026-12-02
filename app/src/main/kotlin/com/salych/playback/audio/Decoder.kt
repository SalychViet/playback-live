package com.salych.playback.audio

import android.content.Context
import android.media.AudioFormat
import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import android.net.Uri
import android.provider.OpenableColumns
import com.salych.playback.data.Clip
import com.salych.playback.data.newId
import java.io.BufferedOutputStream
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.nio.ByteBuffer
import java.nio.ByteOrder

/**
 * Перекодирует любой аудиофайл (wav, aiff, mp3, m4a, flac, ogg…) в 16-bit PCM little-endian
 * во внутреннюю папку. Файл читается потоком, поэтому длина песни не ограничена памятью.
 * Моно остаётся моно, больше 2 каналов — берём первые два.
 */
object Decoder {

    fun displayName(context: Context, uri: Uri): String {
        var name: String? = null
        try {
            context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
                if (c.moveToFirst()) name = c.getString(0)
            }
        } catch (_: Exception) {
        }
        return (name ?: uri.lastPathSegment ?: "Audio").substringBeforeLast('.')
    }

    /** [progress] получает 0..1. Бросает IOException с понятным текстом. */
    fun decode(context: Context, uri: Uri, outDir: File, progress: (Float) -> Unit): Clip {
        val name = displayName(context, uri)
        val fileName = newId() + ".pcm"
        val tmp = File(outDir, "$fileName.tmp")
        val extractor = MediaExtractor()
        var codec: MediaCodec? = null
        try {
            extractor.setDataSource(context, uri, null)
            var track = -1
            var format: MediaFormat? = null
            for (i in 0 until extractor.trackCount) {
                val f = extractor.getTrackFormat(i)
                if (f.getString(MediaFormat.KEY_MIME)?.startsWith("audio/") == true) {
                    track = i; format = f; break
                }
            }
            if (track < 0 || format == null) throw IOException("В файле нет звука")
            extractor.selectTrack(track)
            val durationUs = if (format.containsKey(MediaFormat.KEY_DURATION)) format.getLong(MediaFormat.KEY_DURATION) else 0L
            var inCh = format.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
            var rate = format.getInteger(MediaFormat.KEY_SAMPLE_RATE)
            var encoding = AudioFormat.ENCODING_PCM_16BIT
            if (format.containsKey(MediaFormat.KEY_PCM_ENCODING)) encoding = format.getInteger(MediaFormat.KEY_PCM_ENCODING)
            val c = MediaCodec.createDecoderByType(format.getString(MediaFormat.KEY_MIME)!!)
            codec = c
            c.configure(format, null, null, 0)
            c.start()

            var outCh = minOf(inCh, 2)
            var frames = 0L
            val chunk = ByteBuffer.allocate(256 * 1024).order(ByteOrder.LITTLE_ENDIAN)
            BufferedOutputStream(FileOutputStream(tmp), 1 shl 20).use { out ->
                val info = MediaCodec.BufferInfo()
                var inputDone = false
                var outputDone = false
                var lastReport = 0L
                while (!outputDone) {
                    if (!inputDone) {
                        val idx = c.dequeueInputBuffer(10_000)
                        if (idx >= 0) {
                            val buf = c.getInputBuffer(idx)!!
                            val n = extractor.readSampleData(buf, 0)
                            if (n < 0) {
                                c.queueInputBuffer(idx, 0, 0, 0, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                                inputDone = true
                            } else {
                                val t = extractor.sampleTime
                                c.queueInputBuffer(idx, 0, n, t, 0)
                                extractor.advance()
                                if (durationUs > 0 && t - lastReport > 2_000_000) {
                                    lastReport = t
                                    progress((t.toFloat() / durationUs).coerceIn(0f, 1f))
                                }
                            }
                        }
                    }
                    val o = c.dequeueOutputBuffer(info, 10_000)
                    if (o >= 0) {
                        val ob = c.getOutputBuffer(o)!!
                        ob.position(info.offset)
                        ob.limit(info.offset + info.size)
                        ob.order(ByteOrder.nativeOrder())
                        chunk.clear()
                        when (encoding) {
                            AudioFormat.ENCODING_PCM_FLOAT -> {
                                val fb = ob.asFloatBuffer()
                                while (fb.remaining() >= inCh) {
                                    for (ch in 0 until inCh) {
                                        val v = fb.get()
                                        if (ch < outCh) chunk.putShort((v.coerceIn(-1f, 1f) * 32767f).toInt().toShort())
                                    }
                                    frames++
                                    if (chunk.remaining() < 8) { out.write(chunk.array(), 0, chunk.position()); chunk.clear() }
                                }
                            }
                            AudioFormat.ENCODING_PCM_16BIT -> {
                                val sb = ob.asShortBuffer()
                                while (sb.remaining() >= inCh) {
                                    for (ch in 0 until inCh) {
                                        val v = sb.get()
                                        if (ch < outCh) chunk.putShort(v)
                                    }
                                    frames++
                                    if (chunk.remaining() < 8) { out.write(chunk.array(), 0, chunk.position()); chunk.clear() }
                                }
                            }
                            else -> throw IOException("Неподдерживаемый формат PCM ($encoding)")
                        }
                        out.write(chunk.array(), 0, chunk.position())
                        c.releaseOutputBuffer(o, false)
                        if (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) outputDone = true
                    } else if (o == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
                        val nf = c.outputFormat
                        if (frames == 0L) {
                            inCh = nf.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
                            outCh = minOf(inCh, 2)
                        }
                        rate = nf.getInteger(MediaFormat.KEY_SAMPLE_RATE)
                        encoding = if (nf.containsKey(MediaFormat.KEY_PCM_ENCODING)) nf.getInteger(MediaFormat.KEY_PCM_ENCODING)
                        else AudioFormat.ENCODING_PCM_16BIT
                    }
                }
            }
            if (frames == 0L) throw IOException("Не удалось прочитать звук")
            val dst = File(outDir, fileName)
            if (!tmp.renameTo(dst)) throw IOException("Не удалось сохранить файл")
            progress(1f)
            return Clip(name = name, file = fileName, channels = outCh, sampleRate = rate, frames = frames)
        } catch (e: IOException) {
            tmp.delete()
            throw e
        } catch (e: Exception) {
            tmp.delete()
            throw IOException("Не удалось открыть файл: ${e.message}")
        } finally {
            try { codec?.stop() } catch (_: Exception) {}
            try { codec?.release() } catch (_: Exception) {}
            extractor.release()
        }
    }
}
