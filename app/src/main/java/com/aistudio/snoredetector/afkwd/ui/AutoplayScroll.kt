package com.aistudio.snoredetector.afkwd.ui

import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.Key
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
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.input.nestedscroll.nestedScroll
import com.aistudio.snoredetector.afkwd.data.SnoreEvent
import com.aistudio.snoredetector.afkwd.data.SnoreSession

/** Where [eventId] is in the list drawn by [sessionItems], which puts a header above each session. */
fun listIndexOf(sessions: List<SnoreSession>, eventId: Int): Int? {
    var index = 0
    for (session in sessions) {
        index++ // the session's header
        val position = session.events.indexOfFirst { it.id == eventId }
        if (position >= 0) return index + position
        index += session.events.size
    }
    return null
}

/** The event at [index] of that list, or the one below a header. */
fun eventAtListIndex(sessions: List<SnoreSession>, index: Int): SnoreEvent? {
    var remaining = index
    for (session in sessions) {
        if (remaining <= session.events.size && session.events.isNotEmpty()) return session.events[(remaining - 1).coerceAtLeast(0)]
        remaining = (remaining - session.events.size - 1).coerceAtLeast(0)
    }
    return null
}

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
    sessions: List<SnoreSession>,
    playingEventId: Int?,
    isAutoplaying: Boolean
): AutoplayScrollState {
    val state = remember { AutoplayScrollState() }
    LaunchedEffect(isAutoplaying) { if (isAutoplaying) state.isFollowing = true }
    LaunchedEffect(playingEventId, isAutoplaying, state.isFollowing) {
        if (!isAutoplaying || !state.isFollowing || playingEventId == null) return@LaunchedEffect
        listIndexOf(sessions, playingEventId)?.let { index ->
            // A little above the top edge, so the previous recording stays partly in view
            listState.animateScrollToItem(index, -listState.layoutInfo.viewportSize.height / 5)
        }
    }
    return state
}
