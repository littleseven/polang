package com.mamba.picme.features.chat.openui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.ImageNotSupported
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import coil.compose.SubcomposeAsyncImage
import com.mamba.picme.R
import com.mamba.picme.core.designsystem.IconSize
import com.mamba.picme.core.image.faceAwareVerticalAlignment

@Composable
internal fun PhotoGridCell(
    photo: OpenUiPhoto?,
    modifier: Modifier = Modifier,
    onClick: () -> Unit,
) {
    if (photo == null) {
        Box(modifier = modifier)
        return
    }
    val previewLabel = stringResource(R.string.cd_image_preview)
    SubcomposeAsyncImage(
        model = photo.uri,
        contentDescription = null,
        contentScale = ContentScale.Crop,
        alignment = faceAwareVerticalAlignment(photo.faceFocusY),
        modifier = modifier.clickable(
            onClickLabel = previewLabel,
            role = Role.Image,
            onClick = onClick,
        ),
        loading = {
            Box(
                modifier = Modifier
                    .matchParentSize()
                    .background(MaterialTheme.colorScheme.surfaceVariant),
                contentAlignment = Alignment.Center,
            ) {
                CircularProgressIndicator(
                    modifier = Modifier.size(IconSize.lg),
                    strokeWidth = IconSize.strokeWidth,
                )
            }
        },
        error = {
            Box(
                modifier = Modifier
                    .matchParentSize()
                    .background(MaterialTheme.colorScheme.surfaceVariant),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    imageVector = Icons.Rounded.ImageNotSupported,
                    contentDescription = stringResource(R.string.chat_image_load_failed),
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.size(IconSize.lg),
                )
            }
        },
    )
}
