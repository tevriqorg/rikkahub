package me.rerere.rikkahub.ui.activity

import android.app.DatePickerDialog
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import java.time.LocalDate
import java.time.OffsetDateTime
import java.time.ZoneId

/** Selection is a normal quiet Entry edit; the owner persists it through its FIFO outbox. */
@Composable
internal fun P14R4DueDateControl(
    dueAt: String?,
    enabled: Boolean,
    onChange: (String?) -> Unit,
) {
    val context = LocalContext.current
    val p = p14R4Colors()
    val zone = ZoneId.systemDefault()
    val selected = dueAt?.let { runCatching { OffsetDateTime.parse(it).atZoneSameInstant(zone).toLocalDate() }.getOrNull() }
    val badge = p14R4DueBadge(dueAt, LocalDate.now(zone), zone)

    val containerBg = when {
        badge == null -> Color.Transparent
        badge.kind == P14R4DueKind.OVERDUE -> p.redSoft
        else -> p.blueSoft
    }
    val contentTint = when {
        !enabled -> p.ink3.copy(alpha = 0.45f)
        badge == null -> p.ink3
        badge.kind == P14R4DueKind.OVERDUE -> p.red
        else -> p.blue
    }

    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Row(
            modifier = Modifier
                .testTag("p14-r4-due-button")
                .clip(RoundedCornerShape(9.dp))
                .background(containerBg)
                .clickable(enabled = enabled, role = Role.Button) {
                    val date = selected ?: LocalDate.now(zone)
                    DatePickerDialog(
                        context,
                        { _, year, month, day ->
                            // Device-local start of the chosen day, including the zone's actual DST offset.
                            onChange(LocalDate.of(year, month + 1, day).atStartOfDay(zone).toOffsetDateTime().toString())
                        },
                        date.year,
                        date.monthValue - 1,
                        date.dayOfMonth,
                    ).show()
                }
                .padding(horizontal = 8.dp, vertical = 5.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(5.dp),
        ) {
            P14R4Glyph(
                icon = P14R4Icon.CALENDAR,
                modifier = Modifier.size(15.dp),
                tint = contentTint,
            )
            Text(
                text = badge?.label ?: "设置日期",
                fontSize = 12.sp,
                fontWeight = FontWeight.Medium,
                color = contentTint,
            )
        }
        if (dueAt != null) {
            Box(
                modifier = Modifier
                    .testTag("p14-r4-due-clear")
                    .size(26.dp)
                    .clip(CircleShape)
                    .semantics { contentDescription = "清除截止日期" }
                    .clickable(enabled = enabled, role = Role.Button) { onChange(null) },
                contentAlignment = Alignment.Center,
            ) {
                P14R4Glyph(
                    icon = P14R4Icon.CLOSE,
                    modifier = Modifier.size(13.dp),
                    tint = if (enabled) p.ink3 else p.ink3.copy(alpha = 0.4f),
                )
            }
        }
    }
}
