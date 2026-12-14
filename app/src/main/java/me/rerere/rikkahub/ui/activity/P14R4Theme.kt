package me.rerere.rikkahub.ui.activity

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.IconButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import me.rerere.rikkahub.data.remote.p14.P14R4LocalEntry
import me.rerere.rikkahub.data.remote.p14.P14R4MediaItem
import java.time.DayOfWeek
import java.time.Instant
import java.time.LocalDate
import java.time.OffsetDateTime
import java.time.ZoneId
import java.time.temporal.ChronoUnit
import java.util.Locale

@Immutable
internal data class P14R4Colors(
    val bg: Color,
    val surface: Color,
    val surfaceMuted: Color,
    val blue: Color,
    val blueSoft: Color,
    val ink: Color,
    val ink2: Color,
    val ink3: Color,
    val divider: Color,
    val checkGray: Color,
    val green: Color,
    val amber: Color,
    val amberSoft: Color,
    val red: Color,
    val redSoft: Color,
    val slate: Color,
)

private val P14R4LightColors = P14R4Colors(
    bg = Color(0xFFF5F6F8),
    surface = Color(0xFFFFFFFF),
    surfaceMuted = Color(0xFFEFF2F7),
    blue = Color(0xFF4772FA),
    blueSoft = Color(0xFFEEF2FF),
    ink = Color(0xFF1E2430),
    ink2 = Color(0xFF5E687B),
    ink3 = Color(0xFF8E97A8),
    divider = Color(0xFFECEFF5),
    checkGray = Color(0xFFB4BCCB),
    green = Color(0xFF10B981),
    amber = Color(0xFFD97706),
    amberSoft = Color(0x22F59E0B),
    red = Color(0xFFEF4444),
    redSoft = Color(0x1AEF4444),
    slate = Color(0xFF64748B),
)

private val P14R4DarkColors = P14R4Colors(
    bg = Color(0xFF111318),
    surface = Color(0xFF1B1F27),
    surfaceMuted = Color(0xFF242934),
    blue = Color(0xFF6B8FFF),
    blueSoft = Color(0x296B8FFF),
    ink = Color(0xFFF1F4F9),
    ink2 = Color(0xFF9AA5B8),
    ink3 = Color(0xFF727D92),
    divider = Color(0xFF262C38),
    checkGray = Color(0xFF5B6578),
    green = Color(0xFF34D399),
    amber = Color(0xFFFBBF24),
    amberSoft = Color(0x29FBBF24),
    red = Color(0xFFF87171),
    redSoft = Color(0x24F87171),
    slate = Color(0xFF64748B),
)

@Composable
internal fun p14R4Colors(): P14R4Colors = if (me.rerere.rikkahub.ui.theme.LocalDarkMode.current) P14R4DarkColors else P14R4LightColors

internal enum class P14R4Icon {
    MENU, SEARCH, MORE_V, TICK_BOX, INBOX, SPARKLE, PIN, TAG, ARCHIVE, TRASH,
    CHECK, CHECK_CIRCLE, PLUS, BACK, CALENDAR, IMAGE, SCAN, FILE, MIC, STOP,
    PLAY, PAUSE, ATTACH, SEND, CLOSE, CHEVRON_DOWN, CHECKLIST, SHARE, RESTORE,
    SYNC, KEYBOARD_HIDE, SETTINGS, ALERT, LIST_BULLET, COPY,
}

@Composable
internal fun P14R4Glyph(
    icon: P14R4Icon,
    modifier: Modifier = Modifier.size(20.dp),
    tint: Color = p14R4Colors().ink,
    filled: Boolean = false,
    strokeWidth: Float = 1.75f,
    contentDescription: String? = null,
) {
    Canvas(
        modifier.then(
            if (contentDescription != null) Modifier.semantics { this.contentDescription = contentDescription }
            else Modifier,
        ),
    ) {
        scale(size.width / 24f, size.height / 24f, pivot = Offset.Zero) {
            val stroke = Stroke(width = strokeWidth, cap = StrokeCap.Round, join = StrokeJoin.Round)
            fun line(x1: Float, y1: Float, x2: Float, y2: Float) =
                drawLine(tint, Offset(x1, y1), Offset(x2, y2), strokeWidth, StrokeCap.Round)

            fun path(close: Boolean = false, vararg pts: Float) {
                val p = Path()
                p.moveTo(pts[0], pts[1])
                for (i in 2 until pts.size step 2) p.lineTo(pts[i], pts[i + 1])
                if (close) p.close()
                drawPath(p, tint, style = stroke)
            }

            when (icon) {
                P14R4Icon.MENU -> {
                    line(4f, 6.5f, 20f, 6.5f)
                    line(4f, 12f, 20f, 12f)
                    line(4f, 17.5f, 20f, 17.5f)
                }
                P14R4Icon.SEARCH -> {
                    drawCircle(tint, 6.5f, Offset(11f, 11f), style = stroke)
                    line(16f, 16f, 20.5f, 20.5f)
                }
                P14R4Icon.MORE_V -> {
                    for (y in listOf(5.5f, 12f, 18.5f)) drawCircle(tint, 1.45f, Offset(12f, y))
                }
                P14R4Icon.TICK_BOX -> {
                    if (filled) {
                        drawRoundRect(
                            tint.copy(alpha = 0.16f),
                            Offset(3.5f, 3.5f),
                            Size(17f, 17f),
                            CornerRadius(4.5f),
                        )
                    }
                    drawRoundRect(tint, Offset(3.5f, 3.5f), Size(17f, 17f), CornerRadius(4.5f), style = stroke)
                    path(false, 8.2f, 12.2f, 10.8f, 14.8f, 15.8f, 9.6f)
                }
                P14R4Icon.INBOX -> {
                    path(true, 4.5f, 4.5f, 19.5f, 4.5f, 21.5f, 14f, 21.5f, 19.5f, 2.5f, 19.5f, 2.5f, 14f)
                    path(false, 2.5f, 14f, 8.3f, 14f, 9.9f, 16.5f, 14.1f, 16.5f, 15.7f, 14f, 21.5f, 14f)
                }
                P14R4Icon.SPARKLE -> {
                    val p = Path().apply {
                        moveTo(12f, 2.8f)
                        lineTo(14.3f, 9.2f)
                        lineTo(20.8f, 11.5f)
                        lineTo(14.3f, 13.8f)
                        lineTo(12f, 20.2f)
                        lineTo(9.7f, 13.8f)
                        lineTo(3.2f, 11.5f)
                        lineTo(9.7f, 9.2f)
                        close()
                    }
                    if (filled) drawPath(p, tint.copy(alpha = 0.18f))
                    drawPath(p, tint, style = stroke)
                }
                P14R4Icon.PIN -> {
                    path(true, 14.5f, 4.5f, 19.5f, 9.5f, 17f, 12f, 18f, 15f, 14.5f, 13.8f, 10.5f, 17.8f, 8.7f, 16f, 12.7f, 12f, 11.5f, 8.5f, 14f, 7.5f)
                    line(9.5f, 14.5f, 4.5f, 19.5f)
                }
                P14R4Icon.TAG -> {
                    path(true, 4f, 4.5f, 11.2f, 4.5f, 19.5f, 12.8f, 13.5f, 18.8f, 4f, 11.7f)
                    drawCircle(tint, 1.3f, Offset(8.5f, 8.5f))
                }
                P14R4Icon.ARCHIVE -> {
                    drawRoundRect(tint, Offset(3.5f, 4.5f), Size(17f, 4f), CornerRadius(1.2f), style = stroke)
                    path(false, 5f, 8.5f, 5f, 18.5f, 6.5f, 20f, 17.5f, 20f, 19f, 18.5f, 19f, 8.5f)
                    line(10f, 13f, 14f, 13f)
                }
                P14R4Icon.TRASH -> {
                    line(4.5f, 7f, 19.5f, 7f)
                    line(9.5f, 4.5f, 14.5f, 4.5f)
                    path(false, 6.5f, 7f, 7.5f, 19.5f, 9f, 21f, 15f, 21f, 16.5f, 19.5f, 17.5f, 7f)
                    line(10f, 11f, 10f, 17f)
                    line(14f, 11f, 14f, 17f)
                }
                P14R4Icon.CHECK -> path(false, 5.5f, 12.5f, 9.7f, 16.7f, 18.5f, 7.5f)
                P14R4Icon.CHECK_CIRCLE -> {
                    drawCircle(tint, 8.5f, Offset(12f, 12f), style = stroke)
                    path(false, 8.8f, 12.2f, 11f, 14.4f, 15.3f, 9.9f)
                }
                P14R4Icon.PLUS -> {
                    line(12f, 5f, 12f, 19f)
                    line(5f, 12f, 19f, 12f)
                }
                P14R4Icon.BACK -> path(false, 15f, 5f, 8f, 12f, 15f, 19f)
                P14R4Icon.CALENDAR -> {
                    drawRoundRect(tint, Offset(3.5f, 5f), Size(17f, 15.5f), CornerRadius(3f), style = stroke)
                    line(3.5f, 10f, 20.5f, 10f)
                    line(8f, 3f, 8f, 6.5f)
                    line(16f, 3f, 16f, 6.5f)
                }
                P14R4Icon.IMAGE -> {
                    drawRoundRect(tint, Offset(3.5f, 4.5f), Size(17f, 15f), CornerRadius(2.5f), style = stroke)
                    drawCircle(tint, 1.4f, Offset(8.8f, 9.2f), style = stroke)
                    path(false, 4.5f, 17f, 9.3f, 12.5f, 12.7f, 15.7f, 15.5f, 13.1f, 19.5f, 17f)
                }
                P14R4Icon.SCAN -> {
                    path(false, 4f, 8f, 4f, 5.5f, 5.5f, 4f, 8f, 4f)
                    path(false, 16f, 4f, 18.5f, 4f, 20f, 5.5f, 20f, 8f)
                    path(false, 20f, 16f, 20f, 18.5f, 18.5f, 20f, 16f, 20f)
                    path(false, 8f, 20f, 5.5f, 20f, 4f, 18.5f, 4f, 16f)
                    line(5.5f, 12f, 18.5f, 12f)
                }
                P14R4Icon.FILE -> {
                    path(true, 6.5f, 3.5f, 13.5f, 3.5f, 17.5f, 7.5f, 17.5f, 20.5f, 5f, 20.5f, 5f, 5f)
                    path(false, 13.5f, 3.5f, 13.5f, 7.5f, 17.5f, 7.5f)
                    line(8.5f, 13f, 14.5f, 13f)
                    line(8.5f, 16.5f, 13.5f, 16.5f)
                }
                P14R4Icon.MIC -> {
                    drawRoundRect(tint, Offset(9f, 3.5f), Size(6f, 10.5f), CornerRadius(3f), style = stroke)
                    val p = Path().apply {
                        moveTo(5.5f, 11.5f)
                        cubicTo(5.5f, 18f, 18.5f, 18f, 18.5f, 11.5f)
                    }
                    drawPath(p, tint, style = stroke)
                    line(12f, 18f, 12f, 21f)
                }
                P14R4Icon.STOP -> {
                    drawRoundRect(tint, Offset(6.5f, 6.5f), Size(11f, 11f), CornerRadius(2.5f))
                }
                P14R4Icon.PLAY -> {
                    val p = Path().apply {
                        moveTo(8f, 6f); lineTo(18f, 12f); lineTo(8f, 18f); close()
                    }
                    drawPath(p, tint)
                }
                P14R4Icon.PAUSE -> {
                    drawRoundRect(tint, Offset(7f, 6f), Size(3.5f, 12f), CornerRadius(1f))
                    drawRoundRect(tint, Offset(13.5f, 6f), Size(3.5f, 12f), CornerRadius(1f))
                }
                P14R4Icon.ATTACH -> {
                    val p = Path().apply {
                        moveTo(16.5f, 8.5f)
                        lineTo(9.8f, 15.2f)
                        cubicTo(7.2f, 17.8f, 3.2f, 13.8f, 5.8f, 11.2f)
                        lineTo(13.2f, 3.8f)
                        cubicTo(17.2f, -0.2f, 23.2f, 5.8f, 19.2f, 9.8f)
                        lineTo(11.4f, 17.6f)
                    }
                    drawPath(p, tint, style = stroke)
                }
                P14R4Icon.SEND -> {
                    line(5f, 12f, 19f, 12f)
                    path(false, 13f, 6f, 19f, 12f, 13f, 18f)
                }
                P14R4Icon.CLOSE -> {
                    line(6f, 6f, 18f, 18f)
                    line(18f, 6f, 6f, 18f)
                }
                P14R4Icon.CHEVRON_DOWN -> path(false, 6f, 9f, 12f, 15f, 18f, 9f)
                P14R4Icon.CHECKLIST -> {
                    drawRoundRect(tint, Offset(4f, 5f), Size(4.2f, 4.2f), CornerRadius(1f), style = stroke)
                    line(11f, 7f, 20f, 7f)
                    drawRoundRect(tint, Offset(4f, 14.5f), Size(4.2f, 4.2f), CornerRadius(1f), style = stroke)
                    line(11f, 16.5f, 20f, 16.5f)
                }
                P14R4Icon.SHARE -> {
                    drawCircle(tint, 2.2f, Offset(17.5f, 5.5f), style = stroke)
                    drawCircle(tint, 2.2f, Offset(6.5f, 12f), style = stroke)
                    drawCircle(tint, 2.2f, Offset(17.5f, 18.5f), style = stroke)
                    line(8.5f, 10.8f, 15.5f, 6.7f)
                    line(8.5f, 13.2f, 15.5f, 17.3f)
                }
                P14R4Icon.RESTORE -> {
                    val p = Path().apply {
                        moveTo(5f, 12f)
                        cubicTo(5f, 7.5f, 8.5f, 4.5f, 12.5f, 4.5f)
                        cubicTo(16.8f, 4.5f, 19.5f, 7.8f, 19.5f, 12f)
                        cubicTo(19.5f, 16.2f, 16.2f, 19.5f, 12f, 19.5f)
                        cubicTo(9.5f, 19.5f, 7.5f, 18.4f, 6.3f, 16.8f)
                    }
                    drawPath(p, tint, style = stroke)
                    path(false, 4.5f, 7.5f, 5f, 12f, 9.5f, 11.5f)
                }
                P14R4Icon.SYNC -> {
                    path(false, 19.5f, 10.5f, 17.5f, 6.5f, 12f, 5f, 6.5f, 7f, 5f, 10.5f)
                    path(false, 5f, 4.5f, 5f, 9f, 9.5f, 9f)
                    path(false, 4.5f, 13.5f, 6.5f, 17.5f, 12f, 19f, 17.5f, 17f, 19f, 13.5f)
                    path(false, 19f, 19.5f, 19f, 15f, 14.5f, 15f)
                }
                P14R4Icon.KEYBOARD_HIDE -> {
                    drawRoundRect(tint, Offset(3.5f, 4.5f), Size(17f, 10.5f), CornerRadius(2f), style = stroke)
                    line(7f, 8.5f, 7.5f, 8.5f)
                    line(11.8f, 8.5f, 12.3f, 8.5f)
                    line(16.5f, 8.5f, 17f, 8.5f)
                    line(8f, 12f, 16f, 12f)
                    path(false, 9f, 18f, 12f, 21f, 15f, 18f)
                }
                P14R4Icon.SETTINGS -> {
                    drawCircle(tint, 3.2f, Offset(12f, 12f), style = stroke)
                    drawCircle(tint, 7.5f, Offset(12f, 12f), style = stroke)
                    line(12f, 2.5f, 12f, 4.5f)
                    line(12f, 19.5f, 12f, 21.5f)
                    line(2.5f, 12f, 4.5f, 12f)
                    line(19.5f, 12f, 21.5f, 12f)
                }
                P14R4Icon.ALERT -> {
                    path(true, 12f, 4f, 3.5f, 19f, 20.5f, 19f)
                    line(12f, 10f, 12f, 14f)
                    drawCircle(tint, 0.9f, Offset(12f, 16.8f))
                }
                P14R4Icon.LIST_BULLET -> {
                    for (y in listOf(7f, 12f, 17f)) {
                        drawCircle(tint, 1.3f, Offset(5f, y))
                        line(9.5f, y, 20f, y)
                    }
                }
                P14R4Icon.COPY -> {
                    drawRoundRect(tint, Offset(9f, 9f), Size(11f, 11f), CornerRadius(2f), style = stroke)
                    path(false, 15f, 9f, 15f, 5.5f, 13.5f, 4f, 5.5f, 4f, 4f, 5.5f, 4f, 13.5f, 5.5f, 15f, 9f, 15f)
                }
            }
        }
    }
}

@Composable
internal fun P14R4IconButton(
    icon: P14R4Icon,
    contentDescription: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    tint: Color = p14R4Colors().ink,
    iconSize: Dp = 20.dp,
    filled: Boolean = false,
) {
    IconButton(
        onClick = onClick,
        enabled = enabled,
        modifier = modifier.size(40.dp).semantics { this.contentDescription = contentDescription },
    ) {
        P14R4Glyph(
            icon = icon,
            modifier = Modifier.size(iconSize),
            tint = tint.copy(alpha = if (enabled) 1f else 0.36f),
            filled = filled,
        )
    }
}

@Composable
internal fun P14R4CheckBox(
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    circular: Boolean = false,
    boxSize: Dp = 19.dp,
    touchSize: Dp = 36.dp,
    contentDescription: String = if (checked) "取消完成" else "标记完成",
) {
    val p = p14R4Colors()
    val shape = if (circular) CircleShape else RoundedCornerShape(5.dp)
    val borderColor = when {
        !enabled -> p.checkGray.copy(alpha = 0.45f)
        checked -> p.blue
        else -> p.checkGray
    }
    val fillColor = when {
        !checked -> Color.Transparent
        !enabled -> p.blue.copy(alpha = 0.45f)
        else -> p.blue
    }
    Box(
        modifier = modifier
            .size(touchSize)
            .clip(CircleShape)
            .semantics { this.contentDescription = contentDescription }
            .toggleable(
                value = checked,
                enabled = enabled,
                role = Role.Checkbox,
                onValueChange = onCheckedChange,
            ),
        contentAlignment = Alignment.Center,
    ) {
        Box(
            modifier = Modifier
                .size(boxSize)
                .clip(shape)
                .background(fillColor)
                .border(1.8.dp, borderColor, shape),
            contentAlignment = Alignment.Center,
        ) {
            if (checked) {
                P14R4Glyph(
                    icon = P14R4Icon.CHECK,
                    modifier = Modifier.size(boxSize * 0.66f),
                    tint = Color.White,
                    strokeWidth = 2.6f,
                )
            }
        }
    }
}

internal enum class P14R4DueKind { OVERDUE, TODAY, SOON, LATER, NONE }

internal data class P14R4DueBadge(val label: String, val kind: P14R4DueKind)

internal fun p14R4DueBadge(
    dueAt: String?,
    today: LocalDate = LocalDate.now(),
    zone: ZoneId = ZoneId.systemDefault(),
): P14R4DueBadge? {
    val raw = dueAt?.takeIf { it.isNotBlank() } ?: return null
    val date = runCatching { OffsetDateTime.parse(raw).atZoneSameInstant(zone).toLocalDate() }.getOrNull()
        ?: return null
    val delta = ChronoUnit.DAYS.between(today, date)
    return when {
        delta < -1 -> P14R4DueBadge(
            label = if (date.year == today.year) "${date.monthValue}月${date.dayOfMonth}日" else "${date.year}/${date.monthValue}/${date.dayOfMonth}",
            kind = P14R4DueKind.OVERDUE,
        )
        delta == -1L -> P14R4DueBadge(label = "昨天", kind = P14R4DueKind.OVERDUE)
        delta == 0L -> P14R4DueBadge(label = "今天", kind = P14R4DueKind.TODAY)
        delta == 1L -> P14R4DueBadge(label = "明天", kind = P14R4DueKind.SOON)
        delta in 2..6 -> P14R4DueBadge(label = p14R4WeekdayLabel(date.dayOfWeek), kind = P14R4DueKind.SOON)
        else -> P14R4DueBadge(
            label = if (date.year == today.year) "${date.monthValue}月${date.dayOfMonth}日" else "${date.year}/${date.monthValue}/${date.dayOfMonth}",
            kind = P14R4DueKind.LATER,
        )
    }
}

private fun p14R4WeekdayLabel(day: DayOfWeek): String = when (day) {
    DayOfWeek.MONDAY -> "周一"
    DayOfWeek.TUESDAY -> "周二"
    DayOfWeek.WEDNESDAY -> "周三"
    DayOfWeek.THURSDAY -> "周四"
    DayOfWeek.FRIDAY -> "周五"
    DayOfWeek.SATURDAY -> "周六"
    DayOfWeek.SUNDAY -> "周日"
}

internal enum class P14R4SortMode(val label: String) {
    UPDATED_DESC("最近更新"),
    DUE_ASC("截止日期"),
    TITLE_ASC("标题排序"),
}

internal data class P14R4EntrySection(
    val key: String,
    val title: String,
    val isPinned: Boolean,
    val entries: List<P14R4LocalEntry>,
)

internal fun p14R4FilterAndSortEntries(
    rows: List<P14R4LocalEntry>,
    bucket: String,
    selectedTag: String?,
    query: String,
    sort: P14R4SortMode,
    zone: ZoneId = ZoneId.systemDefault(),
): List<P14R4LocalEntry> {
    val needle = query.trim().removePrefix("#")
    val filtered = rows.filter { row ->
        val inBucket = when (bucket) {
            "trash" -> row.trashed
            "archive" -> row.archived && !row.trashed
            else -> !row.archived && !row.trashed
        }
        val tagOk = selectedTag == null || row.effectiveTags.any { it.name == selectedTag }
        val queryOk = needle.isEmpty() ||
            row.draftTitle.contains(needle, ignoreCase = true) ||
            row.draftBody.contains(needle, ignoreCase = true) ||
            row.effectiveTags.any { it.name.contains(needle, ignoreCase = true) }
        inBucket && tagOk && queryOk
    }

    fun parsedInstant(value: String): Long =
        runCatching { Instant.parse(value).toEpochMilli() }.getOrDefault(0L)

    fun parsedDue(value: String?): Long = value?.let {
        runCatching { OffsetDateTime.parse(it).atZoneSameInstant(zone).toInstant().toEpochMilli() }.getOrNull()
    } ?: Long.MAX_VALUE

    val baseComparator = when (sort) {
        P14R4SortMode.UPDATED_DESC -> compareByDescending<P14R4LocalEntry> { parsedInstant(it.server.updatedAt) }
        P14R4SortMode.DUE_ASC -> compareBy<P14R4LocalEntry> { parsedDue(it.dueAt) }
            .thenByDescending { parsedInstant(it.server.updatedAt) }
        P14R4SortMode.TITLE_ASC -> compareBy<P14R4LocalEntry> { it.draftTitle.lowercase(Locale.ROOT) }
    }

    return filtered.sortedWith(
        compareBy<P14R4LocalEntry> { it.completed }
            .thenByDescending { it.pinned && !it.completed }
            .then(baseComparator)
            .thenBy { it.server.id },
    )
}

internal fun p14R4GroupEntries(
    entries: List<P14R4LocalEntry>,
    today: LocalDate = LocalDate.now(),
    zone: ZoneId = ZoneId.systemDefault(),
): List<P14R4EntrySection> {
    val pinned = mutableListOf<P14R4LocalEntry>()
    val todayAndOverdue = mutableListOf<P14R4LocalEntry>()
    val later = mutableListOf<P14R4LocalEntry>()
    val completed = mutableListOf<P14R4LocalEntry>()

    for (entry in entries) {
        when {
            entry.completed -> completed.add(entry)
            entry.pinned -> pinned.add(entry)
            else -> {
                val kind = p14R4DueBadge(entry.dueAt, today, zone)?.kind ?: P14R4DueKind.NONE
                if (kind == P14R4DueKind.TODAY || kind == P14R4DueKind.OVERDUE) {
                    todayAndOverdue.add(entry)
                } else {
                    later.add(entry)
                }
            }
        }
    }

    return buildList {
        if (pinned.isNotEmpty()) add(P14R4EntrySection("pinned", "已置顶", true, pinned))
        if (todayAndOverdue.isNotEmpty()) add(P14R4EntrySection("today", "今天与已逾期", false, todayAndOverdue))
        if (later.isNotEmpty()) add(P14R4EntrySection("later", "收集箱", false, later))
        if (completed.isNotEmpty()) add(P14R4EntrySection("completed", "已完成", false, completed))
    }
}

internal fun p14R4BodyPreviewLine(body: String): String =
    body.lineSequence().map { it.trim() }.filter { it.isNotBlank() }.joinToString(" ").take(140)

internal fun p14R4FormatBytes(bytes: Long): String = when {
    bytes < 1024L -> "$bytes B"
    bytes < 1024L * 1024L -> "${(bytes + 512L) / 1024L} KB"
    else -> String.format(Locale.US, "%.1f MB", bytes / (1024.0 * 1024.0))
}

internal fun p14R4FormatDuration(durationMs: Long): String {
    val totalSec = (durationMs / 1000L).coerceAtLeast(0L)
    val mins = totalSec / 60L
    val secs = totalSec % 60L
    return String.format(Locale.US, "%d:%02d", mins, secs)
}

internal fun p14R4HasVoiceAttachment(row: P14R4LocalEntry, localItems: List<P14R4MediaItem>): Boolean =
    row.server.attachments.any { it.kind.equals("VOICE", true) || it.mimeType.startsWith("audio/", true) } ||
        localItems.any { it.entryId == row.server.id && it.wanted && it.phase != "REMOVED" && (it.kind.equals("VOICE", true) || it.mime.startsWith("audio/", true)) }

internal fun p14R4HasNonVoiceAttachment(row: P14R4LocalEntry, localItems: List<P14R4MediaItem>): Boolean =
    row.server.attachments.any { !it.kind.equals("VOICE", true) && !it.mimeType.startsWith("audio/", true) } ||
        localItems.any { it.entryId == row.server.id && it.wanted && it.phase != "REMOVED" && !it.kind.equals("VOICE", true) && !it.mime.startsWith("audio/", true) }

internal val P14R4_SUGGESTED_TAGS = listOf("待办", "想法", "研究", "执行", "产品", "生活", "深度调研", "AI协作")
