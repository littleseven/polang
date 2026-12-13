package com.mamba.picme.features.chat.artifacts

import androidx.compose.runtime.Composable
import androidx.compose.runtime.produceState
import com.mamba.picme.domain.artifact.ArtifactContent
import com.mamba.picme.domain.artifact.ArtifactPresentationPolicy
import com.mamba.picme.domain.artifact.ArtifactStore
import com.mamba.picme.domain.artifact.RendererHint
import com.mamba.picme.domain.chat.MessagePart
import com.mamba.picme.domain.chat.openui.OpenUiContract
import kotlinx.coroutines.flow.first

@Composable
fun rememberPhotoSetOpenUiPart(
    ref: MessagePart.ArtifactRef,
    store: ArtifactStore,
): MessagePart.OpenUiCard? = produceState<MessagePart.OpenUiCard?>(null, ref.artifactId, ref.revisionId) {
    val artifact = store.observe(ref.artifactId).first()
    val revision = store.revision(ref.artifactId, ref.revisionId)
    val content = revision?.content as? ArtifactContent.Text
    value = if (
        artifact != null &&
        ArtifactPresentationPolicy.rendererFor(artifact) in
            setOf(RendererHint.NATIVE_PHOTO_GRID, RendererHint.OPENUI) &&
        content != null
    ) {
        MessagePart.OpenUiCard(
            partId = ref.partId,
            program = content.value,
            fallbackSummary = ref.fallbackSummary,
            viewState = revision?.metadata?.get("viewState"),
            langVersion = OpenUiContract.LANG_VERSION,
        )
    } else {
        null
    }
}.value
