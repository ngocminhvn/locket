package com.locket.app.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.unit.dp

/** Compact menus wrap their content; search pickers keep room for results. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun CaptionPickerSheet(
    onDismiss: () -> Unit,
    compact: Boolean = false,
    content: @Composable ColumnScope.() -> Unit
) {
    // Constrain the content, not the modal's outer layout: the latter must
    // retain the full window so the sheet anchors to the bottom correctly.
    val compactContentMax = (LocalConfiguration.current.screenHeightDp.dp * 0.54f - 29.dp)
        .coerceAtLeast(0.dp)
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        modifier = if (compact) Modifier else Modifier.fillMaxHeight(0.90f),
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = compact),
        containerColor = Color(0xFF242424),
        contentColor = Color.White,
        shape = RoundedCornerShape(topStart = 30.dp, topEnd = 30.dp),
        dragHandle = {
            Box(
                Modifier.padding(top = 13.dp, bottom = 12.dp)
                    .size(width = 34.dp, height = 4.dp)
                    .background(Color.White.copy(alpha = 0.20f), CircleShape)
            )
        },
        content = {
            if (compact) {
                Column(Modifier.fillMaxWidth().heightIn(max = compactContentMax)) {
                    content()
                }
            } else {
                content()
            }
        }
    )
}
