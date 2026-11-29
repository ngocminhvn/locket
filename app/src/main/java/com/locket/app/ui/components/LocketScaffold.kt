package com.locket.app.ui.components

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import com.locket.app.ui.glass.LocketNavigationGlassTheme
import com.locket.app.ui.theme.LocketBlack

/**
 * Persistent chrome for the authenticated main routes. The content slot may
 * switch between the pager and grid, without recreating the navigation slots
 * or the shared Liquid Glass backdrop. Full-screen detail routes stay outside.
 */
@Composable
internal fun LocketScaffold(
    topBar: @Composable BoxScope.() -> Unit,
    bottomBar: @Composable BoxScope.() -> Unit,
    overlay: @Composable BoxScope.() -> Unit = {},
    content: @Composable BoxScope.() -> Unit
) {
    LocketNavigationGlassTheme(background = LocketBlack) {
        Box(Modifier.fillMaxSize()) {
            content()
            topBar()
            bottomBar()
            overlay()
        }
    }
}
