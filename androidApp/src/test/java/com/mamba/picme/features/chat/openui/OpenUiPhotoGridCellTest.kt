package com.mamba.picme.features.chat.openui

import androidx.compose.foundation.layout.size
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.unit.dp
import com.mamba.picme.R
import org.robolectric.RuntimeEnvironment
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class OpenUiPhotoGridCellTest {

    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun decodeFailureShowsSquareErrorPlaceholder() {
        val errorText = RuntimeEnvironment.getApplication().getString(R.string.chat_image_load_failed)

        composeRule.setContent {
            MaterialTheme {
                PhotoGridCell(
                    photo = OpenUiPhoto(uri = "content://does.not.exist/1", faceFocusY = null),
                    modifier = Modifier.size(48.dp),
                    onClick = {},
                )
            }
        }

        composeRule.waitUntil(timeoutMillis = 10_000) {
            composeRule.onAllNodesWithContentDescription(errorText)
                .fetchSemanticsNodes().isNotEmpty()
        }
        composeRule.onNodeWithContentDescription(errorText).assertIsDisplayed()
    }
}
