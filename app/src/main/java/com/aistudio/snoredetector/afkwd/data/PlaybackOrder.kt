package com.aistudio.snoredetector.afkwd.data

import java.io.File

/** Finds the neighbours of a recording in the History list, skipping events without audio. */
object PlaybackOrder {
    fun hasAudio(event: SnoreEvent): Boolean =
        event.audioFilePath?.let { path -> File(path).let { it.isFile && it.length() > 0L } } == true

    /**
     * The first playable event below [currentId] in [events], or above it when [step] is -1.
     * Starts at the top of the list when nothing has been played yet.
     */
    fun neighbour(
        events: List<SnoreEvent>,
        currentId: Int?,
        step: Int = 1,
        isPlayable: (SnoreEvent) -> Boolean = ::hasAudio
    ): SnoreEvent? {
        val current = events.indexOfFirst { it.id == currentId }
        if (current == -1) return events.firstOrNull(isPlayable)
        val candidates = if (step > 0) events.drop(current + 1) else events.take(current).asReversed()
        return candidates.firstOrNull(isPlayable)
    }
}
