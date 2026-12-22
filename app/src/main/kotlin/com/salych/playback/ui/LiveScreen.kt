package com.salych.playback.ui

import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.salych.playback.data.Fader
import com.salych.playback.data.MAX_TRACKS
import com.salych.playback.data.Song
import com.salych.playback.data.Track

private val SCENE_W_MIN = 108.dp
private val ROW_H = 54.dp
private val HEADER_H = 40.dp

@Composable
fun LiveScreen(m: AppModel) {
    var showMixer by rememberSaveable { mutableStateOf(true) }
    var editTrack by remember { mutableStateOf<String?>(null) }
    var editScene by remember { mutableStateOf<String?>(null) }
    var clipMenu by remember { mutableStateOf<Pair<String, String>?>(null) }
    var importTarget by remember { mutableStateOf<Pair<String, String>?>(null) }
    var trim by remember { mutableStateOf<Pair<String, String?>?>(null) }

    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris: List<Uri> ->
        val t = importTarget
        if (t != null && uris.isNotEmpty()) m.importClips(t.first, t.second, uris)
        importTarget = null
    }
    fun pick(songId: String, trackId: String) {
        importTarget = songId to trackId
        picker.launch(arrayOf("audio/*"))
    }

    androidx.compose.runtime.LaunchedEffect(m.debugUi) {
        val c = m.debugUi ?: return@LaunchedEffect
        val n = c.substringAfter(':').toIntOrNull() ?: 0
        when {
            c.startsWith("scene:") -> { trim = null; editScene = m.lib.songs.getOrNull(n)?.id; m.debugUi = null }
            c.startsWith("trim:") -> { editScene = null; trim = m.lib.songs.getOrNull(n)?.id?.let { it to null }; m.debugUi = null }
            c == "close" -> { editScene = null; trim = null; clipMenu = null; m.debugUi = null }
        }
    }
    val tracks = m.lib.tracks
    BoxWithConstraints(Modifier.fillMaxSize()) {
        // Колонку сцен можно растянуть влево (ручка в заголовке), чтобы видеть названия песен целиком.
        var dragW by remember { mutableStateOf<Float?>(null) }
        val maxScene = (maxWidth * 0.75f).coerceAtLeast(SCENE_W_MIN)
        val SCENE_W = (dragW ?: m.settings.sceneWidth).dp.coerceIn(SCENE_W_MIN, maxScene)
        val density = LocalDensity.current
        // Треки делят ширину экрана поровну; узкими (меньше 60 dp) не делаем — тогда прокрутка вбок.
        val plus = if (tracks.size < MAX_TRACKS) 40.dp else 0.dp
        val trackW: Dp = ((maxWidth - SCENE_W - plus) / tracks.size.coerceAtLeast(1)).coerceAtLeast(60.dp)
        // Треки прокручиваются вбок (общая прокрутка во всех строках), колонка сцен закреплена справа.
        val hs = rememberScrollState()
        Box(Modifier.fillMaxSize()) {
            Column(Modifier.fillMaxSize()) {
                // ---- заголовки треков ----
                Row(Modifier.height(HEADER_H)) {
                  Row(Modifier.weight(1f).fillMaxHeight().horizontalScroll(hs)) {
                    tracks.forEach { t ->
                        Box(
                            Modifier.width(trackW).fillMaxHeight().padding(1.dp).background(t.color.color())
                                .clickable { editTrack = t.id }.padding(horizontal = 6.dp),
                            contentAlignment = Alignment.CenterStart,
                        ) { Label(t.name, color = t.color.color().onColor(), size = 12.sp, bold = true) }
                    }
                    if (tracks.size < MAX_TRACKS) {
                        Box(
                            Modifier.width(40.dp).fillMaxHeight().padding(1.dp).background(C.Panel2).clickable { m.addTrack() },
                            contentAlignment = Alignment.Center,
                        ) { Text("+", color = C.Text, fontSize = 20.sp) }
                    }
                  }
                    Row(Modifier.width(SCENE_W).fillMaxHeight().padding(1.dp).background(C.Panel2)) {
                        // ручка: тянуть влево — шире, вправо — уже
                        Box(
                            Modifier.width(22.dp).fillMaxHeight().background(C.Cell)
                                .pointerInput(maxScene) {
                                    detectHorizontalDragGestures(
                                        onDragStart = { dragW = SCENE_W.value },
                                        onDragEnd = { dragW?.let { w -> m.updateSettings { it.copy(sceneWidth = w) } }; dragW = null },
                                        onDragCancel = { dragW = null },
                                    ) { ch, dx ->
                                        ch.consume()
                                        val dDp = with(density) { dx.toDp().value }
                                        dragW = ((dragW ?: SCENE_W.value) - dDp).coerceIn(SCENE_W_MIN.value, maxScene.value)
                                    }
                                },
                            contentAlignment = Alignment.Center,
                        ) { Text("⟷", color = C.Dim, fontSize = 12.sp) }
                        Box(
                            Modifier.weight(1f).fillMaxHeight().clickable { showMixer = !showMixer }.padding(horizontal = 6.dp),
                            contentAlignment = Alignment.CenterStart,
                        ) { Label(if (showMixer) "Сцены · MIX ▾" else "Сцены · MIX ▸", color = C.Text, size = 12.sp, bold = true) }
                    }
                }
                // ---- сцены ----
                val extra = if (tracks.size < MAX_TRACKS) 40.dp else 0.dp
                Column(Modifier.weight(1f).verticalScroll(rememberScrollState())) {
                    m.lib.songs.forEachIndexed { idx, s ->
                        SceneRow(m, idx, s, tracks, trackW, extra, SCENE_W, hs,
                            onEmpty = { tid -> pick(s.id, tid) },
                            onClip = { tid -> clipMenu = s.id to tid },
                            onEdit = { editScene = s.id })
                    }
                    Row(Modifier.height(ROW_H)) {
                        Box(Modifier.weight(1f))
                        Box(
                            Modifier.width(SCENE_W).fillMaxHeight().padding(2.dp).clip(RoundedCornerShape(4.dp))
                                .background(C.Panel2).clickable { m.addSong() },
                            contentAlignment = Alignment.Center,
                        ) { Label(if (MAX_SONGS > 0) "+ Сцена ${m.lib.songs.size}/$MAX_SONGS" else "+ Сцена", color = if (m.trialFull) C.Dim else C.Text, size = 13.sp, bold = true) }
                    }
                    if (MAX_SONGS > 0) {
                        Text("Playback Live TRY: до $MAX_SONGS песен, все функции без ограничения по времени. Полная версия — в Telegram-боте, где вы скачали TRY.",
                            Modifier.fillMaxWidth().padding(12.dp), color = C.Accent, fontSize = 12.sp)
                    }
                    if (m.lib.songs.isEmpty()) {
                        Text("Нажмите «+ Сцена», затем пустую ячейку трека, чтобы выбрать аудиофайл",
                            Modifier.fillMaxWidth().padding(12.dp), color = C.Dim, fontSize = 13.sp)
                    }
                }
                if (showMixer) Mixer(m, tracks, trackW, extra, SCENE_W, hs)
            }
        }
    }

    editTrack?.let { id ->
        m.lib.tracks.firstOrNull { it.id == id }?.let { t -> TrackDialog(m, t) { editTrack = null } } ?: run { editTrack = null }
    }
    editScene?.let { id ->
        m.song(id)?.let { s -> SceneDialog(m, s, onTrim = { editScene = null; trim = s.id to null }) { editScene = null } }
            ?: run { editScene = null }
    }
    trim?.let { (sid, tid) -> TrimEditor(m, sid, tid) { trim = null } }
    clipMenu?.let { (sid, tid) ->
        val s = m.song(sid)
        val c = s?.clips?.get(tid)
        if (c == null) clipMenu = null else {
            AlertDialog(
                onDismissRequest = { clipMenu = null },
                containerColor = C.Panel,
                title = { Text(c.name, color = C.Text) },
                text = {
                    Column {
                        Text("${fmtTime(c.seconds)} · ${c.sampleRate} Hz · ${if (c.channels == 1) "моно" else "стерео"}", color = C.Dim)
                        if (c.trimmed) Text("Звучит ${fmtPrecise(c.startSec)} – ${fmtPrecise(c.endEff)}", color = C.Dim)
                        Vsp(12.dp)
                        Btn("✂  Начало / конец / громкость", Modifier.fillMaxWidth()) { clipMenu = null; trim = sid to tid }
                    }
                },
                confirmButton = {
                    TextButton({ clipMenu = null; pick(sid, tid) }) { Text("Заменить", color = C.Accent) }
                },
                dismissButton = {
                    TextButton({ m.removeClip(sid, tid); clipMenu = null }) { Text("Удалить", color = C.Stop) }
                },
            )
        }
    }
}

@Composable
private fun SceneRow(
    m: AppModel, idx: Int, s: Song, tracks: List<Track>, trackW: Dp, extra: Dp, SCENE_W: Dp,
    hs: androidx.compose.foundation.ScrollState,
    onEmpty: (String) -> Unit, onClip: (String) -> Unit, onEdit: () -> Unit,
) {
    val playing = m.play.sceneId == s.id
    val pending = m.play.pendingId == s.id
    val progress = if (playing && s.seconds > 0) (m.play.posSec / s.seconds).toFloat().coerceIn(0f, 1f) else 0f
    Row(Modifier.height(ROW_H)) {
      Row(Modifier.weight(1f).fillMaxHeight().horizontalScroll(hs)) {
        tracks.forEach { t ->
            val c = s.clips[t.id]
            val col = t.color.color()
            Box(Modifier.width(trackW).fillMaxHeight().padding(1.dp)) {
                if (c == null) {
                    Box(Modifier.fillMaxSize().background(C.Panel).clickable { onEmpty(t.id) }, contentAlignment = Alignment.Center) {
                        Text("+", color = C.Faint, fontSize = 16.sp)
                    }
                } else {
                    val clipSec = c.seconds * s.timeRatio
                    val clipPlaying = playing && m.play.posSec < clipSec
                    Box(
                        Modifier.fillMaxSize().background(if (clipPlaying) col else col.copy(alpha = 0.45f))
                            .clickable { onClip(t.id) }.padding(horizontal = 5.dp, vertical = 3.dp)
                    ) {
                        val fg = if (clipPlaying) col.onColor() else C.Text
                        Column {
                            Label((if (clipPlaying) "▶ " else "") + (if (c.trimmed) "✂ " else "") + c.name, color = fg, size = 11.sp, bold = true)
                            Label(fmtTime(clipSec), color = fg.copy(alpha = 0.7f), size = 10.sp)
                        }
                        if (clipPlaying) {
                            val p = (m.play.posSec / clipSec).toFloat().coerceIn(0f, 1f)
                            Box(Modifier.align(Alignment.BottomStart).fillMaxWidth(p).height(3.dp).background(fg.copy(alpha = 0.8f)))
                        }
                    }
                }
            }
        }
        if (extra > 0.dp) Box(Modifier.width(extra))
      }
        // ---- кнопка сцены ----
        Row(
            Modifier.width(SCENE_W).fillMaxHeight().padding(1.dp)
                .background(if (playing) Color(0xFF24402C) else C.Panel2),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(
                Modifier.width(40.dp).fillMaxHeight().clickable { m.launch(s.id) },
                contentAlignment = Alignment.Center,
            ) {
                if (pending) Blink { a -> Text("▶", color = C.Play.copy(alpha = a), fontSize = 22.sp) }
                else Text("▶", color = if (playing) C.Play else C.Text, fontSize = 22.sp)
            }
            Column(Modifier.weight(1f).fillMaxHeight().clickable(onClick = onEdit).padding(end = 4.dp), verticalArrangement = Arrangement.Center) {
                Label("${idx + 1}. ${s.title}", color = C.Text, size = if (SCENE_W > 160.dp) 14.sp else 12.sp, bold = true)
                val wp = m.warpProgress[s.id]
                val warpTag = when {
                    wp != null -> " · ⏳${(wp * 100).toInt()}%"
                    s.warped -> " · W" + (if (s.transpose != 0) (if (s.transpose > 0) " +" else " ") + s.transpose else "")
                    else -> ""
                }
                Label("${fmtBpm(s.bpm)} BPM · ${s.sig}" + warpTag + if (s.artist.isNotBlank()) " · ${s.artist}" else "", color = C.Accent.copy(alpha = 0.85f), size = 10.sp)
                if (playing) Box(Modifier.fillMaxWidth(progress).height(2.dp).background(C.Play))
            }
        }
    }
}

@Composable
private fun Mixer(m: AppModel, tracks: List<Track>, trackW: Dp, extra: Dp, SCENE_W: Dp, hs: androidx.compose.foundation.ScrollState) {
    val meters = m.meters
    val outs = m.outChannels
    Row(Modifier.height(285.dp).background(C.Panel)) {
      Row(Modifier.weight(1f).fillMaxHeight().horizontalScroll(hs)) {
        tracks.forEachIndexed { i, t ->
            val col = t.color.color()
            Column(
                Modifier.width(trackW).fillMaxHeight().padding(horizontal = 3.dp, vertical = 4.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Box(Modifier.fillMaxWidth().height(3.dp).background(col))
                Vsp(2.dp)
                Label(panLabel(t.pan), size = 10.sp)
                PanSlider(t.pan, col, Modifier.fillMaxWidth().height(20.dp)) { v -> m.updateTrack(t.id) { it.copy(pan = v) } }
                VFader(t.volume, col, meters.getOrElse(i) { 0f }, Modifier.weight(1f).fillMaxWidth(), Fader.UNITY) { v ->
                    m.updateTrack(t.id) { it.copy(volume = v) }
                }
                Label(Fader.db(t.volume), color = C.Text, size = 10.sp)
                Vsp(3.dp)
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(3.dp)) {
                    Toggle("M", t.mute, Color(0xFFFFD43B), Modifier.weight(1f)) { m.updateTrack(t.id) { it.copy(mute = !it.mute) } }
                    Toggle("S", t.solo, Color(0xFF63A7FF), Modifier.weight(1f)) { m.updateTrack(t.id) { it.copy(solo = !it.solo) } }
                }
                Vsp(3.dp)
                Toggle("CUE", t.cue, C.Link, Modifier.fillMaxWidth()) { m.updateTrack(t.id) { it.copy(cue = !it.cue) } }
                Vsp(3.dp)
                val folded = t.output.last >= outs
                Label("→ " + (if (folded) "1-2" else t.output.label), size = 10.sp)
            }
        }
        if (extra > 0.dp) Box(Modifier.width(extra))
      }
        MetroStrip(m, Modifier.width(SCENE_W).fillMaxHeight().background(C.Panel2))
    }
}

@Composable
private fun TrackDialog(m: AppModel, t: Track, onClose: () -> Unit) {
    var name by remember { mutableStateOf(t.name) }
    var confirmDelete by remember { mutableStateOf(false) }
    AlertDialog(
        onDismissRequest = { m.updateTrack(t.id) { it.copy(name = name.ifBlank { t.name }) }; onClose() },
        containerColor = C.Panel,
        title = { Text("Трек", color = C.Text) },
        text = {
            Column {
                OutlinedTextField(name, { name = it }, label = { Text("Название") }, singleLine = true, colors = fieldColors())
                Vsp(12.dp)
                ColorRow(t.color) { c -> m.updateTrack(t.id) { it.copy(color = c) } }
                Vsp(12.dp)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Btn("◀ Влево") { m.moveTrack(t.id, -1) }
                    Btn("Вправо ▶") { m.moveTrack(t.id, 1) }
                }
                Vsp(8.dp)
                Label("Выход: ${t.output.label} (меняется в ⚙ Настройках)", size = 12.sp)
                if (m.lib.tracks.size > 1) {
                    Vsp(12.dp)
                    if (!confirmDelete) Btn("Удалить трек", bg = C.Cell, fg = C.Stop) { confirmDelete = true }
                    else Btn("Точно удалить вместе с клипами?", bg = C.Stop, fg = Color.White) { m.removeTrack(t.id); onClose() }
                }
            }
        },
        confirmButton = {
            TextButton({ m.updateTrack(t.id) { it.copy(name = name.ifBlank { t.name }) }; onClose() }) { Text("Готово", color = C.Accent) }
        },
    )
}

@Composable
fun SceneDialog(m: AppModel, s: Song, onTrim: () -> Unit, onClose: () -> Unit) {
    var title by remember { mutableStateOf(s.title) }
    var artist by remember { mutableStateOf(s.artist) }
    var confirmDelete by remember { mutableStateOf(false) }
    fun save() {
        m.updateSong(s.id) { it.copy(title = title.ifBlank { s.title }, artist = artist.trim()) }
    }
    AlertDialog(
        onDismissRequest = { save(); onClose() },
        containerColor = C.Panel,
        title = { Text("Сцена / песня", color = C.Text) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                OutlinedTextField(title, { title = it }, label = { Text("Название песни") }, singleLine = true, colors = fieldColors())
                OutlinedTextField(artist, { artist = it }, label = { Text("Артист") }, singleLine = true, colors = fieldColors())
                SectionTitle("ТЕМП СЦЕНЫ")
                TempoEditor(s.bpm) { v -> m.setSceneTempo(s.id, bpm = v) }
                WarpSection(m, s)
                SectionTitle("РАЗМЕР ТАКТА")
                SignaturePicker(s.sigNum, s.sigDen) { n, d -> m.setSceneTempo(s.id, sig = n to d) }
                Vsp(6.dp)
                Label("Метроном и отсчёт во время песни идут в этом темпе и размере", size = 11.sp)
                Vsp(12.dp)
                if (s.clips.isNotEmpty()) {
                    Btn("✂  Клипы: начало, конец, громкость", Modifier.fillMaxWidth()) { save(); onTrim() }
                    Vsp(8.dp)
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Btn("▲ Выше") { m.moveSong(s.id, -1) }
                    Btn("▼ Ниже") { m.moveSong(s.id, 1) }
                }
                Vsp(8.dp)
                Btn("+ В плейлист «${m.playlist.name}»") { m.addToPlaylist(s.id); m.message = "Добавлено: ${s.title}" }
                Vsp(12.dp)
                if (!confirmDelete) Btn("Удалить сцену", bg = C.Cell, fg = C.Stop) { confirmDelete = true }
                else Btn("Точно удалить вместе с клипами?", bg = C.Stop, fg = Color.White) { m.deleteSong(s.id); onClose() }
            }
        },
        confirmButton = { TextButton({ save(); onClose() }) { Text("Готово", color = C.Accent) } },
    )
}


/** Варпинг сцены: аудио следует темпу сцены и/или сдвиг тона. */
@Composable
private fun WarpSection(m: AppModel, s: Song) {
    SectionTitle("ВАРПИНГ АУДИО")
    val follow = s.followTempo
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        Toggle(if (follow) "ТЕМП: ВКЛ" else "ТЕМП: ВЫКЛ", follow, C.Link, Modifier.weight(1f)) { m.setWarp(s.id, follow = !follow) }
    }
    Vsp(4.dp)
    if (follow) {
        Label("Исходный темп аудиофайлов (в каком темпе они записаны):", size = 11.sp)
        Vsp(4.dp)
        TempoEditor(if (s.origBpm > 0) s.origBpm else s.bpm) { v -> m.setWarp(s.id, origBpm = v) }
        if (s.origBpm <= 0) Label("Сейчас считается, что аудио записано в темпе сцены", size = 11.sp)
        val pct = 100.0 / s.timeRatio
        Vsp(4.dp)
        Label("Скорость: ${"%.1f".format(pct)}%" + if (pct < 75 || pct > 150) " — сильное растяжение, возможны артефакты" else "",
            color = if (pct < 75 || pct > 150) C.Stop else C.Dim, size = 11.sp)
    } else {
        Label("Выключено: темп сцены меняет только метроном, аудио играет как записано", size = 11.sp)
    }
    Vsp(8.dp)
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        Label("Тональность", color = C.Text, size = 13.sp, bold = true, modifier = Modifier.width(96.dp))
        Btn("−", Modifier.width(44.dp)) { m.setWarp(s.id, transpose = s.transpose - 1) }
        Text((if (s.transpose > 0) "+" else "") + s.transpose, color = if (s.transpose == 0) C.Dim else C.Text,
            fontSize = 16.sp, fontWeight = FontWeight.Bold, modifier = Modifier.width(40.dp).clickable { m.setWarp(s.id, transpose = 0) })
        Btn("+", Modifier.width(44.dp)) { m.setWarp(s.id, transpose = s.transpose + 1) }
        Label("полутонов", size = 11.sp)
    }
    Vsp(6.dp)
    val wp = m.warpProgress[s.id]
    Label(
        when {
            wp != null -> "Пересчёт аудио… ${(wp * 100).toInt()}%"
            !s.warped -> "Аудио играет как есть"
            m.warpReady(s) -> "Готово: аудио пересчитано"
            else -> "Ждёт пересчёта…"
        },
        color = if (wp != null) C.Accent else C.Dim, size = 11.sp,
    )
}
