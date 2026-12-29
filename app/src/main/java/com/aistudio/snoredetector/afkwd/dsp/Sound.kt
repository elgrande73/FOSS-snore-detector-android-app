package com.aistudio.snoredetector.afkwd.dsp

/** The three criteria a sound has to meet to count as a snore, who judges them, and what makes an episode of snores. A higher minimum is always stricter. */
data class DetectionConfig(
    /** How far the loudest moment has to rise above the room's background, in dB. */
    val minLoudness: Float = 7f,
    /** How much the sound has to sound like a snore, in percent. */
    val minLikeness: Float = 55f,
    /** How many such sounds have to come in a row, this one included. At 1, single sounds count. */
    val minSeries: Int = 3,
    /** An episode is over when no snore came for this many seconds. */
    val maxBreak: Int = 30,
    /** Who judges the likeness, and what comes in a row. */
    val listener: Listener = Listener.CLASSIC
)

/** What speaks against a snore, as points taken off 100 percent. */
data class Deductions(
    /** Loudness and tone jump around, as in speech or rustling. */
    val unsteady: Float = 0f,
    /** A clear pitch, as in a voice or a hum. */
    val voice: Float = 0f,
    /** Much longer or shorter than a breath. */
    val length: Float = 0f,
    /** Quiet and without deep sound, as in breathing. */
    val breathing: Float = 0f
) {
    val total get() = unsteady + voice + length + breathing

    fun largest(): Rejection? = listOf(
        unsteady to Rejection.UNSTEADY, voice to Rejection.VOICE, length to Rejection.LENGTH, breathing to Rejection.BREATHING
    ).maxBy { it.first }.takeIf { it.first > 0 }?.second
}

/** One sound that rose above the room's background, with everything the criteria need. */
class Sound(
    override val startMillis: Long,
    val seconds: Float,
    override val loudness: Float,
    /** Average level in dB relative to full scale, weighted the way the ear hears it. */
    val averageLevel: Float,
    val loudestLevel: Float,
    val measures: SoundMeasures,
    /** Distribution over the [Bands]. */
    val tone: FloatArray
) : HeardSound {
    override val endMillis: Long = startMillis + (seconds * 1000).toLong()
    val deductions: Deductions = SnoreLikeness.deductions(this)
    private val classicLikeness = (100f - deductions.total).coerceIn(0f, 100f)
    override val flaw: Rejection? get() = deductions.largest()

    /** Comes a moment after the sound, before anybody judges it. Kept by [SnoreMonitor], like everything about the network. */
    override var hearing: Hearing? = null
        internal set
    internal var listener = Listener.CLASSIC

    /** How many sounds in a row the network takes for snoring, and the start of the last one. Kept by [RowCounter]. */
    internal var inARow: Int = 1
    internal var rowEndMillis: Long = startMillis

    /** What Classic says, whoever judges the sound. */
    val classic: Opinion get() = Opinion(classicLikeness.toInt(), alike)
    private val opinion: Opinion? get() = if (listener.usesNetwork) hearing?.let { listener.judge(classic, Opinion(it.likeness, inARow)) } else null

    override val likeness: Float get() = opinion?.likeness?.toFloat() ?: classicLikeness
    override val series: Int get() = opinion?.series ?: alike

    /** How many similar sounds follow each other. Grows while the series goes on. */
    internal var alike: Int = 1

    /** Its place in that series, the sound before it, and the start of the last one. Kept by [SeriesCounter]. */
    internal var position: Int = 1
    internal var previous: Sound? = null
    internal var seriesEndMillis: Long = startMillis

    /** Whether it belongs to an episode, as far as that is known by now. See [findEpisodes]. */
    var isSnore: Boolean = false
        internal set
}

/** The measured properties behind the likeness of [Sound.classic]. */
data class SoundMeasures(
    /** Average change of the level within 64 ms, in dB. */
    val levelChange: Float,
    /** Average change of the tone within 128 ms, in percent. See [Bands.toneDifference]. */
    val toneChange: Float,
    /** Clearness of a voice pitch, 0 to 1. */
    val pitchClarity: Float,
    /** Share of the sound below 880 Hz, 0 to 1. */
    val deepShare: Float
)
