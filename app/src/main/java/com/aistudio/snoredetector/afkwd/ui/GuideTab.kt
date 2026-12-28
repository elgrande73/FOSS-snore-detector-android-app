package com.aistudio.snoredetector.afkwd.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.aistudio.snoredetector.afkwd.BuildConfig

/** @param text paragraphs. A line that starts with "- " becomes a bullet, and "Word: " at the start of one is set in bold. */
class GuideSection(val title: String, val text: String)

@Composable
fun GuideTab() {
    LazyColumn(
        modifier = Modifier
            .fillMaxSize()
            .testTag("guide_tab"),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        item(key = "intro") {
            Column(verticalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.padding(bottom = 6.dp)) {
                Text("How to use Snore Detector", fontSize = 22.sp, color = MaterialTheme.colorScheme.onBackground)
                SettingText("The app listens at night and tells you when, how long and how strongly you snored. Everything happens on this phone. It is not a medical device.")
            }
        }
        itemsIndexed(GUIDE, key = { index, _ -> index }) { index, section ->
            // The first steps are what most people come for
            var isExpanded by rememberSaveable(index) { mutableStateOf(index == 0) }
            ExpandableCard(
                isExpanded = isExpanded,
                onToggle = { isExpanded = !isExpanded },
                testTag = "guide_section_$index",
                details = { GuideText(section.text) }
            ) { SettingTitle(section.title) }
        }
    }
}

@Composable
private fun GuideText(text: String) {
    for (line in text.trimIndent().lines().filter { it.isNotBlank() }) {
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

val GUIDE = listOf(
    GuideSection(
        "First steps",
        """
        - Place: Put the phone near the head of your bed, about an arm's length away. Don't cover it and don't put it under the pillow.
        - Power: Connect it to the charger.
        - Test: In Settings, "Test your setup" tells you whether snores from your bed are recognized.
        - Evening: Tap START MONITORING. You can switch the screen off.
        - Morning: Tap STOP. The Dashboard shows how the night was, and in History you can listen to it.
        A single night says little. Leave the phone in the same place and compare several nights.
        """
    ),
    GuideSection(
        "How snoring is recognized",
        """
        A sound counts as a snore when it meets three criteria:
        - Loudness: It stands out from the room. The app follows how loud the room is, so a fan or a distant phone makes little difference.
        - Snore likeness: It is steady and about as long as a breath. Speech, humming, movement and breathing lose points here.
        - Repetition: Three similar sounds come in a row, each within ten seconds of the one before, as they do with every breath. With the third one, all three count.
        While monitoring, the Dashboard shows a bar for each criterion. When all three are full, the sound counts as a snore at once. Below, you see the sounds of the last two minutes.
        Under Settings, Snore detection, "Sensitive" finds more and "Strict" less. Each criterion also has its own slider. If other sounds are counted, raise Repetition first: each step lets about four times fewer through.
        """
    ),
    GuideSection(
        "Decibels",
        """
        The app shows loudness as the ear hears it, dB(A). A quiet bedroom has about 30 dB, whispering 40 dB and a conversation 60 dB. Ten more sound twice as loud.
        Phones are not equally sensitive. In quiet moments the app hears the faint hiss of the microphone itself, which is similar in all phones, and corrects its readings with it. They can still be off by about 5 dB, and by more until the room has been quiet once.
        Snore detection doesn't depend on this, because it compares sounds with your room.
        """
    ),
    GuideSection(
        "Reading the results",
        """
        - Episodes: Snores without a pause of a minute are one entry in History. It shows the time spent snoring, without longer pauses. Its recording is taken around the loudest snore.
        - Intensity: Light, moderate, strong or very strong. It depends on how far the snoring rises above the room, how long it goes on and how it compares with your other snoring of recent nights. So it still fits if the phone lies somewhere else.
        - Timeline: Every session in History has one. Each dot is a sound with its value for a criterion, and the dashed line is what your settings ask for. Snores are red.
        - Snore score: Sums up each night from 0 (none) to 100 (heavy). It depends on how much of the night you snored and how loud. Stats shows the calculation.
        - Tags: Add notes such as "Alcohol" to a night in Stats. The app compares nights with and without them. A difference is a hint, not proof.
        """
    ),
    GuideSection(
        "Too little or too much found?",
        """
        If snoring is missing:
        - Run "Test your setup" in Settings. It says what is in the way.
        - Move the phone closer and uncover it.
        - Open the timeline of the night in History and try other settings there. You see at once what they would have found.
        - Switch on "Save near misses" in History. Mark which sounds were snores, and the app suggests settings.
        If other sounds are counted:
        - Listen to them in History to find out what they are.
        - Try stricter settings in the timeline of that night.
        The app can't tell people apart. A partner or a dog that snores counts too.
        """
    ),
    GuideSection(
        "Headsets, sleep masks and breathing masks",
        """
        - Headsets: Choose the microphone in Settings. The same detection settings fit, and music keeps playing.
        - Bluetooth: Many headsets are made for calls and remove everything that isn't speech, sometimes snoring too. Try yours with "Test your setup". The phone's own microphone usually hears more.
        - Breathing masks: The steady sound of a CPAP device becomes part of the room. Keep the phone out of the air stream of the mask.
        """
    ),
    GuideSection(
        "What can help against snoring",
        """
        What helps differs from person to person. There is evidence for these:
        - Sleeping position: Many people snore more on their back.
        - Alcohol: Drinking in the hours before bed can make snoring worse.
        - Weight: Losing weight can help if you are overweight.
        - Nose: A blocked nose can add to snoring. See a doctor if it lasts.
        - Exercise: Regular activity is part of the usual advice for sleep-related breathing problems.
        Not proven to help against snoring: fasting, special diets, drinking more water, no food before bed, natural materials, air purifiers and general throat exercises. They may still be good for you.
        Change one thing at a time, tag those nights and compare several of them. Less recorded snoring is an observation, not proof of a medical effect.
        """
    ),
    GuideSection(
        "When to see a doctor",
        """
        How loud you snore doesn't show whether it is harmful. Some quiet snorers have sleep apnea, and some loud ones don't. See a doctor if you snore and one of these applies:
        - Somebody has noticed pauses in your breathing
        - You wake up choking or gasping
        - You are very sleepy during the day, or often have headaches in the morning
        - You have high blood pressure
        - The snoring is severe or doesn't go away
        If you are sleepy during the day, take particular care when driving.
        """
    ),
    GuideSection(
        "What the app can't tell you",
        """
        It only hears sounds. It can't tell whether you have sleep apnea, whether your breathing stopped, how much oxygen is in your blood, which sleep stage you are in or how serious your snoring is. A night without entries doesn't rule out a problem.
        """
    ),
    GuideSection(
        "More features",
        """
        - Autoplay: Plays the recordings in History one after another.
        - One tap: Start with the shortcut on the app icon, or with a tile in Android's quick settings (Settings, During the night).
        - Schedule: Reminds you in the evening and stops by itself in the morning. Android doesn't let apps switch on the microphone by themselves, so starting needs your tap. Every session ends after 12 hours at the latest.
        - Alerts: A notification or your watch can tell you when you snore. This can wake you, so it is off by default.
        - Storage: The app keeps the 30 loudest recordings of each night, for as long as you choose in Settings.
        - Backup: Saves everything to a file, by hand or every week.
        - Whole nights: Records all sound of a night, for example to try something out later.
        - Keyboard: Ctrl+M starts and stops, Ctrl+1 to Ctrl+5 change the screen, and ? shows all shortcuts.
        - Automation: Apps such as Tasker can start and stop monitoring if you allow it.
        """
    ),
    GuideSection(
        "Privacy and license",
        """
        The app has no internet access, no account and no advertising. Recordings and history stay on this phone unless you share, export or back them up.
        Snore Detector ${BuildConfig.VERSION_NAME} is free and open source software under the Apache License 2.0. The source code is at github.com/elgrande73/FOSS-snore-detector-android-app.
        """
    )
)
