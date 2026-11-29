package com.orgista.openpanel

import androidx.compose.runtime.Composable
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.window.core.layout.computeWindowSizeClass
import androidx.window.core.layout.WindowSizeClass

data class HomeWindowSize(val width: Float, val height: Float, val sizeClass: WindowSizeClass) {
    val compact get() = !sizeClass.isWidthAtLeastBreakpoint(WindowSizeClass.WIDTH_DP_MEDIUM_LOWER_BOUND)
}

@Composable
fun homeWindowSize(): HomeWindowSize {
    val bounds = LocalWindowInfo.current.containerSize
    val density = LocalDensity.current.density
    val width = bounds.width / density
    val height = bounds.height / density
    return HomeWindowSize(width, height, WindowSizeClass.BREAKPOINTS_V2.computeWindowSizeClass(width, height))
}
