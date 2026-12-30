package com.aistudio.snoredetector.afkwd.dsp

/** Turns levels relative to full scale into the dB of a sound level meter, dB(A). */
object LevelScale {
    /**
     * Android asks phone makers to let 90 dB arrive as an average of 2500 in 16-bit samples, which is
     * 22.35 dB below full scale. Many don't, which [MicrophoneHiss] finds out and corrects.
     */
    const val FULL_SCALE_DB = 112.35f

    /** Phones can't measure less than this, and no bedroom is quieter. */
    const val QUIETEST_DB = 28f

    /** @param correction see [MicrophoneHiss.correction]. */
    fun toDecibels(level: Float, correction: Float): Float = (level + FULL_SCALE_DB + correction).coerceAtLeast(QUIETEST_DB)
}
