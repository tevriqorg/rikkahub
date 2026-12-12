package me.rerere.rikkahub.ui.activity

import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.withContext
import kotlinx.coroutines.flow.MutableStateFlow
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
    NavigationBar {
        NavigationBarItem(modifier = Modifier.testTag("p14-tab-inbox"), selected = !aiSelected, onClick = onInbox, icon = { Text("□") }, label = { Text("收集箱") })
        NavigationBarItem(modifier = Modifier.testTag("p14-tab-ai"), selected = aiSelected, onClick = onAi, icon = { Text("✦") }, label = { Text("AI") })
    }
}
