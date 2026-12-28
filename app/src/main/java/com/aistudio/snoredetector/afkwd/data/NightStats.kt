package com.aistudio.snoredetector.afkwd.data

import androidx.compose.runtime.Immutable
import java.util.Calendar
import java.util.GregorianCalendar
import java.util.TimeZone

enum class NightStatus { OK, TOO_SHORT, NO_MONITORED_TIME }

/** Everything recorded during one night, which may be several sessions. */
@Immutable
data class NightSummary(
    val epochDay: Long,                     // Calendar date the night began on, days since 1970-01-01
    val startTime: Long,
    val endTime: Long,
    val sessionCount: Int,
    val monitoredMinutes: Double,
    val snoreEventCount: Int,
    val totalSnoreMinutes: Double,
    val longestEpisodeSeconds: Double,
    val avgPeakDb: Float?,
    val maxPeakDb: Float?,
    val backgroundDb: Float?,
    val appVersion: String?,
    val detectionSettings: String?,
    val status: NightStatus,
    val breakdown: ScoreBreakdown?,
    val sessionIds: List<Long> = emptyList(),
    val tags: Set<String> = emptySet(),
    val mediaGapMinutes: Double = 0.0,
    val microphoneGapMinutes: Double = 0.0,
    /** The app was not running, although it should have been. */
    val interruptedMinutes: Double = 0.0,
    /** Monitoring was switched off between two sessions. */
    val breakMinutes: Double = 0.0,
    /** False for a nap or a test during the day. */
    val isAtNight: Boolean = true
) {
    val score: Int? get() = breakdown?.score
}

data class TrendPoint(val epochDay: Long, val value: Double)

enum class ChangeKind { APP_UPDATE, SETTINGS }

data class ChangeMarker(val epochDay: Long, val kind: ChangeKind)

data class TagComparison(
    val tag: String,
    val averageWith: Double,
    val nightsWith: Int,
    val averageWithout: Double,
    val nightsWithout: Int
)

/** Short notes on a night, such as "Alcohol". Stored one per line, so a tag can contain commas. */
object NightTags {
    const val MAX_LENGTH = 30

    fun parse(stored: String?): Set<String> =
        stored?.lineSequence()?.map { it.trim() }?.filter { it.isNotEmpty() }?.toSet().orEmpty()

    fun format(tags: Set<String>): String? =
        tags.mapNotNull(::clean).distinct().sorted().joinToString("\n").ifEmpty { null }

    /** A tag as typed by the user, or null if nothing is left of it. */
    fun clean(input: String): String? =
        input.replace(Regex("\\s+"), " ").trim().take(MAX_LENGTH).trim().ifEmpty { null }
}

data class PeriodComparison(
    val recentAverage: Double?,
    val previousAverage: Double?,
    val recentNights: Int,
    val previousNights: Int
) {
    val change: Double?
        get() = if (recentAverage != null && previousAverage != null) recentAverage - previousAverage else null

    /** Null when there is nothing to compare against, including a previous average of 0. */
    val percentChange: Double?
        get() {
            val delta = change ?: return null
            val base = previousAverage ?: return null
            return if (base == 0.0) null else delta / base * 100.0
        }
}

/**
 * Turns stored sessions into nights and trends. All pure, with java.util calendars because
 * java.time needs API 26 and the app supports API 24.
 */
object NightStats {
    /** The date of a night changes at noon, so 23:50 and 00:20 are the same one. */
    const val NIGHT_START_HOUR = 12

    /** During these hours it is day, for most people. */
    private val DAYTIME_HOURS = 9 until 18

    /** Below this much monitored time a score is flagged and left out of trends by default. */
    const val MIN_RELIABLE_MINUTES = 120.0

    const val MOVING_AVERAGE_DAYS = 7

    private const val MILLIS_PER_DAY = 86_400_000L

    /** The night [timestamp] belongs to, as the local calendar date on which that night began. */
    fun nightEpochDay(timestamp: Long, timeZone: TimeZone = TimeZone.getDefault()): Long {
        val local = Calendar.getInstance(timeZone).apply { timeInMillis = timestamp }
        if (local.get(Calendar.HOUR_OF_DAY) < NIGHT_START_HOUR) local.add(Calendar.DAY_OF_MONTH, -1)
        val utcDate = GregorianCalendar(TimeZone.getTimeZone("UTC")).apply {
            clear()
            set(local.get(Calendar.YEAR), local.get(Calendar.MONTH), local.get(Calendar.DAY_OF_MONTH))
        }
        return utcDate.timeInMillis / MILLIS_PER_DAY
    }

    /**
     * Whether the night that began on [epochDay] is the last one at [now]: in the morning and by day the
     * one of yesterday evening. The next one takes its place at midnight, so it is never two at once.
     */
    fun isLastNight(epochDay: Long, now: Long = System.currentTimeMillis(), timeZone: TimeZone = TimeZone.getDefault()): Boolean =
        nightEpochDay(now - MILLIS_PER_DAY / 2, timeZone) == epochDay

    /** Midnight UTC of [epochDay], for formatting with a UTC date formatter. */
    fun epochDayToUtcMillis(epochDay: Long): Long = epochDay * MILLIS_PER_DAY

    /**
     * One [NightSummary] per night, oldest first. Two can have the same date, see [onePerDate]. Counts
     * exactly what History lists, also the time without snoring: otherwise nights would look worse than
     * they were.
     */
    fun summarize(
        sessions: List<MonitoringSession>,
        timeZone: TimeZone = TimeZone.getDefault()
    ): List<NightSummary> = groupIntoNights(sessions.filter { it.hasResult }, { it.startTime }, { it.endTime }, timeZone).map { summarizeNight(it, timeZone) }

    /**
     * The sessions of each night, oldest first. Whoever stops monitoring and goes on later still has
     * the same night: if less than [SESSION_GAP_MILLIS] lie in between, whatever the clock says, and
     * otherwise if both began in the evening, the night or the morning of the same date.
     */
    fun <T> groupIntoNights(sessions: List<T>, start: (T) -> Long, end: (T) -> Long, timeZone: TimeZone = TimeZone.getDefault()): List<List<T>> {
        val nights = ArrayList<MutableList<T>>()
        for (session in sessions.sortedBy(start)) {
            val night = nights.lastOrNull()
            val isSame = night != null && (start(session) - night.maxOf(end) < SESSION_GAP_MILLIS || isSameNight(start(night.last()), start(session), timeZone))
            if (isSame) night!! += session else nights += mutableListOf(session)
        }
        return nights
    }

    private fun isSameNight(first: Long, second: Long, timeZone: TimeZone): Boolean =
        !isDaytime(first, timeZone) && !isDaytime(second, timeZone) && nightEpochDay(first, timeZone) == nightEpochDay(second, timeZone)

    private fun isDaytime(timestamp: Long, timeZone: TimeZone): Boolean =
        Calendar.getInstance(timeZone).apply { timeInMillis = timestamp }.get(Calendar.HOUR_OF_DAY) in DAYTIME_HOURS

    /** For trends, in which a date has one value: a night counts, not the nap or the test on the same day. */
    fun onePerDate(nights: List<NightSummary>): List<NightSummary> =
        nights.groupBy { it.epochDay }.values.map { sameDate -> sameDate.maxBy { it.monitoredMinutes } }

    /** @param sessions of one night, oldest first */
    fun summarizeNight(sessions: List<MonitoringSession>, timeZone: TimeZone = TimeZone.getDefault()): NightSummary {
        // A backfilled session has events but no monitored time. Counting those events against
        // another session's hours would inflate the rates, so it only stands in when alone.
        val measured = sessions.filterNot { it.isBackfilled }
        val used = measured.ifEmpty { sessions }

        val monitoredMinutes = used.sumOf { it.monitoredMinutes }
        val eventCount = used.sumOf { it.snoreEventCount }
        val snoreMinutes = used.sumOf { it.totalSnoreMinutes }
        val longest = used.maxOf { it.longestEpisodeSeconds }
        val avgPeak = weightedAverage(used) { it.avgPeakDb?.toDouble()?.to(it.snoreEventCount.toDouble()) }
        val background = weightedAverage(used) { it.backgroundDb?.toDouble()?.to(it.monitoredMinutes) }
        // Sessions before 2.0 only have the average levels
        val loudness = weightedAverage(used) { it.aboveRoomDb?.toDouble()?.to(it.totalSnoreMinutes) }
            ?: if (avgPeak != null && background != null) (avgPeak - background).coerceAtLeast(0.0) else null

        return NightSummary(
            epochDay = nightEpochDay(sessions.first().startTime, timeZone),
            startTime = sessions.first().startTime,
            endTime = sessions.maxOf { it.endTime },
            sessionCount = sessions.size,
            monitoredMinutes = monitoredMinutes,
            snoreEventCount = eventCount,
            totalSnoreMinutes = snoreMinutes,
            longestEpisodeSeconds = longest,
            avgPeakDb = avgPeak?.toFloat(),
            maxPeakDb = used.mapNotNull { it.maxPeakDb }.maxOrNull(),
            backgroundDb = background?.toFloat(),
            appVersion = sessions.last().appVersion,
            detectionSettings = sessions.last().detectionSettings,
            status = when {
                measured.isEmpty() -> NightStatus.NO_MONITORED_TIME
                monitoredMinutes < MIN_RELIABLE_MINUTES -> NightStatus.TOO_SHORT
                else -> NightStatus.OK
            },
            breakdown = if (measured.isEmpty()) {
                null
            } else {
                SnoreScore.calculate(monitoredMinutes, snoreMinutes, loudness)
            },
            sessionIds = sessions.map { it.id },
            tags = sessions.flatMap { NightTags.parse(it.tags) }.toSet(),
            mediaGapMinutes = used.sumOf { it.mediaGapMinutes ?: 0.0 },
            microphoneGapMinutes = used.sumOf { it.microphoneGapMinutes ?: 0.0 },
            interruptedMinutes = measured.sumOf(::interruptedMinutes),
            breakMinutes = breakMillis(sessions) / 60_000.0,
            isAtNight = sessions.any { !isDaytime(it.startTime, timeZone) || !isDaytime(it.endTime, timeZone) }
        )
    }

    /** Whatever is left of a session. */
    private fun interruptedMinutes(session: MonitoringSession): Double = with(session) {
        ((endTime - startTime) / 60_000.0 - monitoredMinutes - (mediaGapMinutes ?: 0.0) - (microphoneGapMinutes ?: 0.0)).coerceAtLeast(0.0)
    }

    /** Nobody knows what happened between two sessions of version 1. */
    private fun breakMillis(sessions: List<MonitoringSession>): Long {
        var end = sessions.first().endTime
        var sum = 0L
        for (session in sessions) {
            if (session.startTime > end && !session.isBackfilled) sum += session.startTime - end
            end = maxOf(end, session.endTime)
        }
        return sum
    }

    private fun weightedAverage(
        sessions: List<MonitoringSession>,
        valueAndWeight: (MonitoringSession) -> Pair<Double, Double>?
    ): Double? {
        val pairs = sessions.mapNotNull(valueAndWeight).filter { it.second > 0.0 }
        val totalWeight = pairs.sumOf { it.second }
        return if (pairs.isEmpty()) null else pairs.sumOf { it.first * it.second } / totalWeight
    }

    /** Nights that count towards trends: scored, and long enough unless [includeShort] is set. */
    fun trendNights(nights: List<NightSummary>, includeShort: Boolean): List<NightSummary> =
        nights.filter { it.score != null && (includeShort || it.status == NightStatus.OK) }

    /**
     * For each night, the mean score of the nights within [windowDays] calendar days, with the night
     * in the middle. If the window ended with the night, the line would lag half a week behind it. The
     * window is measured in days, not rows, so a skipped week does not pull in old nights.
     */
    fun movingAverage(
        nights: List<NightSummary>,
        windowDays: Int = MOVING_AVERAGE_DAYS
    ): List<TrendPoint> {
        val scored = nights.filter { it.score != null }
        return scored.map { night ->
            val window = night.epochDay - windowDays / 2..night.epochDay + windowDays / 2
            val values = scored.filter { it.epochDay in window }.mapNotNull { it.score }
            TrendPoint(night.epochDay, values.average())
        }
    }

    /** Marks the first night on a new app version or with new detection settings. */
    fun changeMarkers(nights: List<NightSummary>): List<ChangeMarker> {
        val markers = mutableListOf<ChangeMarker>()
        var version: String? = null
        var settings: String? = null
        for (night in nights) {
            night.appVersion?.let {
                if (version != null && it != version) markers += ChangeMarker(night.epochDay, ChangeKind.APP_UPDATE)
                version = it
            }
            night.detectionSettings?.let {
                if (settings != null && it != settings) markers += ChangeMarker(night.epochDay, ChangeKind.SETTINGS)
                settings = it
            }
        }
        return markers
    }

    /** The average score of the nights with and without each tag, for tags that have both. */
    fun compareTags(nights: List<NightSummary>): List<TagComparison> {
        val scored = nights.filter { it.score != null }
        return scored.flatMap { it.tags }.distinct().sorted().mapNotNull { tag ->
            val (with, without) = scored.partition { tag in it.tags }
            if (without.isEmpty()) return@mapNotNull null
            TagComparison(
                tag = tag,
                averageWith = with.mapNotNull { it.score }.average(),
                nightsWith = with.size,
                averageWithout = without.mapNotNull { it.score }.average(),
                nightsWithout = without.size
            )
        }
    }

    /** Compares the [days] up to and including [today] with the [days] before that. */
    fun comparePeriods(
        nights: List<NightSummary>,
        today: Long,
        days: Int
    ): PeriodComparison {
        val recentStart = today - days + 1
        val recent = nights.filter { it.epochDay in recentStart..today }.mapNotNull { it.score }
        val previous = nights.filter { it.epochDay in (recentStart - days) until recentStart }
            .mapNotNull { it.score }
        return PeriodComparison(
            recentAverage = recent.takeIf { it.isNotEmpty() }?.average(),
            previousAverage = previous.takeIf { it.isNotEmpty() }?.average(),
            recentNights = recent.size,
            previousNights = previous.size
        )
    }
}
