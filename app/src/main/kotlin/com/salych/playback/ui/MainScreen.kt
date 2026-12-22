package com.salych.playback.ui

import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.delay

enum class Tab(val title: String) { LIVE("LIVE"), STAGE("STAGE"), PLAYLIST("PLAYLIST"), SETTINGS("⚙") }

@Composable
fun MainScreen(m: AppModel) {
    var tab by rememberSaveable { mutableStateOf(Tab.LIVE) }
    m.debugTab?.let { i -> tab = Tab.entries[i.coerceIn(0, Tab.entries.size - 1)]; m.debugTab = null }
    Box(Modifier.fillMaxSize().background(C.Bg).safeDrawingPadding()) {
        Column(Modifier.fillMaxSize()) {
            TopBar(m, tab) { tab = it }
            Box(Modifier.weight(1f).fillMaxWidth()) {
                when (tab) {
                    Tab.LIVE -> LiveScreen(m)
                    Tab.STAGE -> StageScreen(m)
                    Tab.PLAYLIST -> PlaylistScreen(m)
                    Tab.SETTINGS -> SettingsScreen(m)
                }
            }
        }
        m.importing?.let { job ->
            Column(
                Modifier.align(Alignment.BottomCenter).padding(16.dp).fillMaxWidth()
                    .clip(RoundedCornerShape(6.dp)).background(C.Panel2).padding(12.dp)
            ) {
                Label("Импорт: ${job.label}", color = C.Text, size = 13.sp)
                Vsp(8.dp)
                LinearProgressIndicator(progress = { job.progress }, Modifier.fillMaxWidth(), color = C.Accent, trackColor = C.Cell)
            }
        }
        m.message?.let { msg ->
            LaunchedEffect(msg) { delay(3000); m.message = null }
            Box(
                Modifier.align(Alignment.BottomCenter).padding(16.dp).clip(RoundedCornerShape(6.dp))
                    .background(Color3).clickable { m.message = null }.padding(horizontal = 16.dp, vertical = 12.dp)
            ) { Text(msg, color = C.Text, fontSize = 14.sp) }
        }
    }
}

private val Color3 = androidx.compose.ui.graphics.Color(0xFF444444)

@Composable
private fun TopBar(m: AppModel, tab: Tab, onTab: (Tab) -> Unit) {
    val p = m.play
    val playing = m.song(p.sceneId)
    val pending = m.song(p.pendingId)
    Column(Modifier.fillMaxWidth().background(C.Panel)) {
        Row(Modifier.fillMaxWidth().height(48.dp), verticalAlignment = Alignment.CenterVertically) {
            Box(
                Modifier.fillMaxHeight().width(56.dp).background(if (playing != null || pending != null) C.Stop else C.Cell)
                    .clickable { m.stop() },
                contentAlignment = Alignment.Center,
            ) { Text("■", color = androidx.compose.ui.graphics.Color.White, fontSize = 22.sp) }
            Column(Modifier.weight(1f).padding(horizontal = 10.dp)) {
                when {
                    pending != null -> Blink { a ->
                        Label("ЖДЁТ ТАКТ  ▶ ${pending.title}", color = C.Accent.copy(alpha = a), size = 14.sp, bold = true)
                    }
                    playing != null && p.countingIn -> Label("ОТСЧЁТ  ▶ ${playing.title}", color = C.Accent, size = 14.sp, bold = true)
                    playing != null -> Label("▶ ${playing.title}", color = C.Play, size = 14.sp, bold = true)
                    m.startPoint?.paused == true -> Label("Пауза · ${m.song(m.startPoint?.songId)?.title ?: ""}", color = C.Accent, size = 14.sp)
                    else -> Label("Остановлено", color = C.Dim, size = 14.sp)
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    val tl = if (playing != null) "${fmtTime(p.posSec)} / ${fmtTime(playing.seconds)}   ${fmtBpm(playing.bpm)} · ${playing.sig}  " else ""
                    Label(tl, color = C.Dim, size = 12.sp)
                    if (p.beat >= 0 && playing != null) BeatDots(playing.sigNum, p.beat)
                }
            }
            if (m.glitches.total > 0) {
                Column(Modifier.padding(end = 10.dp).clickable { onTab(Tab.SETTINGS) }, horizontalAlignment = Alignment.End) {
                    Label("⚠ СБОИ", color = C.Stop, size = 11.sp, bold = true)
                    Label("${m.glitches.total}", color = C.Stop, size = 11.sp, bold = true)
                }
            }
            if (m.settings.linkEnabled) {
                Column(Modifier.padding(end = 10.dp), horizontalAlignment = Alignment.End) {
                    Label("LINK", color = C.Link, size = 11.sp, bold = true)
                    Label("${m.linkPeers} · ${fmtBpm(Math.round(m.linkTempo * 10) / 10.0)}", color = C.Link, size = 11.sp)
                }
            }
        }
        Row(Modifier.fillMaxWidth().height(40.dp)) {
            Tab.entries.forEach { t ->
                val sel = t == tab
                Box(
                    Modifier.weight(if (t == Tab.SETTINGS) 0.6f else 1f).fillMaxHeight()
                        .background(if (sel) C.Bg else C.Panel).clickable { onTab(t) },
                    contentAlignment = Alignment.Center,
                ) {
                    Text(t.title, color = if (sel) C.Accent else C.Dim, fontSize = 13.sp, fontWeight = FontWeight.Bold, letterSpacing = 1.sp)
                }
            }
        }
    }
}

/** Мигание для сцен, ожидающих такт. */
@Composable
fun Blink(content: @Composable (Float) -> Unit) {
    val tr = rememberInfiniteTransition(label = "blink")
    val a by tr.animateFloat(0.35f, 1f, infiniteRepeatable(tween(350), RepeatMode.Reverse), label = "a")
    content(a)
}
