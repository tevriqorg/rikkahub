package me.rerere.rikkahub.ui.activity

import android.app.DatePickerDialog
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.platform.LocalContext
import java.time.LocalDate
import java.time.OffsetDateTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter

/** Selection is a normal quiet Entry edit; the owner persists it through its FIFO outbox. */
@Composable
internal fun P14R4DueDateControl(
    dueAt: String?,
    enabled: Boolean,
    onChange: (String?) -> Unit,
) {
    val context = LocalContext.current
    val zone = ZoneId.systemDefault()
    val selected = dueAt?.let { runCatching { OffsetDateTime.parse(it).atZoneSameInstant(zone).toLocalDate() }.getOrNull() }
    Row(horizontalArrangement = Arrangement.SpaceBetween) {
        TextButton(enabled = enabled, onClick = {
            val date = selected ?: LocalDate.now(zone)
            DatePickerDialog(context, { _, year, month, day ->
                // Device-local start of the chosen day, including the zone's actual DST offset.
                onChange(LocalDate.of(year, month + 1, day).atStartOfDay(zone).toOffsetDateTime().toString())
            }, date.year, date.monthValue - 1, date.dayOfMonth).show()
        }) {
            Text(selected?.let { "截止日期：${it.format(DateTimeFormatter.ISO_LOCAL_DATE)}" } ?: "添加截止日期")
        }
        if (dueAt != null) TextButton(enabled = enabled, onClick = { onChange(null) }) { Text("清除截止日期") }
    }
}
