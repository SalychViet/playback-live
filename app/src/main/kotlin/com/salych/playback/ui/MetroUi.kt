package com.salych.playback.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.salych.playback.data.Fader
import com.salych.playback.data.SIGNATURES

val MetroColor = Color(0xFFE0E0E0)

/** Темп: [−] 120.0 [+] [TAP]. Нажатие на число — ввод с клавиатуры. */
@Composable
fun TempoEditor(bpm: Double, onChange: (Double) -> Unit) {
    var typing by remember { mutableStateOf(false) }
    var taps by remember { mutableStateOf(listOf<Long>()) }
    fun set(v: Double) = onChange((Math.round(v * 10) / 10.0).coerceIn(20.0, 999.0))
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        Btn("−", size = 20.sp, pad = androidx.compose.foundation.layout.PaddingValues(horizontal = 14.dp, vertical = 4.dp)) { set(Math.round(bpm) - 1.0) }
        Box(
            Modifier.clip(RoundedCornerShape(4.dp)).background(C.Bg).clickable { typing = true }
                .padding(horizontal = 12.dp, vertical = 6.dp),
            contentAlignment = Alignment.Center,
        ) { Text("${fmtBpm(bpm)} BPM", color = C.Accent, fontSize = 18.sp, fontWeight = FontWeight.Bold) }
        Btn("+", size = 20.sp, pad = androidx.compose.foundation.layout.PaddingValues(horizontal = 14.dp, vertical = 4.dp)) { set(Math.round(bpm) + 1.0) }
        Btn("TAP") {
            val now = System.currentTimeMillis()
            val t = (taps.filter { now - it < 2500 } + now).takeLast(6)
            taps = t
            if (t.size >= 3) set(60000.0 * (t.size - 1) / (t.last() - t.first()))
        }
    }
    if (typing) {
        TextDialog("Темп, BPM", fmtBpm(bpm), numeric = true, onDismiss = { typing = false }) { txt ->
            txt.replace(',', '.').toDoubleOrNull()?.let { set(it) }
            typing = false
        }
    }
}

/** Размер такта: кнопки 2/4 … 12/8. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun SignaturePicker(num: Int, den: Int, onChange: (Int, Int) -> Unit) {
    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        SIGNATURES.forEach { (n, d) ->
            val sel = n == num && d == den
            Box(
                Modifier.clip(RoundedCornerShape(4.dp)).background(if (sel) C.Accent else C.Panel2)
                    .clickable { onChange(n, d) }.padding(horizontal = 10.dp, vertical = 7.dp),
            ) { Text("$n/$d", color = if (sel) Color.Black else C.Text, fontSize = 14.sp, fontWeight = FontWeight.Bold) }
        }
    }
}

/** Точки долей: первая (акцент) крупнее. */
@Composable
fun BeatDots(num: Int, beat: Int, modifier: Modifier = Modifier) {
    Row(modifier, horizontalArrangement = Arrangement.spacedBy(3.dp), verticalAlignment = Alignment.CenterVertically) {
        for (i in 0 until num.coerceAtMost(12)) {
            val on = i == beat
            Box(
                Modifier.size(if (i == 0) 9.dp else 7.dp).clip(CircleShape)
                    .background(if (on) (if (i == 0) C.Accent else C.Play) else C.Cell)
            )
        }
    }
}

/** Канал метронома в микшере LIVE. Темп и размер — из сцены (касание — изменить). */
@Composable
fun MetroStrip(m: AppModel, modifier: Modifier = Modifier) {
    val mt = m.lib.metro
    val p = m.play
    val sc = m.focusScene
    var edit by remember { mutableStateOf(false) }
    Row(modifier.padding(4.dp)) {
        VFader(mt.volume, MetroColor, m.meters.getOrElse(8) { 0f }, Modifier.width(44.dp).fillMaxHeight(), Fader.UNITY) { v ->
            m.updateMetro { it.copy(volume = v) }
        }
        Column(Modifier.weight(1f).fillMaxHeight(), verticalArrangement = Arrangement.spacedBy(5.dp)) {
            Label("CLICK", color = C.Text, size = 12.sp, bold = true)
            Label(Fader.db(mt.volume) + " дБ", size = 10.sp)
            BeatDots(sc?.sigNum ?: 4, if (p.sceneId != null) p.beat else -1)
            Toggle(if (mt.inSong) "ON" else "OFF", mt.inSong, C.Accent, Modifier.fillMaxWidth()) {
                m.updateMetro { it.copy(inSong = !it.inSong) }
            }
            Toggle("M", mt.mute, Color(0xFFFFD43B), Modifier.fillMaxWidth()) { m.updateMetro { it.copy(mute = !it.mute) } }
            Column(
                Modifier.fillMaxWidth().clip(RoundedCornerShape(4.dp)).background(C.Bg)
                    .clickable(enabled = sc != null) { edit = true }.padding(horizontal = 4.dp, vertical = 4.dp)
            ) {
                Text(if (sc != null) fmtBpm(sc.bpm) else "—", color = C.Accent, fontSize = 16.sp, fontWeight = FontWeight.Bold)
                Text(sc?.sig ?: "", color = C.Accent, fontSize = 13.sp, fontWeight = FontWeight.Bold)
            }
            val bad = mt.output.last >= m.outChannels
            Label("→ ${mt.output.label}", color = if (bad) C.Stop else C.Dim, size = 10.sp, bold = bad)
        }
    }
    if (edit && sc != null) {
        androidx.compose.material3.AlertDialog(
            onDismissRequest = { edit = false },
            containerColor = C.Panel,
            title = { Text(sc.title, color = C.Text) },
            text = {
                Column {
                    SectionTitle("ТЕМП СЦЕНЫ")
                    TempoEditor(sc.bpm) { v -> m.setSceneTempo(sc.id, bpm = v) }
                    SectionTitle("РАЗМЕР ТАКТА")
                    SignaturePicker(sc.sigNum, sc.sigDen) { n, d -> m.setSceneTempo(sc.id, sig = n to d) }
                }
            },
            confirmButton = { androidx.compose.material3.TextButton({ edit = false }) { Text("Готово", color = C.Accent) } },
        )
    }
}
