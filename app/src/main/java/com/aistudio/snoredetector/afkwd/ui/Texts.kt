package com.aistudio.snoredetector.afkwd.ui

import android.content.res.Resources
import androidx.annotation.PluralsRes
import androidx.compose.runtime.Composable
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import com.aistudio.snoredetector.afkwd.R
import com.aistudio.snoredetector.afkwd.audio.AudioInputDevice

/** The resources in the current language, for texts that are put together outside of composables. */
@Composable
@ReadOnlyComposable
fun currentResources(): Resources {
    LocalConfiguration.current // so that the caller follows a change of the language
    return LocalContext.current.resources
}

/** For example "1 episode" or "2 episodes". */
fun Resources.count(@PluralsRes text: Int, number: Int): String = getQuantityString(text, number, number)

/** Limits and reasons are sentences of their own, but go on in lower case after a colon. */
fun String.afterColon(): String = if (getOrNull(1)?.isUpperCase() == true) this else replaceFirstChar { it.lowercase() }

/** The phone's own microphone is stored under an English name, so that the choice survives a change of the language. */
@Composable
fun microphoneName(stored: String): String =
    if (stored.isBlank() || stored == AudioInputDevice.PHONE_MIC.name) stringResource(R.string.phone_microphone) else stored
