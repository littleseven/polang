package com.mamba.picme.domain.chat

fun updateOpenUiViewState(
    parts: List<MessagePart>,
    partId: String,
    viewState: String,
): List<MessagePart> {
    var changed = false
    val updated = parts.map { part ->
        if (part is MessagePart.OpenUiCard && part.partId == partId && part.viewState != viewState) {
            changed = true
            part.copy(viewState = viewState)
        } else {
            part
        }
    }
    return if (changed) updated else parts
}

fun ChatMessage.withOpenUiViewState(partId: String, viewState: String): ChatMessage {
    val updated = updateOpenUiViewState(parts, partId, viewState)
    if (updated === parts) return this
    return copy(
        content = projectChatRow(updated, role).content,
        parts = updated,
    )
}
