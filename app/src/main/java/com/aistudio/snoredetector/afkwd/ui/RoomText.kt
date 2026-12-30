package com.aistudio.snoredetector.afkwd.ui

import androidx.annotation.StringRes
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.aistudio.snoredetector.afkwd.R
import com.aistudio.snoredetector.afkwd.data.RoomCurve
import com.aistudio.snoredetector.afkwd.data.RoomNoise

@get:StringRes
private val RoomNoise.text: Int
    get() = when (this) {
        RoomNoise.QUIET -> R.string.room_quiet
        RoomNoise.SOME -> R.string.room_some_noise
        RoomNoise.LOUD -> R.string.room_loud
    }

/**
 * How loud the room was in a night, and when it was too loud to hear every snore. Without that, a loud night
 * would look like a quiet one.
 *
 * @param room null while the night is being read. Its line has its place already, so that nothing moves later
 * @param isShort only says it if that is a reason to doubt the result
 */
@Composable
fun RoomText(room: RoomCurve?, isShort: Boolean = false) {
    if (room == null && !isShort) SettingText("")
    val usual = room?.usual ?: return
    if (!isShort) SettingText(stringResource(R.string.night_room, usual, stringResource(RoomNoise.of(usual.toFloat()).text)), Modifier.testTag("night_room"))
    val loud = room.loud ?: return
    val time = rememberTimeFormat(Long.MAX_VALUE)
    Text(
        (if (loud.isOneStretch) stringResource(R.string.room_loud_from, time(loud.startMillis), time(loud.endMillis), loud.loudest)
        else stringResource(R.string.room_loud_for, formatDuration(loud.minutes * 60.0), loud.loudest)).withWholeNumbers(),
        fontSize = 13.sp, lineHeight = 18.sp, fontWeight = FontWeight.SemiBold, color = MaterialTheme.colorScheme.onSurface, modifier = Modifier.testTag("loud_room")
    )
}

/** What decibels mean, for the guide. Every bar is twice as long as the one before, because it sounds twice as loud. */
@Composable
fun DecibelPicture() {
    val colors = MaterialTheme.colorScheme
    Column(Modifier.padding(top = 8.dp).testTag("decibel_picture"), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        SettingTitle(stringResource(R.string.picture_decibels))
        for ((index, text) in listOf(R.string.picture_30, R.string.picture_40, R.string.picture_50, R.string.picture_60).withIndex()) Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
            val level = stringResource(R.string.decibels, 30 + 10 * index)
            val meaning = stringResource(text)
            Text(
                buildAnnotatedString {
                    withStyle(SpanStyle(fontWeight = FontWeight.Bold)) { append("$level: ") }
                    append(meaning)
                },
                fontSize = 14.sp, lineHeight = 20.sp, color = colors.onSurface
            )
            Box(Modifier.fillMaxWidth(0.125f * (1 shl index)).height(8.dp).background(if (index == 0) colors.outline else colors.error, RoundedCornerShape(4.dp)))
        }
        SettingText(stringResource(R.string.picture_twice))
    }
}
