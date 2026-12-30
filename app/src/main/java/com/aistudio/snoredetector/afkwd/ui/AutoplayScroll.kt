package com.aistudio.snoredetector.afkwd.ui

import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.input.nestedscroll.nestedScroll

/** Whether the History list follows autoplay. The user scrolling away pauses that until they ask to return. */
@Stable
class AutoplayScrollState {
    var isFollowing by mutableStateOf(true)
        internal set

    fun backToCurrent() {
        isFollowing = true
    }

    private val userScroll = object : NestedScrollConnection {
        override fun onPreScroll(available: Offset, source: NestedScrollSource): Offset {
            // Only fingers, mouse wheels and touchpads; scrolling from code has another source
            if (source == NestedScrollSource.UserInput && available.y != 0f) isFollowing = false
            return Offset.Zero
        }
    }

    /** For the list itself. Moving the keyboard focus through the list counts as scrolling too. */
    val modifier: Modifier = Modifier
        .nestedScroll(userScroll)
        .onPreviewKeyEvent { event ->
            if (event.key in NAVIGATION_KEYS) isFollowing = false
            false
        }
}

private val NAVIGATION_KEYS =
    setOf(Key.Tab, Key.DirectionUp, Key.DirectionDown, Key.PageUp, Key.PageDown, Key.MoveHome, Key.MoveEnd)

@Composable
fun rememberAutoplayScroll(
    listState: LazyListState,
    rows: List<HistoryRow>,
    playingEventId: Int?,
    isAutoplaying: Boolean
): AutoplayScrollState {
    val state = remember { AutoplayScrollState() }
    LaunchedEffect(isAutoplaying) { if (isAutoplaying) state.isFollowing = true }
    // The night of the next recording can still be closed
    val index = if (playingEventId == null) null else remember(rows, playingEventId) { rows.indexOfEvent(playingEventId) }
    LaunchedEffect(index, isAutoplaying, state.isFollowing) {
        if (!isAutoplaying || !state.isFollowing || index == null) return@LaunchedEffect
        // A little above the top edge, so the previous recording stays partly in view
        listState.animateScrollToItem(index, -listState.layoutInfo.viewportSize.height / 5)
    }
    return state
}
