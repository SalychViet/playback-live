package com.salych.playback.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

@Composable
fun StageScreen(m: AppModel) {
    val order = m.stageOrder
    val p = m.play
    val cur = m.song(p.sceneId)
    val focus = p.pendingId ?: p.sceneId ?: m.lastScene
    val next = m.nextAfter(focus)
    Column(Modifier.fillMaxSize().padding(8.dp)) {
        // ---- сейчас играет ----
        Column(
            Modifier.fillMaxWidth().clip(RoundedCornerShape(8.dp)).background(C.Panel).padding(12.dp)
        ) {
            val shown = cur ?: m.song(m.startPoint?.songId) ?: m.song(focus)
            if (shown != null) {
                val sp = m.startPoint?.takeIf { it.songId == shown.id }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(shown.title, Modifier.weight(1f), color = if (cur != null) C.Play else C.Text, fontSize = 24.sp,
                        fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    if (cur == null) Label(if (sp?.paused == true) "ПАУЗА" else if (p.pendingId != null) "ЖДЁМ…" else "СТОП",
                        color = if (sp?.paused == true) C.Accent else C.Dim, size = 13.sp, bold = true)
                }
                Row {
                    Label(listOf(shown.artist, "${fmtBpm(shown.bpm)} BPM · ${shown.sig}").filter { it.isNotBlank() }.joinToString(" · "), size = 13.sp)
                    Box(Modifier.weight(1f))
                    val pos = if (cur != null) p.posSec else (sp?.sec ?: 0.0) * m.ratioFor(shown)
                    Text(fmtTime(pos) + "  −" + fmtTime((shown.seconds - pos).coerceAtLeast(0.0)), color = C.Text, fontSize = 14.sp, fontWeight = FontWeight.Bold)
                }
                Vsp(6.dp)
                StageTimeline(m, shown)
            } else {
                Text("Тишина", color = C.Dim, fontSize = 22.sp, fontWeight = FontWeight.Bold)
                Label(if (order.isEmpty()) "Нет песен: добавьте сцены в LIVE" else "Нажмите песню, чтобы запустить", size = 14.sp)
            }
            Vsp(8.dp)
            Label(if (next != null) "Далее: ${next.title}" else "Далее: —", color = C.Accent, size = 14.sp, bold = true)
            Vsp(10.dp)
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Btn("■  STOP", Modifier.weight(1f).height(56.dp), bg = C.Stop, fg = Color.White, size = 18.sp) { m.stop() }
                Btn("NEXT  ▶", Modifier.weight(1f).height(56.dp), bg = Color(0xFF2F6E3F), fg = Color.White, size = 18.sp,
                    enabled = next != null) { m.launchNext() }
            }
        }
        Vsp(8.dp)
        Label(if (m.playlist.songIds.isEmpty()) "Все сцены" else "Плейлист: ${m.playlist.name}", size = 12.sp)
        Vsp(4.dp)
        // ---- кнопки песен ----
        LazyVerticalGrid(
            GridCells.Adaptive(150.dp),
            Modifier.weight(1f),
            contentPadding = PaddingValues(bottom = 8.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            itemsIndexed(order, key = { i, s -> "$i-${s.id}" }) { i, s ->
                val playing = p.sceneId == s.id
                val pending = p.pendingId == s.id
                val isNext = !playing && !pending && next?.id == s.id
                val bg = when {
                    playing -> Color(0xFF2F6E3F)
                    else -> C.Panel2
                }
                val content: @Composable (Float) -> Unit = { a ->
                    Column(
                        Modifier.fillMaxWidth().height(96.dp).clip(RoundedCornerShape(8.dp)).background(bg)
                            .border(2.dp, when {
                                pending -> C.Play.copy(alpha = a)
                                isNext -> C.Accent
                                else -> Color.Transparent
                            }, RoundedCornerShape(8.dp))
                            .clickable { m.launch(s.id) }.padding(10.dp),
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text("${i + 1}", color = C.Dim, fontSize = 13.sp, fontWeight = FontWeight.Bold)
                            Box(Modifier.weight(1f))
                            Text("${fmtBpm(s.bpm)} BPM · ${s.sig}", color = C.Dim, fontSize = 12.sp)
                        }
                        Text((if (playing) "▶ " else "") + s.title, color = Color.White, fontSize = 17.sp, fontWeight = FontWeight.Bold,
                            maxLines = 2, overflow = TextOverflow.Ellipsis)
                        Label(s.artist, size = 12.sp)
                    }
                }
                if (pending) Blink(content) else content(1f)
            }
        }
    }
}
