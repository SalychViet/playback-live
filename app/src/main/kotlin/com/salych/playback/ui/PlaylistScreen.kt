package com.salych.playback.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.zIndex
import com.salych.playback.data.Song

@Composable
fun PlaylistScreen(m: AppModel) {
    var search by rememberSaveable { mutableStateOf(false) }
    androidx.compose.runtime.LaunchedEffect(m.debugUi) {
        when (m.debugUi) { "search" -> { search = true; m.debugUi = null }; "list" -> { search = false; m.debugUi = null } }
    }
    Column(Modifier.fillMaxSize()) {
        Row(Modifier.fillMaxWidth().height(40.dp).background(C.Panel)) {
            listOf(false to "PLAYLIST", true to "SEARCH").forEach { (v, t) ->
                Box(
                    Modifier.weight(1f).fillMaxHeight().background(if (search == v) C.Panel2 else C.Panel).clickable { search = v },
                    contentAlignment = Alignment.Center,
                ) { Text(t, color = if (search == v) C.Text else C.Dim, fontSize = 13.sp, fontWeight = FontWeight.Bold) }
            }
        }
        if (search) SearchPane(m) else PlaylistPane(m)
    }
}

private val ITEM_H = 56.dp

@Composable
private fun PlaylistPane(m: AppModel) {
    var dialog by remember { mutableStateOf<String?>(null) }   // save | new | load
    val ids = m.playlist.songIds
    Column(Modifier.fillMaxSize()) {
        Row(Modifier.fillMaxWidth().padding(8.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Label(m.playlist.name, color = C.Text, size = 16.sp, bold = true)
                val total = ids.mapNotNull { m.song(it) }.sumOf { it.seconds }
                Label("${ids.size} песен · ${fmtTime(total)}", size = 12.sp)
            }
            Btn("Сохранить") { dialog = "save" }
            Hsp(6.dp)
            Btn("Загрузить") { dialog = "load" }
            Hsp(6.dp)
            Btn("Новый") { dialog = "new" }
        }
        Divider()
        if (ids.isEmpty()) {
            Label("Плейлист пуст. Добавляйте песни во вкладке SEARCH или из сцены в LIVE.", Modifier.padding(16.dp), size = 14.sp)
        }
        DragList(m, ids)
    }
    when (dialog) {
        "save" -> TextDialog("Сохранить плейлист как", m.playlist.name, onDismiss = { dialog = null }) { m.savePlaylist(it); dialog = null }
        "new" -> TextDialog("Новый плейлист", "Setlist", onDismiss = { dialog = null }) { m.newPlaylist(it); dialog = null }
        "load" -> AlertDialog(
            onDismissRequest = { dialog = null },
            containerColor = C.Panel,
            title = { Text("Сохранённые плейлисты", color = C.Text) },
            text = {
                Column(Modifier.verticalScroll(rememberScrollState())) {
                    if (m.savedLists.isEmpty()) Label("Пока нет сохранённых", size = 14.sp)
                    m.savedLists.forEach { name ->
                        Row(Modifier.fillMaxWidth().height(48.dp), verticalAlignment = Alignment.CenterVertically) {
                            Box(Modifier.weight(1f).fillMaxHeight().clickable { m.loadPlaylist(name); dialog = null },
                                contentAlignment = Alignment.CenterStart) { Label(name, color = C.Text, size = 15.sp) }
                            Btn("✕", bg = C.Cell, fg = C.Stop) { m.deletePlaylist(name) }
                        }
                    }
                }
            },
            confirmButton = { TextButton({ dialog = null }) { Text("Закрыть", color = C.Dim) } },
        )
    }
}

/** Список с перетаскиванием за «≡». */
@Composable
private fun DragList(m: AppModel, ids: List<String>) {
    val itemPx = with(LocalDensity.current) { ITEM_H.toPx() }
    var dragIndex by remember { mutableIntStateOf(-1) }
    var dragOffset by remember { mutableFloatStateOf(0f) }
    val idsNow by rememberUpdatedState(ids)
    Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState())) {
        ids.forEachIndexed { i, id -> val s = m.song(id); if (s != null) key(id, i.takeIf { ids.count { it == id } > 1 } ?: -1) {
            val dragging = i == dragIndex
            Row(
                Modifier.fillMaxWidth().height(ITEM_H)
                    .zIndex(if (dragging) 1f else 0f)
                    .graphicsLayer { translationY = if (dragging) dragOffset else 0f }
                    .background(if (dragging) C.Panel2 else if (m.play.sceneId == id) Color(0xFF24402C) else C.Bg),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Box(
                    Modifier.width(48.dp).fillMaxHeight().pointerInput(id) {
                        detectDragGestures(
                            onDragStart = { dragIndex = idsNow.indexOf(id); dragOffset = 0f },
                            onDragEnd = { dragIndex = -1; dragOffset = 0f },
                            onDragCancel = { dragIndex = -1; dragOffset = 0f },
                        ) { ch, d ->
                            ch.consume()
                            dragOffset += d.y
                            val from = dragIndex
                            if (from < 0) return@detectDragGestures
                            if (dragOffset > itemPx / 2 && from < idsNow.size - 1) {
                                m.movePlaylist(from, from + 1); dragIndex = from + 1; dragOffset -= itemPx
                            } else if (dragOffset < -itemPx / 2 && from > 0) {
                                m.movePlaylist(from, from - 1); dragIndex = from - 1; dragOffset += itemPx
                            }
                        }
                    },
                    contentAlignment = Alignment.Center,
                ) { Text("≡", color = C.Dim, fontSize = 24.sp) }
                Text("${i + 1}", color = C.Dim, fontSize = 14.sp, modifier = Modifier.width(28.dp))
                Column(Modifier.weight(1f)) {
                    Label(s.title, color = C.Text, size = 15.sp, bold = true)
                    Label(listOf(s.artist, "${fmtBpm(s.bpm)} BPM", fmtTime(s.seconds)).filter { it.isNotBlank() }.joinToString(" · "), size = 12.sp)
                }
                Box(Modifier.size(44.dp).clickable { m.launch(id) }, contentAlignment = Alignment.Center) {
                    Text("▶", color = C.Play, fontSize = 20.sp)
                }
                Box(Modifier.size(44.dp).clickable { m.removeFromPlaylist(i) }, contentAlignment = Alignment.Center) {
                    Text("✕", color = C.Dim, fontSize = 18.sp)
                }
            }
            Divider()
        } }
    }
}

private fun firstLetter(s: String): Char {
    val c = s.trim().firstOrNull()?.uppercaseChar() ?: '#'
    return if (c in 'A'..'Z') c else '#'
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun SearchPane(m: AppModel) {
    var byArtist by rememberSaveable { mutableStateOf(false) }
    var letter by rememberSaveable { mutableStateOf<Char?>(null) }
    var artist by rememberSaveable { mutableStateOf<String?>(null) }
    val songs = m.lib.songs
    Column(Modifier.fillMaxSize()) {
        Row(Modifier.fillMaxWidth().padding(8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Btn("Song", Modifier.weight(1f), bg = if (!byArtist) C.Accent else C.Panel2, fg = if (!byArtist) Color.Black else C.Text) {
                byArtist = false; letter = null; artist = null
            }
            Btn("Artist", Modifier.weight(1f), bg = if (byArtist) C.Accent else C.Panel2, fg = if (byArtist) Color.Black else C.Text) {
                byArtist = true; letter = null; artist = null
            }
        }
        val keyOf: (Song) -> String = { if (byArtist) it.artist else it.title }
        val present = songs.filter { keyOf(it).isNotBlank() }.map { firstLetter(keyOf(it)) }.toSet()
        if (letter == null) {
            // ---- алфавит ----
            FlowRow(
                Modifier.fillMaxWidth().padding(8.dp).verticalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp),
                maxItemsInEachRow = 6,
            ) {
                (('A'..'Z') + '#').forEach { ch ->
                    val has = ch in present
                    Box(
                        Modifier.weight(1f).height(56.dp).clip(RoundedCornerShape(6.dp))
                            .background(if (has) C.Panel2 else C.Panel)
                            .clickable(enabled = has) { letter = ch; artist = null },
                        contentAlignment = Alignment.Center,
                    ) { Text("$ch", color = if (has) C.Text else C.Faint, fontSize = 22.sp, fontWeight = FontWeight.Bold) }
                }
            }
        } else {
            Row(Modifier.fillMaxWidth().padding(horizontal = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                Btn("◀ ${if (artist != null) letter.toString() else "A–Z"}") { if (artist != null) artist = null else letter = null }
                Hsp(12.dp)
                Label(artist ?: (if (byArtist) "Артисты на «$letter»" else "Песни на «$letter»"), color = C.Text, size = 16.sp, bold = true)
            }
            Vsp(6.dp)
            Divider()
            Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState())) {
                if (byArtist && artist == null) {
                    songs.map { it.artist.trim() }.filter { it.isNotEmpty() && firstLetter(it) == letter }
                        .distinctBy { it.lowercase() }.sortedBy { it.lowercase() }.forEach { a ->
                            val n = songs.count { it.artist.trim().equals(a, true) }
                            Row(Modifier.fillMaxWidth().height(ITEM_H).clickable { artist = a }.padding(horizontal = 16.dp),
                                verticalAlignment = Alignment.CenterVertically) {
                                Label(a, Modifier.weight(1f), color = C.Text, size = 16.sp, bold = true)
                                Label("$n ▸", size = 14.sp)
                            }
                            Divider()
                        }
                } else {
                    val list = if (byArtist) songs.filter { it.artist.trim().equals(artist, true) }.sortedBy { it.title.lowercase() }
                    else songs.filter { firstLetter(it.title) == letter }.sortedBy { it.title.lowercase() }
                    list.forEach { s ->
                        val count = m.playlist.songIds.count { it == s.id }
                        Row(
                            Modifier.fillMaxWidth().height(ITEM_H).clickable {
                                m.addToPlaylist(s.id); m.message = "В плейлист: ${s.title}"
                            }.padding(horizontal = 16.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Column(Modifier.weight(1f)) {
                                Label(s.title, color = C.Text, size = 16.sp, bold = true)
                                Label(listOf(s.artist, "${fmtBpm(s.bpm)} BPM", fmtTime(s.seconds)).filter { it.isNotBlank() }.joinToString(" · "), size = 12.sp)
                            }
                            Text(if (count > 0) "✓ в листе" else "+ добавить", color = if (count > 0) C.Play else C.Accent, fontSize = 13.sp)
                        }
                        Divider()
                    }
                }
            }
        }
    }
}
