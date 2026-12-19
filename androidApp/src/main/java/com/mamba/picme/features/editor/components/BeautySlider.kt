package com.mamba.picme.features.editor.components

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.clickable
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.mamba.picme.core.designsystem.CameraTokens
import com.mamba.picme.core.designsystem.components.AppSlider
import com.mamba.picme.core.designsystem.components.AppSliderStyle

@Composable
fun BeautySlider(
    icon: ImageVector,
    label: String,
    value: Float,
    valueRange: ClosedFloatingPointRange<Float> = 0f..100f,
    onValueChange: (Float) -> Unit,
    onReset: () -> Unit
) {
    val displayValue = if (valueRange.start < 0) {
        value.toInt()
    } else {
        (value * 100 / valueRange.endInclusive).toInt()
    }
    val isChanged = value != 0f

    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.clickable(onClick = onReset)
            ) {
                Icon(
                    imageVector = icon,
                    contentDescription = null,
                    tint = if (isChanged) {
                        CameraTokens.cameraAccent
                    } else {
                        CameraTokens.cameraAccentOn.copy(alpha = 0.6f)
                    },
                    modifier = Modifier.size(18.dp)
                )
                Spacer(modifier = Modifier.width(8.dp))
                Text(
                    text = label,
                    color = CameraTokens.cameraAccentOn,
                    fontSize = 14.sp,
                    fontWeight = FontWeight.Medium
                )
            }

            Text(
                text = if (isChanged) "$displayValue" else "--",
                color = if (isChanged) {
                    CameraTokens.cameraAccent
                } else {
                    CameraTokens.cameraAccentOn.copy(alpha = 0.4f)
                },
                fontSize = 14.sp,
                fontWeight = FontWeight.Bold
            )
        }

        AppSlider(
            value = value,
            onValueChange = onValueChange,
            valueRange = valueRange,
            style = AppSliderStyle.CameraOverlay,
            modifier = Modifier
                .fillMaxWidth()
                .height(32.dp)
        )
    }
}
