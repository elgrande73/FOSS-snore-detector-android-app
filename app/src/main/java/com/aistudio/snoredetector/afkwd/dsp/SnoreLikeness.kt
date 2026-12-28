package com.aistudio.snoredetector.afkwd.dsp

import kotlin.math.ln

/**
 * Judges how much a single sound resembles a snore: it starts at 100 percent and loses points for
 * everything that speaks against it.
 *
 * | Against a snore          | Typical for               | Points | None up to | All from |
 * |--------------------------|---------------------------|--------|------------|----------|
 * | Loudness and tone jump   | speech, rustling, knocks  | 100    | 2.5        | 11       |
 * | Clear pitch              | speech, humming           | 60     | 60 %       | 90 %     |
 * | Too long for a breath    | traffic, appliances       | 80     | 2.5 s      | 5 s      |
 * | Too short for a breath   | knocks, clicks            | 40     | 0.6 s      | 0.2 s    |
 * | Quiet and not deep       | breathing                 | 60     | 0 %        | 30 %     |
 *
 * The numbers come from about 740 snoring recordings and 5,000 others (speech, television, humming,
 * movement, coughs, pets, traffic), played through simulated rooms and microphones. Half of the
 * recordings were kept apart to check the result. See ARCHITECTURE.md.
 */
object SnoreLikeness {
    fun deductions(sound: Sound): Deductions = deductions(sound.seconds, sound.loudness, sound.measures)

    fun deductions(seconds: Float, loudness: Float, measures: SoundMeasures) = Deductions(
        unsteady = 100f * ramp(unsteadiness(measures), 2.5f, 11f),
        voice = 60f * ramp(measures.pitchClarity, 0.6f, 0.9f),
        length = 80f * ramp(ln(seconds), ln(2.5f), ln(5f)) + 40f * ramp(-ln(seconds), -ln(0.6f), -ln(0.2f)),
        breathing = 60f * ramp(requiredDeepShare(loudness) - measures.deepShare, 0f, 0.3f)
    )

    /** Changes of loudness and tone in one number. Snores are around 3.5, speech around 7. */
    fun unsteadiness(measures: SoundMeasures): Float = measures.levelChange + 0.12f * measures.toneChange

    /** The quieter a sound is, the deeper it has to be: quiet sounds without deep parts are breaths. */
    fun requiredDeepShare(loudness: Float): Float = 0.7f * (1f - ramp(loudness, 8f, 22f))

    /** 0 up to [none], 1 from [all], and evenly rising in between. */
    private fun ramp(value: Float, none: Float, all: Float): Float = ((value - none) / (all - none)).coerceIn(0f, 1f)
}
