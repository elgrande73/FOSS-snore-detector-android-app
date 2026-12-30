package com.aistudio.snoredetector.afkwd.data

/** Finds the neighbours of a recording in the History list, skipping those that can't be heard. */
object PlaybackOrder {
    /**
     * The first playable event below [currentId] in [events], or above it when [step] is -1.
     * Starts at the top of the list when nothing has been played yet.
     */
    fun neighbour(
        events: List<SnoreEvent>,
        currentId: Int?,
        step: Int = 1,
        isPlayable: (SnoreEvent) -> Boolean
    ): SnoreEvent? {
        val current = events.indexOfFirst { it.id == currentId }
        if (current == -1) return events.firstOrNull(isPlayable)
        val candidates = if (step > 0) events.drop(current + 1) else events.take(current).asReversed()
        return candidates.firstOrNull(isPlayable)
    }
}
