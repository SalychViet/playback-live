package com.salych.playback.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.salych.playback.data.Palette

object C {
    val Bg = Color(0xFF1E1E1E)
    val Panel = Color(0xFF2A2A2A)
    val Panel2 = Color(0xFF333333)
    val Cell = Color(0xFF3A3A3A)
    val Line = Color(0xFF151515)
    val Text = Color(0xFFE6E6E6)
    val Dim = Color(0xFF9A9A9A)
    val Faint = Color(0xFF666666)
    val Accent = Color(0xFFFF9F1A)
    val Play = Color(0xFF3DDC6B)
    val Stop = Color(0xFFFF4F45)
    val Link = Color(0xFF63A7FF)
}

fun Int.color() = Color(this)

/** Текст тёмный на светлых цветах трека, светлый — на тёмных. */
fun Color.onColor(): Color = if (red * 0.3f + green * 0.59f + blue * 0.11f > 0.55f) Color(0xFF111111) else Color.White

fun fmtTime(sec: Double): String {
    val s = sec.toInt().coerceAtLeast(0)
    return "%d:%02d".format(s / 60, s % 60)
}

fun fmtBpm(b: Double): String = if (b == Math.floor(b)) "%.0f".format(b) else "%.1f".format(b)

@Composable
fun Btn(
    text: String,
    modifier: Modifier = Modifier,
    bg: Color = C.Panel2,
    fg: Color = C.Text,
    size: TextUnit = 13.sp,
    pad: PaddingValues = PaddingValues(horizontal = 12.dp, vertical = 8.dp),
    enabled: Boolean = true,
    onClick: () -> Unit,
) {
    Box(
        modifier
            .clip(RoundedCornerShape(4.dp))
            .background(if (enabled) bg else bg.copy(alpha = 0.4f))
            .clickable(enabled = enabled, onClick = onClick)
            .padding(pad),
        contentAlignment = Alignment.Center,
    ) {
        Text(text, color = if (enabled) fg else fg.copy(alpha = 0.4f), fontSize = size, fontWeight = FontWeight.SemiBold, maxLines = 1)
    }
}

/** Кнопка-переключатель (Mute/Solo и т. п.). */
@Composable
fun Toggle(text: String, on: Boolean, onColor: Color, modifier: Modifier = Modifier, onClick: () -> Unit) {
    Box(
        modifier
            .clip(RoundedCornerShape(3.dp))
            .background(if (on) onColor else C.Cell)
            .clickable(onClick = onClick)
            .padding(vertical = 6.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(text, color = if (on) onColor.onColor() else C.Dim, fontSize = 12.sp, fontWeight = FontWeight.Bold)
    }
}

@Composable
fun Label(text: String, modifier: Modifier = Modifier, color: Color = C.Dim, size: TextUnit = 11.sp, bold: Boolean = false) {
    Text(
        text, modifier, color = color, fontSize = size, maxLines = 1, overflow = TextOverflow.Ellipsis,
        fontWeight = if (bold) FontWeight.Bold else FontWeight.Normal,
    )
}

/**
 * Вертикальный фейдер. value 0..1. Двойной тап — 0 дБ. Тянуть можно откуда угодно:
 * значение меняется относительно движения пальца, а не прыгает под палец.
 */
@Composable
fun VFader(value: Float, color: Color, level: Float, modifier: Modifier = Modifier, unity: Float, onChange: (Float) -> Unit) {
    val cur by rememberUpdatedState(value)
    val cb by rememberUpdatedState(onChange)
    var hPx by remember { mutableStateOf(1f) }
    Canvas(
        modifier
            .pointerInput(Unit) { detectTapGestures(onDoubleTap = { cb(unity) }) }
            .pointerInput(Unit) {
                detectDragGestures { ch, drag ->
                    ch.consume()
                    cb((cur - drag.y / (hPx * 0.85f)).coerceIn(0f, 1f))
                }
            }
    ) {
        hPx = size.height
        val w = size.width
        val trackW = 6.dp.toPx()
        val cx = w / 2f
        val top = 8.dp.toPx()
        val bottom = size.height - 8.dp.toPx()
        val len = bottom - top
        // шкала
        drawRoundRect(Color(0xFF111111), Offset(cx - trackW / 2, top), Size(trackW, len), CornerRadius(3f))
        val y = bottom - len * cur
        drawRoundRect(color.copy(alpha = 0.85f), Offset(cx - trackW / 2, y), Size(trackW, bottom - y), CornerRadius(3f))
        // отметка 0 дБ
        val uy = bottom - len * unity
        drawLine(C.Dim, Offset(cx - 12.dp.toPx(), uy), Offset(cx - 6.dp.toPx(), uy), 1.dp.toPx())
        // индикатор уровня
        val mw = 4.dp.toPx()
        val mx = cx + 9.dp.toPx()
        drawRect(Color(0xFF111111), Offset(mx, top), Size(mw, len))
        val lv = (if (level <= 0.0001f) 0f else ((20f * kotlin.math.log10(level) + 48f) / 54f)).coerceIn(0f, 1f)
        val ly = bottom - len * lv
        drawRect(if (level >= 0.99f) C.Stop else C.Play, Offset(mx, ly), Size(mw, bottom - ly))
        // ручка
        val kh = 22.dp.toPx()
        val kw = 26.dp.toPx()
        drawRoundRect(Color(0xFFDDDDDD), Offset(cx - kw / 2 - 4.dp.toPx(), y - kh / 2), Size(kw, kh), CornerRadius(4f))
        drawLine(Color(0xFF222222), Offset(cx - kw / 2, y), Offset(cx + kw / 2 - 8.dp.toPx(), y), 2.dp.toPx())
    }
}

/** Горизонтальная панорама -1..1, двойной тап — центр. */
@Composable
fun PanSlider(value: Float, color: Color, modifier: Modifier = Modifier, onChange: (Float) -> Unit) {
    val cur by rememberUpdatedState(value)
    val cb by rememberUpdatedState(onChange)
    var wPx by remember { mutableStateOf(1f) }
    Canvas(
        modifier
            .pointerInput(Unit) { detectTapGestures(onDoubleTap = { cb(0f) }) }
            .pointerInput(Unit) {
                detectDragGestures { ch, drag ->
                    ch.consume()
                    val v = (cur + drag.x / (wPx / 2f)).coerceIn(-1f, 1f)
                    cb(if (kotlin.math.abs(v) < 0.03f) 0f else v)
                }
            }
    ) {
        wPx = size.width
        val h = 6.dp.toPx()
        val cy = size.height / 2
        drawRoundRect(Color(0xFF111111), Offset(0f, cy - h / 2), Size(size.width, h), CornerRadius(3f))
        val cx = size.width / 2
        val px = cx + cur * cx
        drawRect(color, Offset(minOf(cx, px), cy - h / 2), Size(kotlin.math.abs(px - cx).coerceAtLeast(2f), h))
        drawCircle(Color(0xFFDDDDDD), 6.dp.toPx(), Offset(px, cy))
    }
}

fun panLabel(p: Float): String = when {
    kotlin.math.abs(p) < 0.01f -> "C"
    p < 0 -> "${(-p * 50).toInt()}L"
    else -> "${(p * 50).toInt()}R"
}

@Composable
fun TextDialog(
    title: String,
    initial: String,
    numeric: Boolean = false,
    onDismiss: () -> Unit,
    onOk: (String) -> Unit,
) {
    var t by remember { mutableStateOf(initial) }
    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = C.Panel,
        title = { Text(title, color = C.Text) },
        text = {
            OutlinedTextField(
                t, { t = it }, singleLine = true,
                keyboardOptions = KeyboardOptions(keyboardType = if (numeric) KeyboardType.Decimal else KeyboardType.Text),
                colors = fieldColors(),
            )
        },
        confirmButton = { TextButton({ onOk(t) }) { Text("OK", color = C.Accent) } },
        dismissButton = { TextButton(onDismiss) { Text("Отмена", color = C.Dim) } },
    )
}

@Composable
fun fieldColors() = OutlinedTextFieldDefaults.colors(
    focusedTextColor = C.Text, unfocusedTextColor = C.Text,
    focusedBorderColor = C.Accent, unfocusedBorderColor = C.Faint,
    focusedLabelColor = C.Accent, unfocusedLabelColor = C.Dim, cursorColor = C.Accent,
)

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun ColorRow(selected: Int, onPick: (Int) -> Unit) {
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Palette.colors.forEach { c ->
            Box(
                Modifier.size(34.dp).clip(CircleShape).background(c.color())
                    .border(if (c == selected) 3.dp else 0.dp, Color.White, CircleShape)
                    .clickable { onPick(c) }
            )
        }
    }
}

@Composable
fun Hsp(w: Dp) = Spacer(Modifier.width(w))

@Composable
fun Vsp(h: Dp) = Spacer(Modifier.height(h))

@Composable
fun SectionTitle(text: String) {
    Text(text, color = C.Accent, fontSize = 12.sp, fontWeight = FontWeight.Bold, letterSpacing = 1.sp,
        modifier = Modifier.padding(top = 16.dp, bottom = 6.dp))
}

@Composable
fun Divider() = Box(Modifier.fillMaxWidth().height(1.dp).background(C.Line))

@Composable
fun RowCenter(modifier: Modifier = Modifier, content: @Composable () -> Unit) =
    Row(modifier, verticalAlignment = Alignment.CenterVertically) { content() }

@Composable
fun ColumnPad(content: @Composable () -> Unit) = Column(Modifier.padding(12.dp)) { content() }
