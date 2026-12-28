package com.aistudio.snoredetector.afkwd.ui

import androidx.annotation.StringRes
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.wrapContentWidth
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.List
import androidx.compose.material.icons.filled.DateRange
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationRail
import androidx.compose.material3.NavigationRailItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import com.aistudio.snoredetector.afkwd.R

/** The app's screens in the order of the navigation bar and of Ctrl+1 to Ctrl+5. */
enum class AppTab(@param:StringRes val label: Int, val icon: ImageVector, val testTag: String) {
    DASHBOARD(R.string.tab_dashboard, Icons.Default.Home, "nav_dashboard_tab"),
    HISTORY(R.string.tab_history, Icons.AutoMirrored.Filled.List, "nav_history_tab"),
    STATISTICS(R.string.tab_statistics, Icons.Default.DateRange, "nav_statistics_tab"),
    SETTINGS(R.string.tab_settings, Icons.Default.Settings, "nav_settings_tab"),
    GUIDE(R.string.tab_guide, Icons.Default.Info, "nav_guide_tab")
}

/**
 * The navigation around the selected screen: a bar at the bottom, or a rail at the side when the
 * window is wide or too low to give a bar's height away, as in landscape or on a cover screen.
 */
@Composable
fun AppNavigation(selected: AppTab, onSelect: (AppTab) -> Unit, content: @Composable () -> Unit) {
    val configuration = LocalConfiguration.current
    val useRail = configuration.screenWidthDp >= 600 || configuration.screenHeightDp < 480

    if (useRail) {
        Row(modifier = Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background)) {
            NavigationRail(
                containerColor = MaterialTheme.colorScheme.surface,
                modifier = Modifier.testTag("app_navigation_rail")
            ) {
                val labelStyle = fittingLabelStyle { widths -> RAIL_LABEL_WIDTH.toPx() / widths.max() }
                androidx.compose.foundation.layout.Column(
                    // Five items are taller than a phone on its side
                    modifier = Modifier.fillMaxHeight().verticalScroll(rememberScrollState())
                ) {
                    AppTab.entries.forEach { tab ->
                        NavigationRailItem(
                            selected = selected == tab,
                            onClick = { onSelect(tab) },
                            label = { Text(stringResource(tab.label), style = labelStyle, maxLines = 1, softWrap = false) },
                            icon = { Icon(imageVector = tab.icon, contentDescription = null) },
                            modifier = Modifier.testTag(tab.testTag)
                        )
                    }
                }
            }
            Box(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxHeight()
                    .windowInsetsPadding(
                        WindowInsets.safeDrawing.only(WindowInsetsSides.Vertical + WindowInsetsSides.End)
                    ),
                contentAlignment = Alignment.TopCenter
            ) {
                Box(modifier = Modifier.widthIn(max = MAX_CONTENT_WIDTH).fillMaxSize()) { content() }
            }
        }
    } else {
        Scaffold(
            modifier = Modifier.fillMaxSize(),
            contentWindowInsets = WindowInsets.safeDrawing,
            bottomBar = {
                BoxWithConstraints {
                    val item = (maxWidth - NAVIGATION_BAR_GAP * (AppTab.entries.size - 1)) / AppTab.entries.size
                    // A long label may use the room that the ones beside it leave
                    val labelStyle = fittingLabelStyle { widths ->
                        val distance = (item + NAVIGATION_BAR_GAP - LABEL_GAP).toPx()
                        minOf(item.toPx() / maxOf(widths.first(), widths.last()), widths.zipWithNext { one, next -> distance / ((one + next) / 2f) }.min())
                    }
                    NavigationBar(
                        containerColor = MaterialTheme.colorScheme.surface,
                        tonalElevation = 8.dp,
                        modifier = Modifier.testTag("app_bottom_bar")
                    ) {
                        AppTab.entries.forEach { tab ->
                            NavigationBarItem(
                                selected = selected == tab,
                                onClick = { onSelect(tab) },
                                label = {
                                    Text(stringResource(tab.label), style = labelStyle, maxLines = 1, softWrap = false, modifier = Modifier.wrapContentWidth(unbounded = true))
                                },
                                icon = { Icon(imageVector = tab.icon, contentDescription = null) },
                                modifier = Modifier.testTag(tab.testTag)
                            )
                        }
                    }
                }
            }
        ) { innerPadding ->
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(MaterialTheme.colorScheme.background)
                    .padding(innerPadding)
            ) { content() }
        }
    }
}

// What Material leaves free between the items, and the least that has to stay free between two labels
private val NAVIGATION_BAR_GAP = 8.dp
private val LABEL_GAP = 6.dp
private val RAIL_LABEL_WIDTH = 76.dp

/**
 * The navigation label style in the user's font size, or smaller where the labels would not fit. The
 * bar can't grow sideways, and a cut-off label helps nobody.
 * @param room how many times larger the labels could be with these widths in pixels
 */
@Composable
private fun fittingLabelStyle(room: Density.(widths: List<Int>) -> Float): TextStyle {
    val style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.SemiBold)
    val measurer = rememberTextMeasurer()
    val density = LocalDensity.current
    val labels = AppTab.entries.map { stringResource(it.label) }
    val factor = density.room(labels.map { measurer.measure(it, style, softWrap = false).size.width })
    return remember(style, density, factor) {
        if (factor >= 1f) return@remember style
        with(density) {
            // In pixels, because Android does not scale all sp sizes by the same amount
            style.copy(
                fontSize = (style.fontSize.toPx() * factor).toSp(),
                letterSpacing = (style.letterSpacing.toPx() * factor).toSp()
            )
        }
    }
}
