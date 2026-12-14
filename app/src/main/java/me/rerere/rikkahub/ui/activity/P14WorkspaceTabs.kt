package me.rerere.rikkahub.ui.activity

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.selection.selectable
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.withContext
import me.rerere.rikkahub.data.remote.p14.P14R4CapabilityGate
import me.rerere.rikkahub.data.remote.p14.P14RuntimeCredentialStore

internal object P14NativeDrawerRequest { val pending = MutableStateFlow(false) }
internal object P14EntryBucketRequest { val pending = MutableStateFlow<String?>(null) }

internal object P14ProfileRequest { val pending = MutableStateFlow(false) }

/** Only positively confirmed R4 profiles change the native workspace surfaces. */
@Composable
internal fun rememberP14R4Workspace(): Boolean {
    val context = LocalContext.current
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    var confirmed by remember { mutableStateOf(false) }
    LaunchedEffect(lifecycle) {
        lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
            confirmed = withContext(Dispatchers.IO) {
                P14RuntimeCredentialStore(context).activeConnection()?.let {
                    P14R4CapabilityGate.open(context, it).confirmed()
                } ?: false
            }
            awaitCancellation()
        }
    }
    return confirmed
}

@Composable
internal fun P14WorkspaceTabs(aiSelected: Boolean, onInbox: () -> Unit, onAi: () -> Unit) {
    val p = p14R4Colors()
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .background(p.surface)
            .navigationBarsPadding(),
    ) {
        HorizontalDivider(thickness = 1.dp, color = p.divider)
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .height(56.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            P14WorkspaceTabItem(
                modifier = Modifier.weight(1f).testTag("p14-tab-inbox"),
                icon = P14R4Icon.TICK_BOX,
                label = "收集箱",
                selected = !aiSelected,
                onClick = onInbox,
            )
            P14WorkspaceTabItem(
                modifier = Modifier.weight(1f).testTag("p14-tab-ai"),
                icon = P14R4Icon.SPARKLE,
                label = "AI",
                selected = aiSelected,
                onClick = onAi,
            )
        }
    }
}

@Composable
private fun P14WorkspaceTabItem(
    modifier: Modifier,
    icon: P14R4Icon,
    label: String,
    selected: Boolean,
    onClick: () -> Unit,
) {
    val p = p14R4Colors()
    val tint = if (selected) p.blue else p.ink3
    Column(
        modifier = modifier
            .fillMaxHeight()
            .selectable(selected = selected, onClick = onClick, role = Role.Tab),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(3.dp, Alignment.CenterVertically),
    ) {
        P14R4Glyph(
            icon = icon,
            modifier = Modifier.size(20.dp),
            tint = tint,
            filled = selected,
        )
        Text(
            text = label,
            fontSize = 11.sp,
            lineHeight = 14.sp,
            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
            color = tint,
        )
    }
}
