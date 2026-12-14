package me.rerere.rikkahub.ui.activity

import android.content.Context
import android.content.SharedPreferences
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalContext

/** Local presentation preference only; never stores entry content or credentials. */
internal class P14R4ListPreferences(context: Context) {
    private val preferences = context.applicationContext.getSharedPreferences("p14_r4_list", Context.MODE_PRIVATE)
    fun bodyPreview(): Boolean = preferences.getBoolean(BODY_PREVIEW, true)

    /** Call on IO: acknowledge a settings change only after it is durable. */
    fun setBodyPreview(enabled: Boolean) {
        check(preferences.edit().putBoolean(BODY_PREVIEW, enabled).commit()) { "List preference was not saved" }
    }

    fun observe(listener: SharedPreferences.OnSharedPreferenceChangeListener) = preferences.registerOnSharedPreferenceChangeListener(listener)
    fun stopObserving(listener: SharedPreferences.OnSharedPreferenceChangeListener) = preferences.unregisterOnSharedPreferenceChangeListener(listener)

    companion object { const val BODY_PREVIEW = "body_preview" }
}

@Composable
internal fun rememberP14R4BodyPreview(): State<Boolean> {
    val context = LocalContext.current
    val preferences = remember(context) { P14R4ListPreferences(context) }
    val enabled = remember(preferences) { mutableStateOf(preferences.bodyPreview()) }
    DisposableEffect(preferences) {
        val listener = SharedPreferences.OnSharedPreferenceChangeListener { _, key ->
            if (key == P14R4ListPreferences.BODY_PREVIEW) enabled.value = preferences.bodyPreview()
        }
        preferences.observe(listener)
        enabled.value = preferences.bodyPreview()
        onDispose { preferences.stopObserving(listener) }
    }
    return enabled
}
