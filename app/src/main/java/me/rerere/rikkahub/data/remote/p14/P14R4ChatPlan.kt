package me.rerere.rikkahub.data.remote.p14

/** Native free chat and deliberate Capture must never share the Entry-create operation. */
internal fun p14ChatOperation(existing: Boolean, confirmedR4: Boolean, capture: Boolean): String = when {
    existing -> "SEND_MESSAGE"
    confirmedR4 && !capture -> "CREATE_FREE_CONVERSATION_WITH_MESSAGE"
    else -> "CREATE_ENTRY_WITH_MESSAGE"
}

/** Fail closed if a reused identity is bound to an Entry rather than a free conversation. */
internal fun requireP14FreeConversation(id: String, response: kotlinx.serialization.json.JsonObject) {
    require(response["entry_id"] == kotlinx.serialization.json.JsonNull) { "Conversation is not free" }
    require(response["conversation_id"] == kotlinx.serialization.json.JsonPrimitive(id)) { "Conversation identity mismatch" }
}

internal fun p14ConversationCategory(entryReference: String?, hasNativeEntryMarker: Boolean): String =
    if (!entryReference.isNullOrBlank() || hasNativeEntryMarker) "entry" else "free"
