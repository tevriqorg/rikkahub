package me.rerere.rikkahub.ui.activity

import android.content.Context
import android.content.Intent
import me.rerere.rikkahub.RouteActivity
import me.rerere.rikkahub.P14_ACTION_CONNECTION_SETTINGS

/** Reuse existing workspace Activities (and their Compose state) in the current task. */
internal object P14WorkspaceNavigation {
    const val ACTION_OPEN_INBOX = "me.rerere.rikkahub.action.P14_OPEN_INBOX"
    const val ACTION_OPEN_AI = "me.rerere.rikkahub.action.P14_OPEN_AI_WORKBENCH"
    const val ACTION_OPEN_SETTINGS = "me.rerere.rikkahub.action.P14_NATIVE_SETTINGS"
    const val EXTRA_OPEN_DRAWER = "p14_open_native_drawer"
    const val EXTRA_PROFILE = "p14_open_profile"
    const val EXTRA_ENTRY_BUCKET = "p14_entry_bucket"
    const val ACTION_OPEN_HISTORY = "me.rerere.rikkahub.action.P14_OPEN_HISTORY"

    fun inboxIntent(context: Context): Intent =
        Intent(context, P14EntryActivity::class.java).apply {
            action = ACTION_OPEN_INBOX
            putExtra(P14EntryActivity.EXTRA_FROM_LAUNCHER, true)
            addFlags(Intent.FLAG_ACTIVITY_REORDER_TO_FRONT or Intent.FLAG_ACTIVITY_SINGLE_TOP)
        }

    fun aiIntent(context: Context): Intent =
        Intent(context, RouteActivity::class.java).apply {
            action = ACTION_OPEN_AI
            addFlags(Intent.FLAG_ACTIVITY_REORDER_TO_FRONT or Intent.FLAG_ACTIVITY_SINGLE_TOP)
        }

    fun historyIntent(context: Context): Intent =
        aiIntent(context).apply { action = ACTION_OPEN_HISTORY }

    fun openNativeDrawer(context: Context) = context.startActivity(aiIntent(context).putExtra(EXTRA_OPEN_DRAWER, true))
    fun openNativeSettings(context: Context) = context.startActivity(aiIntent(context).apply { action = ACTION_OPEN_SETTINGS })
    fun openProfile(context: Context) = context.startActivity(inboxIntent(context).putExtra(EXTRA_PROFILE, true))

    fun openHistory(context: Context) = context.startActivity(historyIntent(context))

    fun settingsIntent(context: Context): Intent =
        Intent(context, RouteActivity::class.java).apply {
            action = P14_ACTION_CONNECTION_SETTINGS
            addFlags(Intent.FLAG_ACTIVITY_REORDER_TO_FRONT or Intent.FLAG_ACTIVITY_SINGLE_TOP)
        }

    fun openConnectionSettings(context: Context) = context.startActivity(settingsIntent(context))
    fun openEntryBucket(context: Context, bucket: String) {
        require(bucket in setOf("inbox", "archive", "trash"))
        context.startActivity(inboxIntent(context).putExtra(EXTRA_ENTRY_BUCKET, bucket))
    }
    fun openInbox(context: Context) = context.startActivity(inboxIntent(context))
    fun openAi(context: Context) = context.startActivity(aiIntent(context))
}
