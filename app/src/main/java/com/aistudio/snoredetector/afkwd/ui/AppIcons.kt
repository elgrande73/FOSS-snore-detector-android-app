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

    val Pause: ImageVector by lazy {
        icon("Pause") {
            moveTo(6f, 5f); horizontalLineTo(10f); verticalLineTo(19f); horizontalLineTo(6f); close()
            moveTo(14f, 5f); horizontalLineTo(18f); verticalLineTo(19f); horizontalLineTo(14f); close()
        }
    }

    val Next: ImageVector by lazy {
        icon("Next") {
            moveTo(6f, 18f); lineTo(14.5f, 12f); lineTo(6f, 6f); close()
            moveTo(16f, 6f); horizontalLineTo(18f); verticalLineTo(18f); horizontalLineTo(16f); close()
        }
    }

    val Previous: ImageVector by lazy {
        icon("Previous") {
            moveTo(18f, 18f); lineTo(9.5f, 12f); lineTo(18f, 6f); close()
            moveTo(6f, 6f); horizontalLineTo(8f); verticalLineTo(18f); horizontalLineTo(6f); close()
        }
    }

    val Minus: ImageVector by lazy {
        icon("Minus") {
            moveTo(5f, 11f); horizontalLineTo(19f); verticalLineTo(13f); horizontalLineTo(5f); close()
        }
    }

    /** "label" from the Material icons, Apache License 2.0. */
    val Label: ImageVector by lazy {
        icon("Label") {
            moveTo(17.63f, 5.84f); curveTo(17.27f, 5.33f, 16.67f, 5f, 16f, 5f); lineTo(5f, 5.01f); curveTo(3.9f, 5.01f, 3f, 5.9f, 3f, 7f); verticalLineToRelative(10f)
            curveToRelative(0f, 1.1f, 0.9f, 1.99f, 2f, 1.99f); lineTo(16f, 19f); curveToRelative(0.67f, 0f, 1.27f, -0.33f, 1.63f, -0.84f); lineTo(22f, 12f); close()
        }
    }

    /** "mic" from the Material icons, Apache License 2.0. */
    val Microphone: ImageVector by lazy {
        icon("Microphone") {
            moveTo(12f, 14f); curveToRelative(1.66f, 0f, 2.99f, -1.34f, 2.99f, -3f); lineTo(15f, 5f)
            curveToRelative(0f, -1.66f, -1.34f, -3f, -3f, -3f); reflectiveCurveTo(9f, 3.34f, 9f, 5f); verticalLineToRelative(6f)
            curveToRelative(0f, 1.66f, 1.34f, 3f, 3f, 3f); close()
            moveTo(17.3f, 11f); curveToRelative(0f, 3f, -2.54f, 5.1f, -5.3f, 5.1f); reflectiveCurveTo(6.7f, 14f, 6.7f, 11f); lineTo(5f, 11f)
            curveToRelative(0f, 3.41f, 2.72f, 6.23f, 6f, 6.72f); lineTo(11f, 21f); horizontalLineToRelative(2f); verticalLineToRelative(-3.28f)
            curveToRelative(3.28f, -0.48f, 6f, -3.3f, 6f, -6.72f); horizontalLineToRelative(-1.7f); close()
        }
    }

    private fun icon(name: String, draw: PathBuilder.() -> Unit): ImageVector =
        ImageVector.Builder(name, 24.dp, 24.dp, 24f, 24f)
            .path(fill = SolidColor(Color.Black), pathBuilder = draw)
            .build()
}
