package com.salych.playback.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.salych.playback.data.Output

@Composable
fun SettingsScreen(m: AppModel) {
    val st = m.status
    val s = m.settings
    val sst = rememberScrollState()
    androidx.compose.runtime.LaunchedEffect(m.debugUi) {
        val c = m.debugUi ?: return@LaunchedEffect
        if (c.startsWith("scroll:")) { sst.animateScrollTo(c.substringAfter(':').toIntOrNull() ?: 0, androidx.compose.animation.core.tween(1200)); m.debugUi = null }
    }
    Column(Modifier.fillMaxSize().verticalScroll(sst).padding(horizontal = 12.dp, vertical = 4.dp)) {
        // ---------- звуковая карта ----------
        SectionTitle("ЗВУКОВАЯ КАРТА")
        m.devices.forEach { d ->
            val sel = d.key == s.deviceKey
            Row(
                Modifier.fillMaxWidth().height(44.dp).clickable { m.updateSettings { it.copy(deviceKey = d.key) } },
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(if (sel) "◉" else "○", color = if (sel) C.Accent else C.Dim, fontSize = 18.sp)
                Hsp(10.dp)
                Label(d.label, color = C.Text, size = 14.sp)
            }
        }
        Vsp(4.dp)
        Label(
            if (st.ok) "Открыто: ${st.name} · ${st.channels} вых. · ${st.sampleRate} Hz · буфер ${st.bufferMs} мс" else "Ошибка вывода: ${st.error}",
            color = if (st.ok) C.Play else C.Stop, size = 12.sp,
        )
        st.error?.takeIf { st.ok }?.let { Label(it, color = C.Accent, size = 12.sp) }
        Vsp(4.dp)
        Btn("Обновить список") { m.openOutput(force = true) }

        SectionTitle("НАДЁЖНОСТЬ ЗВУКА")
        ReliabilityBlock(m)

        SectionTitle("ТЕСТ ВЫХОДОВ")
        Label("Три коротких сигнала только в выбранный выход. Так видно, куда реально идёт звук.", size = 12.sp)
        Vsp(6.dp)
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            for (c in 0 until maxOf(st.channels, 2)) Btn("${c + 1}", size = 16.sp) { m.testOutput(c) }
        }
        if (st.channels > 2 || s.channelMode == 3) {
            Vsp(10.dp)
            Label("Режим каналов карты", color = C.Text, size = 14.sp, bold = true)
            Vsp(4.dp)
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                listOf(0 to "Индексный", 1 to "Quad", 2 to "Quad DSP", 3 to "Прямой USB").forEach { (v, l) ->
                    Btn(l, bg = if (s.channelMode == v) C.Accent else C.Panel2, fg = if (s.channelMode == v) Color.Black else C.Text) {
                        m.updateSettings { it.copy(channelMode = v) }
                    }
                }
            }
            Label("Если звук с выходов 3-4 слышен и на 1-2 (или наоборот) — выберите «Прямой USB»: приложение будет передавать звук в карту само, минуя Android.", size = 12.sp,
                modifier = Modifier.padding(top = 4.dp))
        }
        if (st.diag.isNotEmpty()) {
            Vsp(10.dp)
            Label("Диагностика", color = C.Text, size = 14.sp, bold = true)
            Text(st.diag, color = C.Dim, fontSize = 11.sp, lineHeight = 14.sp)
        }

        SectionTitle("БУФЕР (ЗАДЕРЖКА)")
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            listOf(2, 4, 8, 16).forEach { b ->
                Btn("${b * 10} мс", bg = if (s.bufferBlocks == b) C.Accent else C.Panel2,
                    fg = if (s.bufferBlocks == b) Color.Black else C.Text) { m.updateSettings { it.copy(bufferBlocks = b) } }
            }
        }
        Label("Если есть щелчки и пропуски — увеличьте буфер. Для плейбеков задержка не важна.", size = 12.sp,
            modifier = Modifier.padding(top = 4.dp))

        // ---------- маршрутизация ----------
        SectionTitle("МАРШРУТИЗАЦИЯ")
        Label("Каждый трек и метроном можно отправить на любую пару выходов или на один выход карты (моно). " +
            "Например: метроном → 3-4 (наушники), минус → 1-2 (зал).", size = 12.sp)
        Vsp(8.dp)
        val opts = Output.options(maxOf(st.channels, 2))
        m.lib.tracks.forEach { t ->
            RouteRow(t.name, t.color.color(), t.output, opts) { m.setTrackOutput(t.id, it) }
        }
        RouteRow("Метроном", MetroColor, m.lib.metro.output, opts) { o -> m.updateMetro { it.copy(output = o) } }
        RouteRow("CUE", C.Link, m.lib.cue.output, opts) { o -> m.updateCue { it.copy(output = o) } }
        Label("CUE — выход для наушников. Сюда идут треки с включённой кнопкой CUE в микшере LIVE " +
            "(до фейдера и Mute: в зале трек можно заглушить, а в ушах оставить). Метроном направьте туда же.", size = 12.sp,
            modifier = Modifier.padding(top = 4.dp))
        Vsp(6.dp)
        Label("Громкость CUE: ${com.salych.playback.data.Fader.db(m.lib.cue.volume)} дБ", color = C.Text, size = 13.sp)
        Slider(
            m.lib.cue.volume, { v -> m.updateCue { it.copy(volume = v) } }, valueRange = 0f..1f,
            colors = SliderDefaults.colors(thumbColor = C.Link, activeTrackColor = C.Link, inactiveTrackColor = C.Cell),
        )
        Label("Пары: стерео (L → первый выход, R → второй). Одиночные: сигнал сводится в моно.", size = 12.sp,
            modifier = Modifier.padding(top = 4.dp))

        // ---------- что на каком выходе ----------
        SectionTitle("ВЫХОДЫ КАРТЫ")
        // Музыка с выхода, которого нет на карте, играет на 1-2 (как в движке).
        val sources = m.lib.tracks.map { Triple(it.name, it.color.color(), if (it.output.last >= st.channels) Output.MAIN else it.output) } +
            Triple("Метроном", MetroColor, m.lib.metro.output) +
            m.lib.tracks.filter { it.cue }.map { Triple("${it.name} CUE", C.Link, m.lib.cue.output) }
        for (ch in 0 until maxOf(st.channels, 2)) {
            val on = sources.filter { (_, _, o) -> ch == o.first || (!o.mono && ch == o.first + 1) }
            Row(Modifier.fillMaxWidth().padding(vertical = 3.dp), verticalAlignment = Alignment.CenterVertically) {
                Box(
                    Modifier.size(36.dp).clip(RoundedCornerShape(4.dp)).background(C.Panel2),
                    contentAlignment = Alignment.Center,
                ) { Text("${ch + 1}", color = C.Text, fontSize = 15.sp, fontWeight = FontWeight.Bold) }
                Hsp(8.dp)
                Row(Modifier.weight(1f).horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    if (on.isEmpty()) Label("—", size = 13.sp)
                    on.forEach { (name, col, o) ->
                        val side = if (o.mono) "" else if (ch == o.first) " L" else " R"
                        Box(Modifier.clip(RoundedCornerShape(4.dp)).background(col).padding(horizontal = 8.dp, vertical = 5.dp)) {
                            Text(name + side, color = col.onColor(), fontSize = 12.sp, fontWeight = FontWeight.Bold)
                        }
                    }
                }
            }
        }
        val folded = m.lib.tracks.filter { it.output.last >= st.channels }
        if (folded.isNotEmpty()) {
            Label("Нет выхода ${folded.first().output.label} на карте — играют на 1-2: " + folded.joinToString { it.name },
                color = C.Accent, size = 12.sp, modifier = Modifier.padding(top = 4.dp))
        }
        val lost = sources.filter { it.third.last >= st.channels }
        if (lost.isNotEmpty()) {
            Label("Не звучат (нет такого выхода на карте): " + lost.joinToString { it.first }, color = C.Stop, size = 12.sp,
                modifier = Modifier.padding(top = 4.dp))
        }

        // ---------- метроном ----------
        SectionTitle("МЕТРОНОМ")
        val mt = m.lib.metro
        SwitchRow("Метроном ON", "Клик звучит всю песню. OFF — только отсчёт перед песней (если задан)", mt.inSong) { v ->
            m.updateMetro { it.copy(inSong = v) }
        }
        Vsp(4.dp)
        Label("Отсчёт перед песней", color = C.Text, size = 14.sp, bold = true)
        Vsp(4.dp)
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            listOf(0 to "нет", 1 to "1 такт", 2 to "2 такта", 4 to "4 такта").forEach { (n, l) ->
                Btn(l, bg = if (mt.countInBars == n) C.Accent else C.Panel2, fg = if (mt.countInBars == n) Color.Black else C.Text) {
                    m.updateMetro { it.copy(countInBars = n) }
                }
            }
        }
        Label("Темп и размер метронома берутся из запущенной сцены. Изменить: касание по темпу в канале CLICK " +
            "или по названию сцены в LIVE.", size = 12.sp, modifier = Modifier.padding(top = 6.dp))
        Label("Громкость, Mute и ON/OFF — в микшере LIVE (канал CLICK).", size = 12.sp, modifier = Modifier.padding(top = 6.dp))

        // ---------- Ableton Link ----------
        SectionTitle("ABLETON LINK")
        SwitchRow("Включить Link", if (s.linkEnabled) "Участников: ${m.linkPeers} · темп сессии ${fmtBpm(Math.round(m.linkTempo * 10) / 10.0)}" else "Синхронизация темпа и такта с Ableton Live и другими Link-приложениями в той же Wi-Fi сети", s.linkEnabled) {
            m.updateSettings { st2 -> st2.copy(linkEnabled = it) }
        }
        if (s.linkEnabled) {
            SwitchRow("Передавать темп песни", "При запуске песни её BPM становится темпом Link-сессии", s.linkSendTempo) {
                m.updateSettings { st2 -> st2.copy(linkSendTempo = it) }
            }
            SwitchRow("Start / Stop Sync", "Запуск и STOP передаются другим участникам", s.linkStartStop) {
                m.updateSettings { st2 -> st2.copy(linkStartStop = it) }
            }
            Vsp(6.dp)
            Label("Поправка задержки: ${s.linkOffsetMs.toInt()} мс (плюс — звук раньше)", color = C.Text, size = 13.sp)
            Slider(
                s.linkOffsetMs, { v -> m.updateSettings { it.copy(linkOffsetMs = Math.round(v / 5f) * 5f) } },
                valueRange = -150f..150f,
                colors = SliderDefaults.colors(thumbColor = C.Link, activeTrackColor = C.Link, inactiveTrackColor = C.Cell),
            )
        }

        SectionTitle("ВОСПРОИЗВЕДЕНИЕ")
        SwitchRow("Стоп после сцены",
            if (s.autoStop) "Когда все клипы сцены доиграли — всё останавливается, клик тоже"
            else "Клипы доиграли — метроном продолжает играть до кнопки STOP", s.autoStop) {
            m.updateSettings { st2 -> st2.copy(autoStop = it) }
        }
        Label("STOP и автоостановка — с быстрым затуханием (0,25 с)", size = 11.sp)

        SectionTitle("ЭКРАН")
        SwitchRow("Не гасить экран", "Экран не выключается, пока приложение открыто", s.keepScreenOn) {
            m.updateSettings { st2 -> st2.copy(keepScreenOn = it) }
        }
        Vsp(24.dp)
        Label((if (MAX_SONGS > 0) "Playback Live TRY " else "Playback Live ") + com.salych.playback.BuildConfig.VERSION_NAME.removeSuffix("-try") + " · GPL-3.0 · github.com/SalychViet/playback-live", size = 11.sp, color = C.Faint)
        Vsp(24.dp)
    }
}

@Composable
private fun SwitchRow(title: String, desc: String, checked: Boolean, onChange: (Boolean) -> Unit) {
    Row(Modifier.fillMaxWidth().clickable { onChange(!checked) }.padding(vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Label(title, color = C.Text, size = 14.sp, bold = true)
            Text(desc, color = C.Dim, fontSize = 12.sp)
        }
        Switch(checked, onChange, colors = SwitchDefaults.colors(checkedThumbColor = Color.White, checkedTrackColor = C.Accent))
    }
}

@Composable
private fun RouteRow(name: String, color: Color, current: Output, opts: List<Output>, onPick: (Output) -> Unit) {
    Row(Modifier.fillMaxWidth().padding(vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.size(12.dp, 36.dp).background(color))
        Hsp(8.dp)
        Label(name, Modifier.width(90.dp), color = C.Text, size = 13.sp, bold = true)
        Row(Modifier.weight(1f).horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            opts.forEach { o ->
                val sel = o == current
                Box(
                    Modifier.clip(RoundedCornerShape(4.dp)).background(if (sel) color else C.Panel2)
                        .clickable { onPick(o) }.padding(horizontal = 10.dp, vertical = 8.dp),
                ) {
                    Text(o.label, color = if (sel) color.onColor() else C.Text, fontSize = 13.sp, fontWeight = FontWeight.Bold)
                }
            }
            if (current !in opts) {
                Box(Modifier.clip(RoundedCornerShape(4.dp)).background(C.Stop).padding(horizontal = 10.dp, vertical = 8.dp)) {
                    Text("${current.label} (нет на карте)", color = Color.White, fontSize = 13.sp)
                }
            }
        }
    }
}


/** Счётчики сбоев и отчёт о карте. */
@Composable
private fun ReliabilityBlock(m: AppModel) {
    val g = m.glitches
    var notes by androidx.compose.runtime.saveable.rememberSaveable { androidx.compose.runtime.mutableStateOf("") }
    val ok = g.total == 0
    val mins = (System.currentTimeMillis() - g.since) / 60000
    Label(
        if (ok) "Сбоев нет · счёт идёт $mins мин" else "Сбои за $mins мин: пропуски звука ${g.underruns}, ошибки USB ${g.usbErrors}",
        color = if (ok) C.Play else C.Stop, size = 13.sp, bold = true,
    )
    if (g.slow > 0) Label("Долгих блоков: ${g.slow} (справочно: процессор был занят, буфер это сгладил)", size = 11.sp)
    m.glitchLog.toList().filter { !it.contains("справочно") }.takeLast(5).asReversed().forEach { Label(it, size = 11.sp) }
    Label("Для проверки карты: включите плейлист на 30–60 минут и посмотрите сюда. Пропуски — щелчки или провалы звука.", size = 11.sp)
    Vsp(6.dp)
    androidx.compose.material3.OutlinedTextField(
        notes, { notes = it }, Modifier.fillMaxWidth(),
        label = { Text("Заметки к отчёту: что слышно при тесте выходов, что не так") },
        colors = fieldColors(), minLines = 2,
    )
    Vsp(6.dp)
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Btn("Обнулить счётчик") { m.resetGlitches() }
        Btn("Отчёт о карте ↗", bg = C.Accent, fg = Color.Black) { m.shareCardReport(notes) }
    }
}
