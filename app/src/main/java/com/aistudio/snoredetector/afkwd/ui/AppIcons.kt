package com.aistudio.snoredetector.afkwd.ui

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.PathBuilder
import androidx.compose.ui.graphics.vector.path
import androidx.compose.ui.unit.dp

/** The few icons that the small core icon set lacks. The extended set would add megabytes. */
object AppIcons {
    val Stop: ImageVector by lazy {
        icon("Stop") {
            moveTo(6f, 6f); horizontalLineTo(18f); verticalLineTo(18f); horizontalLineTo(6f); close()
        }
    }

    val Save: ImageVector by lazy {
        icon("Save") {
            moveTo(10f, 3f); horizontalLineTo(14f); verticalLineTo(10f); horizontalLineTo(18f)
            lineTo(12f, 16f); lineTo(6f, 10f); horizontalLineTo(10f); close()
            moveTo(5f, 18f); horizontalLineTo(19f); verticalLineTo(20f); horizontalLineTo(5f); close()
        }
    }

    private fun icon(name: String, draw: PathBuilder.() -> Unit): ImageVector =
        ImageVector.Builder(name, 24.dp, 24.dp, 24f, 24f)
            .path(fill = SolidColor(Color.Black), pathBuilder = draw)
            .build()
}
