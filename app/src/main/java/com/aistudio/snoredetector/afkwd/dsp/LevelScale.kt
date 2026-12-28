package com.aistudio.snoredetector.afkwd.dsp

/** Turns levels relative to full scale into the dB of a sound level meter, dB(A). */
object LevelScale {
    /**
     * Android asks phone makers to let 90 dB arrive as an average of 2500 in 16-bit samples, which is
     * 22.35 dB below full scale. Not every phone does, so all readings are estimates. Detection
     * doesn't depend on them: it only compares a sound with the room.
     */
    const val FULL_SCALE_DB = 112.35f

    fun toDecibels(level: Float): Float = (level + FULL_SCALE_DB).coerceAtLeast(0f)
}
