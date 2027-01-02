package com.aistudio.snoredetector.afkwd.ui

import androidx.annotation.StringRes
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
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

/** @param text paragraphs. A line that starts with "- " becomes a bullet, and "Word: " at the start of one is set in bold. */
class GuideSection(@param:StringRes val title: Int, @param:StringRes val text: Int, val picture: (@Composable () -> Unit)? = null)

/** @param topic the title of what to show first. Otherwise it begins with the first steps, which are what most people come for */
@Composable
fun GuideTab(topic: Int? = null) {
    // The first item is the introduction
    val list = rememberLazyListState(initialFirstVisibleItemIndex = GUIDE.indexOfFirst { it.title == topic } + 1)
    LazyColumn(
        state = list,
        modifier = Modifier
            .fillMaxSize()
            .testTag("guide_tab"),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        item(key = "intro") {
            Column(verticalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.padding(bottom = 6.dp)) {
                Text(stringResource(R.string.guide_title), fontSize = 22.sp, color = MaterialTheme.colorScheme.onBackground)
                SettingText(stringResource(R.string.guide_intro))
            }
        }
        itemsIndexed(GUIDE, key = { index, _ -> index }) { index, section ->
            var isExpanded by rememberSaveable(index) { mutableStateOf(if (topic == null) index == 0 else section.title == topic) }
            ExpandableCard(
                isExpanded = isExpanded,
                onToggle = { isExpanded = !isExpanded },
                testTag = "guide_section_$index",
                details = {
                    GuideText(stringResource(section.text))
                    section.picture?.invoke()
                }
            ) { SettingTitle(stringResource(section.title)) }
        }
    }
}

@Composable
private fun GuideText(text: String) {
    for (line in text.lines().map { it.trim() }.filter { it.isNotEmpty() }) {
        val isBullet = line.startsWith("- ")
        val content = line.removePrefix("- ")
        val term = content.substringBefore(": ", "").takeIf { isBullet && it.length in 1..40 }
        val styled = buildAnnotatedString {
            if (term != null) withStyle(SpanStyle(fontWeight = FontWeight.Bold)) { append("$term: ") }
            append(if (term != null) content.substringAfter(": ") else content)
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            if (isBullet) Text("•", fontSize = 14.sp, color = MaterialTheme.colorScheme.primary)
            Text(styled, fontSize = 14.sp, lineHeight = 20.sp, color = MaterialTheme.colorScheme.onSurface)
        }
    }
}

/** In the order in which people need it: the first evening, the first morning, what is behind it, better settings, and the rest. */
val GUIDE = listOf(
    GuideSection(R.string.guide_first_steps, R.string.guide_first_steps_text),
    GuideSection(R.string.guide_results, R.string.guide_results_text),
    GuideSection(R.string.guide_recognition, R.string.guide_recognition_text) { EpisodePicture() },
    GuideSection(R.string.guide_listeners, R.string.guide_listeners_text),
    GuideSection(R.string.guide_recordings, R.string.guide_recordings_text),
    GuideSection(R.string.guide_tuning, R.string.guide_tuning_text),
    GuideSection(R.string.guide_decibels, R.string.guide_decibels_text) { DecibelPicture() },
    GuideSection(R.string.guide_headsets, R.string.guide_headsets_text),
    GuideSection(R.string.guide_advice, R.string.guide_advice_text),
    GuideSection(R.string.guide_doctor, R.string.guide_doctor_text),
    GuideSection(R.string.guide_features, R.string.guide_features_text),
    GuideSection(R.string.guide_privacy, R.string.guide_privacy_text)
)
