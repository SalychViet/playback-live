package com.salych.playback.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.salych.playback.data.Locator
import com.salych.playback.data.Song
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min

private val ZOOMS = listOf(2, 4, 8, 16, 32, 64)
private val LocColor = Color(0xFFFFD43B)

/**
 * Волна песни с сеткой тактов и локаторами (как в Ableton) + транспорт по тактам.
 * Все времена здесь — секунды исходного аудио (до варпа), чтобы такты и локаторы не съезжали при смене темпа.
 */
@Composable
fun StageTimeline(m: AppModel, s: Song) {
    LaunchedEffect(s.id, s.clips) { m.requestSceneWave(s) }
    val song by rememberUpdatedState(s)
    val playingThis = m.play.sceneId == s.id
    val sp = m.startPoint?.takeIf { it.songId == s.id }
    val bar = s.barSecOrig
    val total = s.secondsOrig.coerceAtLeast(bar)
    val bars = m.settings.stageBars
    val span = bars * bar

    // Позиция курсора обновляется каждый кадр — волна едет плавно.
    var ph by remember { mutableStateOf(0.0) }
    LaunchedEffect(s.id) {
        while (true) {
            withFrameNanos { }
            val cur = song
            ph = if (m.play.sceneId == cur.id) m.livePos() / m.ratioFor(cur)
            else m.startPoint?.takeIf { it.songId == cur.id }?.sec ?: 0.0
        }
    }
    var follow by remember(s.id) { mutableStateOf(true) }
    var viewStart by remember(s.id) { mutableStateOf(0.0) }
    val start = if (follow) ph - span * 0.25 else viewStart
    val target = if (playingThis && m.play.seekTarget >= 0) m.play.seekTarget / m.ratioFor(s) else -1.0
    var editLoc by remember { mutableStateOf<Locator?>(null) }

    val viewS by rememberUpdatedState(start)
    val spanS by rememberUpdatedState(span)

    Column(Modifier.fillMaxWidth()) {
        // ---- полоса локаторов ----
        Canvas(
            Modifier.fillMaxWidth().height(26.dp).clip(RoundedCornerShape(topStart = 6.dp, topEnd = 6.dp)).background(C.Bg)
                .pointerInput(s.id) {
                    fun hit(x: Float): Locator? {
                        val t = viewS + x / size.width * spanS
                        val tol = 28.dp.toPx() / size.width * spanS
                        return song.locators.filter { it.sec <= t + tol * 0.3 && it.sec >= t - tol }.maxByOrNull { it.sec }
                    }
                    detectTapGestures(
                        onTap = { o -> hit(o.x)?.let { follow = true; m.jumpTo(song.id, it.sec) } },
                        onLongPress = { o -> hit(o.x)?.let { editLoc = it } },
                    )
                }
        ) {
            val w = size.width
            val paint = android.graphics.Paint().apply { isAntiAlias = true; textSize = 11.sp.toPx(); color = Color.Black.toArgb(); isFakeBoldText = true }
            for (l in s.locators) {
                val x = ((l.sec - start) / span * w).toFloat()
                if (x < -200f || x > w) continue
                val tw = paint.measureText(l.name) + 14.dp.toPx()
                // флажок: треугольник-указатель + плашка с названием
                drawRect(LocColor, Offset(x, 2.dp.toPx()), Size(tw, size.height - 8.dp.toPx()))
                drawLine(LocColor, Offset(x, 0f), Offset(x, size.height), 2.dp.toPx())
                drawContext.canvas.nativeCanvas.drawText(l.name, x + 5.dp.toPx(), size.height - 11.dp.toPx(), paint)
            }
        }
        // ---- волна с тактами ----
        Canvas(
            Modifier.fillMaxWidth().height(120.dp).background(C.Bg)
                .pointerInput(s.id) {
                    detectTapGestures { o ->
                        val t = viewS + o.x / size.width * spanS
                        val b = song.barSecOrig
                        follow = true
                        m.jumpTo(song.id, floor(t / b) * b)
                    }
                }
                .pointerInput(s.id) {
                    detectHorizontalDragGestures(
                        onDragStart = { viewStart = viewS; follow = false },
                        onDragEnd = {
                            // прокрутка по тактам: останавливаемся ровно на такте
                            val b = song.barSecOrig
                            viewStart = Math.round(viewStart / b) * b
                        },
                    ) { ch, dx ->
                        ch.consume()
                        viewStart = (viewStart - dx / size.width * spanS).coerceIn(-spanS * 0.5, song.secondsOrig)
                    }
                }
        ) {
            drawWave(m.sceneWaves[s.id], start, span, bar, s.sigNum, ph, target, s.locators, total)
        }
        // ---- такт и время ----
        Row(Modifier.fillMaxWidth().background(C.Bg).clip(RoundedCornerShape(bottomStart = 6.dp, bottomEnd = 6.dp)),
            verticalAlignment = Alignment.CenterVertically) {
            val barNo = floor(ph / bar + 1e-4).toInt() + 1
            val beat = if (playingThis && m.play.beat >= 0) ".${m.play.beat + 1}" else ""
            Text(" Такт $barNo$beat", color = C.Accent, fontSize = 16.sp, fontWeight = FontWeight.Bold)
            Box(Modifier.weight(1f))
            if (!follow) Btn("⟲ к курсору", pad = androidx.compose.foundation.layout.PaddingValues(horizontal = 8.dp, vertical = 2.dp), size = 11.sp) { follow = true }
            Btn("−", Modifier.width(40.dp), pad = androidx.compose.foundation.layout.PaddingValues(vertical = 2.dp)) {
                val i = ZOOMS.indexOf(bars).let { if (it < 0) 2 else it }
                m.updateSettings { it.copy(stageBars = ZOOMS[min(ZOOMS.size - 1, i + 1)]) }
            }
            Label("$bars тт", Modifier.width(44.dp), size = 11.sp)
            Btn("+", Modifier.width(40.dp), pad = androidx.compose.foundation.layout.PaddingValues(vertical = 2.dp)) {
                val i = ZOOMS.indexOf(bars).let { if (it < 0) 2 else it }
                m.updateSettings { it.copy(stageBars = ZOOMS[max(0, i - 1)]) }
            }
        }
        Vsp(6.dp)
        // ---- транспорт по тактам ----
        // Опорная точка: куда уже назначен переход, иначе начало следующего такта (играет) или точка старта (стоит).
        fun base(): Double = when {
            target >= 0 -> target
            playingThis -> ceil(ph / bar - 1e-6) * bar
            else -> sp?.sec ?: 0.0
        }
        fun ref(): Double = when {
            target >= 0 -> target
            playingThis -> ph
            else -> sp?.sec ?: 0.0
        }
        val tp = androidx.compose.foundation.layout.PaddingValues(horizontal = 2.dp, vertical = 6.dp)
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(5.dp)) {
            val h = Modifier.weight(1f).height(48.dp)
            Btn("|◀", h, size = 16.sp, pad = tp) {
                val r = ref() - if (playingThis && target < 0) bar * 0.5 else 0.01
                follow = true
                m.jumpTo(s.id, s.locators.lastOrNull { it.sec < r }?.sec ?: 0.0)
            }
            Btn("◀ 1", h, size = 15.sp, pad = tp) { follow = true; m.jumpTo(s.id, max(0.0, (if (playingThis) base() else ref()) - bar)) }
            val pauseLabel = when {
                playingThis && m.play.pausePending -> "❚❚ …"
                playingThis -> "❚❚"
                sp?.paused == true -> "▶ ДАЛЕЕ"
                sp != null -> "▶ ОТСЮДА"
                else -> "▶"
            }
            val pbg = if (playingThis) Color(0xFF5A4A1A) else Color(0xFF2F6E3F)
            if (playingThis && m.play.pausePending) Blink { a -> Btn(pauseLabel, Modifier.weight(2.4f).height(48.dp), bg = pbg.copy(alpha = a), fg = Color.White, size = 15.sp, pad = tp) { m.pauseToggle(s.id) } }
            else Btn(pauseLabel, Modifier.weight(2.4f).height(48.dp), bg = pbg, fg = Color.White, size = 15.sp, pad = tp) { m.pauseToggle(s.id) }
            Btn("1 ▶", h, size = 15.sp, pad = tp) { follow = true; m.jumpTo(s.id, (if (playingThis) base() else ref()) + bar) }
            Btn("▶|", h, size = 16.sp, pad = tp) {
                val r = ref()
                s.locators.firstOrNull { it.sec > r + 0.01 }?.let { follow = true; m.jumpTo(s.id, it.sec) }
            }
            Btn("+ЛОК", h, bg = Color(0xFF4A4320), fg = LocColor, size = 11.sp, pad = tp) {
                m.addLocator(s.id, if (playingThis || sp != null || follow) ph else viewS + spanS * 0.25)
            }
        }
        if (target >= 0) {
            Vsp(4.dp)
            Row(verticalAlignment = Alignment.CenterVertically) {
                Blink { a -> Label("Переход на такт ${floor(target / bar + 1e-4).toInt() + 1} — на следующем такте", color = C.Link.copy(alpha = a), size = 12.sp, bold = true) }
                Box(Modifier.weight(1f))
                Btn("отменить", pad = androidx.compose.foundation.layout.PaddingValues(horizontal = 8.dp, vertical = 2.dp), size = 11.sp) { m.cancelJump() }
            }
        }
    }

    editLoc?.let { l -> LocatorDialog(m, s, l, ph) { editLoc = null } }
}

private fun DrawScope.drawWave(
    peaks: FloatArray?, start: Double, span: Double, bar: Double, num: Int,
    ph: Double, target: Double, locs: List<Locator>, total: Double,
) {
    val w = size.width
    val h = size.height
    val mid = h / 2
    fun x(t: Double) = ((t - start) / span * w).toFloat()
    // тёмная зона за концом песни
    val xe = x(total)
    if (xe < w) drawRect(Color(0xFF111111), Offset(max(0f, xe), 0f), Size(w - max(0f, xe), h))
    val x0 = x(0.0)
    if (x0 > 0) drawRect(Color(0xFF111111), Offset(0f, 0f), Size(x0, h))
    // сетка: такты (каждые 4 — ярче, с номером) и доли при крупном масштабе
    val pxPerBar = w / (span / bar)
    val paint = android.graphics.Paint().apply { isAntiAlias = true; textSize = 10.sp.toPx(); color = C.Dim.toArgb() }
    val labelEvery = when { pxPerBar > 40.dp.toPx() -> 1; pxPerBar > 14.dp.toPx() -> 4; pxPerBar > 4.dp.toPx() -> 16; else -> 64 }
    val first = max(0, floor(start / bar).toInt())
    val last = ceil((start + span) / bar).toInt()
    for (b in first..last) {
        val xb = x(b * bar)
        val strong = b % 4 == 0
        if (pxPerBar > 3.dp.toPx() || strong) drawLine(if (strong) Color(0xFF4A4A4A) else Color(0xFF2E2E2E), Offset(xb, 0f), Offset(xb, h), if (strong) 1.5f else 1f)
        if (pxPerBar > 60.dp.toPx()) for (k in 1 until num) {
            val xk = x(b * bar + k * bar / num)
            drawLine(Color(0xFF262626), Offset(xk, h * 0.85f), Offset(xk, h), 1f)
        }
        if (b % labelEvery == 0) drawContext.canvas.nativeCanvas.drawText("${b + 1}", xb + 3.dp.toPx(), 11.dp.toPx(), paint)
    }
    // волна: сыгранное — зелёное, впереди — светлое
    if (peaks != null && peaks.isNotEmpty()) {
        val step = 2f
        var px = 0f
        val xph = x(ph)
        while (px < w) {
            val t = start + px / w * span
            val i0 = (t * WAVE_RATE).toInt()
            val i1 = max(i0 + 1, ((t + span / w * step) * WAVE_RATE).toInt())
            var v = 0f
            if (i1 > 0 && i0 < peaks.size) for (i in max(0, i0) until min(peaks.size, i1)) if (peaks[i] > v) v = peaks[i]
            if (v > 0f) {
                val a = v * (h * 0.42f)
                drawLine(if (px < xph) Color(0xFF3DDC6B).copy(alpha = 0.75f) else Color(0xFFBFC8D6), Offset(px, mid - a), Offset(px, mid + a), step)
            }
            px += step
        }
    }
    // локаторы
    for (l in locs) {
        val xl = x(l.sec)
        if (xl in -2f..w + 2f) drawLine(LocColor.copy(alpha = 0.7f), Offset(xl, 0f), Offset(xl, h), 1.5f)
    }
    // переход в ожидании — пунктир
    if (target >= 0) {
        val xt = x(target)
        drawLine(C.Link, Offset(xt, 0f), Offset(xt, h), 3f, pathEffect = PathEffect.dashPathEffect(floatArrayOf(10f, 8f)))
    }
    // курсор
    val xc = x(ph)
    drawLine(Color.White, Offset(xc, 0f), Offset(xc, h), 2.5f)
}

@Composable
private fun LocatorDialog(m: AppModel, s: Song, l: Locator, ph: Double, onClose: () -> Unit) {
    var name by remember { mutableStateOf(l.name) }
    AlertDialog(
        onDismissRequest = { m.renameLocator(s.id, l.id, name); onClose() },
        containerColor = C.Panel,
        title = { Text("Локатор", color = C.Text) },
        text = {
            Column {
                OutlinedTextField(name, { name = it }, label = { Text("Название") }, singleLine = true, colors = fieldColors())
                Vsp(8.dp)
                Label("Такт ${floor(l.sec / s.barSecOrig).toInt() + 1} · ${fmtTime(l.sec * m.ratioFor(s))}", size = 12.sp)
                Vsp(10.dp)
                Btn("Перенести на курсор (такт ${floor(ph / s.barSecOrig + 0.5).toInt() + 1})", Modifier.fillMaxWidth()) {
                    m.moveLocator(s.id, l.id, Math.round(ph / s.barSecOrig) * s.barSecOrig)
                    m.renameLocator(s.id, l.id, name); onClose()
                }
                Vsp(8.dp)
                Btn("Удалить локатор", Modifier.fillMaxWidth(), bg = C.Cell, fg = C.Stop) { m.deleteLocator(s.id, l.id); onClose() }
            }
        },
        confirmButton = { TextButton({ m.renameLocator(s.id, l.id, name); onClose() }) { Text("Готово", color = C.Accent) } },
    )
}
