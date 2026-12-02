package com.salych.playback.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.drag
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.salych.playback.data.CLIP_DB_MAX
import com.salych.playback.data.CLIP_DB_MIN

private val StartColor = Color(0xFF4ADE80)
private val EndColor = Color(0xFFFF6B6B)

/** Выбранный флажок: трек и что двигаем (начало или конец). */
private data class Flag(val trackId: String, val start: Boolean)

/** Время с сотыми: 1:23.45 */
fun fmtPrecise(sec: Double): String {
    val s = sec.coerceAtLeast(0.0)
    val m = (s / 60).toInt()
    val r = s - m * 60
    return "%d:%05.2f".format(m, r)
}

/**
 * Редактор начала и конца клипов сцены. Волна каждого трека, зелёный флажок — начало,
 * красный — конец. При СИНХРО флажки всех треков двигаются вместе.
 */
@Composable
fun TrimEditor(m: AppModel, songId: String, focusTrack: String?, onClose: () -> Unit) {
    val s = m.song(songId) ?: run { onClose(); return }
    val rows = m.lib.tracks.filter { s.clips.containsKey(it.id) }
    var sel by remember { mutableStateOf(focusTrack?.let { Flag(it, true) } ?: rows.firstOrNull()?.let { Flag(it.id, true) }) }
    val total = s.clips.values.maxOfOrNull { it.fullSeconds }?.coerceAtLeast(0.1) ?: 1.0
    // Зум: видна 1/zoom часть самой длинной дорожки, начиная с viewStart.
    var zoom by remember { mutableStateOf(1f) }
    var viewStart by remember { mutableStateOf(0.0) }
    val viewLen = total / zoom
    fun clampView(v: Double) = v.coerceIn(0.0, (total - viewLen).coerceAtLeast(0.0))
    fun selValue(): Double? {
        val f = sel ?: return null
        val c = m.song(songId)?.clips?.get(f.trackId) ?: return null
        return if (f.start) c.startSec else c.endEff
    }
    fun setZoom(z: Float) {
        val nz = z.coerceIn(1f, 512f)
        val len = total / nz
        val center = selValue() ?: (viewStart + viewLen / 2)
        zoom = nz
        viewStart = (center - len / 2).coerceIn(0.0, (total - len).coerceAtLeast(0.0))
    }
    LaunchedEffect(s.clips.keys) { s.clips.values.forEach { m.requestPeaks(it) } }

    Dialog(onDismissRequest = onClose, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Column(Modifier.fillMaxSize().background(C.Bg).padding(10.dp)) {
            // ---- заголовок ----
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text("Клипы: начало, конец, громкость", color = C.Text, fontSize = 18.sp, fontWeight = FontWeight.Bold)
                    Label(s.title, size = 12.sp)
                }
                Toggle(if (s.syncTrim) "СИНХРО ВКЛ" else "СИНХРО ВЫКЛ", s.syncTrim, C.Link, Modifier.width(120.dp)) {
                    m.updateSong(songId) { it.copy(syncTrim = !it.syncTrim) }
                }
                Box(Modifier.width(8.dp))
                Btn("Готово", bg = C.Accent, fg = Color.Black) { onClose() }
            }
            Vsp(4.dp)
            Label(
                if (s.syncTrim) "Синхро: начало, конец и громкость одного клипа меняются на всех клипах сцены"
                else "Каждый трек редактируется отдельно",
                size = 11.sp,
            )
            Vsp(6.dp)
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                Btn("−", Modifier.width(48.dp).height(40.dp), size = 20.sp) { setZoom(zoom / 2) }
                Text(if (zoom < 10) "×%.0f".format(zoom) else "×%.0f".format(zoom), color = C.Text, fontSize = 13.sp,
                    fontWeight = FontWeight.Bold, modifier = Modifier.width(52.dp), textAlign = androidx.compose.ui.text.style.TextAlign.Center)
                Btn("+", Modifier.width(48.dp).height(40.dp), size = 20.sp) { setZoom(zoom * 2) }
                Btn("◀", Modifier.width(44.dp).height(40.dp)) { viewStart = clampView(viewStart - viewLen / 2) }
                Btn("▶", Modifier.width(44.dp).height(40.dp)) { viewStart = clampView(viewStart + viewLen / 2) }
                Btn("К флажку", Modifier.height(40.dp)) { selValue()?.let { viewStart = clampView(it - viewLen / 2) } }
                Btn("Всё", Modifier.height(40.dp)) { zoom = 1f; viewStart = 0.0 }
            }
            Vsp(4.dp)
            // Обзор всей длины: рамка — видимая часть, тяните/нажмите, чтобы перейти
            Canvas(
                Modifier.fillMaxWidth().height(22.dp).clip(RoundedCornerShape(3.dp)).background(C.Panel)
                    .pointerInput(total, zoom) {
                        awaitEachGesture {
                            val down = awaitFirstDown()
                            val w = size.width.toFloat()
                            val len = total / zoom
                            viewStart = (down.position.x / w * total - len / 2).coerceIn(0.0, (total - len).coerceAtLeast(0.0))
                            drag(down.id) { ch ->
                                viewStart = (ch.position.x / w * total - len / 2).coerceIn(0.0, (total - len).coerceAtLeast(0.0))
                                ch.consume()
                            }
                        }
                    }
            ) {
                val w = size.width
                val h = size.height
                s.clips.values.forEach { c ->
                    drawLine(StartColor, Offset((c.startSec / total * w).toFloat(), 0f), Offset((c.startSec / total * w).toFloat(), h), 2f)
                    drawLine(EndColor, Offset((c.endEff / total * w).toFloat(), 0f), Offset((c.endEff / total * w).toFloat(), h), 2f)
                }
                val x0 = (viewStart / total * w).toFloat()
                val vw = (viewLen / total * w).toFloat().coerceAtLeast(3f)
                drawRect(Color.White.copy(alpha = 0.18f), Offset(x0, 0f), Size(vw, h))
                drawRect(Color.White, Offset(x0, 0f), Size(vw, h), style = androidx.compose.ui.graphics.drawscope.Stroke(2f))
            }
            Row(Modifier.fillMaxWidth()) {
                Label(fmtPrecise(viewStart), size = 10.sp)
                Box(Modifier.weight(1f))
                Label(fmtPrecise(viewStart + viewLen), size = 10.sp)
            }
            Vsp(6.dp)
            if (rows.isEmpty()) {
                Label("В сцене нет клипов", size = 14.sp)
            }
            // ---- дорожки ----
            Column(Modifier.weight(1f).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                rows.forEach { t ->
                    val c = s.clips[t.id] ?: return@forEach
                    val col = t.color.color()
                    val isSel = sel?.trackId == t.id
                    Column(
                        Modifier.fillMaxWidth().clip(RoundedCornerShape(6.dp)).background(C.Panel)
                            .border(1.dp, if (isSel) col else Color.Transparent, RoundedCornerShape(6.dp)).padding(6.dp)
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Label(t.name, color = col, size = 12.sp, bold = true, modifier = Modifier.weight(1f))
                            Text("▶ ${fmtPrecise(c.startSec)}", color = StartColor, fontSize = 12.sp, fontWeight = FontWeight.Bold,
                                modifier = Modifier.clickable { sel = Flag(t.id, true) }.padding(horizontal = 6.dp))
                            Text("■ ${fmtPrecise(c.endEff)}", color = EndColor, fontSize = 12.sp, fontWeight = FontWeight.Bold,
                                modifier = Modifier.clickable { sel = Flag(t.id, false) }.padding(horizontal = 6.dp))
                            Label("= ${fmtPrecise(c.seconds)}", size = 11.sp)
                        }
                        // ---- громкость клипа ----
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Label("Гр.", size = 11.sp, modifier = Modifier.width(26.dp))
                            Btn("−", Modifier.width(36.dp).height(30.dp), pad = androidx.compose.foundation.layout.PaddingValues(0.dp)) {
                                m.setClipGain(songId, t.id, c.gainDb - 0.5)
                            }
                            androidx.compose.material3.Slider(
                                value = c.gainDb.toFloat(),
                                onValueChange = { v -> m.setClipGain(songId, t.id, Math.round(v * 2) / 2.0) },
                                valueRange = CLIP_DB_MIN.toFloat()..CLIP_DB_MAX.toFloat(),
                                modifier = Modifier.weight(1f).height(30.dp).padding(horizontal = 4.dp),
                                colors = androidx.compose.material3.SliderDefaults.colors(
                                    thumbColor = col, activeTrackColor = col, inactiveTrackColor = C.Cell),
                            )
                            Btn("+", Modifier.width(36.dp).height(30.dp), pad = androidx.compose.foundation.layout.PaddingValues(0.dp)) {
                                m.setClipGain(songId, t.id, c.gainDb + 0.5)
                            }
                            Text(
                                (if (c.gainDb > 0) "+" else "") + "%.1f дБ".format(c.gainDb),
                                color = if (c.gainDb == 0.0) C.Dim else C.Text, fontSize = 12.sp, fontWeight = FontWeight.Bold,
                                modifier = Modifier.width(70.dp).clickable { m.setClipGain(songId, t.id, 0.0) }.padding(start = 6.dp),
                            )
                        }
                        Vsp(4.dp)
                        val peaks = m.peaks[c.file]
                        val data = remember(c.file) { m.clipData(c) }
                        val selStart = if (isSel) sel?.start else null
                        Canvas(
                            Modifier.fillMaxWidth().height(90.dp).clip(RoundedCornerShape(4.dp)).background(C.Cell)
                                .pointerInput(songId, t.id, zoom, viewStart) {
                                    awaitEachGesture {
                                        val down = awaitFirstDown()
                                        val w = size.width.toFloat()
                                        val cur = m.song(songId)?.clips?.get(t.id) ?: return@awaitEachGesture
                                        val xs = ((cur.startSec - viewStart) / viewLen * w).toFloat()
                                        val xe = ((cur.endEff - viewStart) / viewLen * w).toFloat()
                                        val isStart = Math.abs(down.position.x - xs) <= Math.abs(down.position.x - xe)
                                        sel = Flag(t.id, isStart)
                                        val from = if (isStart) cur.startSec else cur.endEff
                                        val x0 = down.position.x
                                        drag(down.id) { ch ->
                                            val v = from + (ch.position.x - x0) / w * viewLen
                                            if (isStart) m.setTrim(songId, t.id, start = v) else m.setTrim(songId, t.id, end = v)
                                            ch.consume()
                                        }
                                    }
                                }
                        ) {
                            val w = size.width
                            val h = size.height
                            val mid = h / 2
                            fun xOf(sec: Double) = ((sec - viewStart) / viewLen * w).toFloat()
                            // волна видимого участка
                            val step = 2f
                            if (zoom <= 1f && peaks != null && peaks.isNotEmpty()) {
                                val n = peaks.size
                                val fileW = xOf(c.fullSeconds)
                                var x = 0f
                                while (x < fileW && x < w) {
                                    val p = peaks[((x / fileW) * n).toInt().coerceIn(0, n - 1)]
                                    val a = (p * mid).coerceAtLeast(0.5f)
                                    drawLine(col.copy(alpha = 0.9f), Offset(x, mid - a), Offset(x, mid + a), strokeWidth = 1.5f)
                                    x += step
                                }
                            } else if (data != null) {
                                val b = data.buf
                                val chs = data.channels
                                val rate = data.rate.toDouble()
                                var x = 0f
                                while (x < w) {
                                    val t0 = viewStart + x / w * viewLen
                                    val t1 = viewStart + (x + step) / w * viewLen
                                    val f0 = (t0 * rate).toLong()
                                    val f1 = (t1 * rate).toLong().coerceAtLeast(f0 + 1)
                                    if (f0 >= data.frames) break
                                    val strideF = ((f1 - f0) / 48).coerceAtLeast(1)
                                    var lo = 0f; var hi = 0f
                                    var f = f0
                                    while (f < f1 && f < data.frames) {
                                        val v = b.get((f * chs).toInt()) / 32768f
                                        if (v < lo) lo = v
                                        if (v > hi) hi = v
                                        f += strideF
                                    }
                                    drawLine(col.copy(alpha = 0.9f), Offset(x, mid - (hi * mid).coerceAtLeast(0.5f)),
                                        Offset(x, mid - (lo * mid).coerceAtMost(-0.5f)), strokeWidth = 1.5f)
                                    x += step
                                }
                            } else {
                                drawLine(col.copy(alpha = 0.5f), Offset(0f, mid), Offset(xOf(c.fullSeconds).coerceAtMost(w), mid), strokeWidth = 1f)
                            }
                            val xs = xOf(c.startSec)
                            val xe = xOf(c.endEff)
                            // затемнение вне [начало, конец]
                            val shade = Color.Black.copy(alpha = 0.6f)
                            if (xs > 0f) drawRect(shade, Offset(0f, 0f), Size(xs.coerceAtMost(w), h))
                            if (xe < w) drawRect(shade, Offset(xe.coerceAtLeast(0f), 0f), Size(w - xe.coerceAtLeast(0f), h))
                            // флажки
                            fun flag(x: Float, color: Color, right: Boolean, selected: Boolean) {
                                drawLine(color, Offset(x, 0f), Offset(x, h), strokeWidth = if (selected) 4f else 2.5f)
                                val f = if (selected) 22f else 16f
                                val p = Path().apply {
                                    moveTo(x, 0f)
                                    lineTo(if (right) x + f else x - f, f * 0.55f)
                                    lineTo(x, f * 1.1f)
                                    close()
                                }
                                drawPath(p, color)
                            }
                            flag(xs, StartColor, true, selStart == true)
                            flag(xe, EndColor, false, selStart == false)
                        }
                    }
                }
            }
            // ---- точная подстройка выбранного флажка ----
            val f = sel
            val fc = f?.let { s.clips[it.trackId] }
            if (f != null && fc != null) {
                Vsp(8.dp)
                val name = m.lib.tracks.firstOrNull { it.id == f.trackId }?.name ?: ""
                val v = if (f.start) fc.startSec else fc.endEff
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        (if (f.start) "Начало" else "Конец") + " · $name: ${fmtPrecise(v)}",
                        color = if (f.start) StartColor else EndColor, fontSize = 14.sp, fontWeight = FontWeight.Bold,
                        modifier = Modifier.weight(1f),
                    )
                    Btn("Сбросить", bg = C.Cell) { m.resetTrim(songId, f.trackId) }
                }
                Vsp(6.dp)
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    listOf(-1.0 to "−1с", -0.1 to "−0.1", -0.01 to "−0.01", 0.01 to "+0.01", 0.1 to "+0.1", 1.0 to "+1с").forEach { (d, l) ->
                        Btn(l, Modifier.weight(1f).height(44.dp), pad = androidx.compose.foundation.layout.PaddingValues(2.dp)) {
                            val cur = m.song(songId)?.clips?.get(f.trackId) ?: return@Btn
                            if (f.start) m.setTrim(songId, f.trackId, start = cur.startSec + d)
                            else m.setTrim(songId, f.trackId, end = cur.endEff + d)
                            // флажок ушёл за край экрана — едем за ним
                            selValue()?.let { v -> if (v < viewStart || v > viewStart + viewLen) viewStart = clampView(v - viewLen / 2) }
                        }
                    }
                }
            }
        }
    }
}
