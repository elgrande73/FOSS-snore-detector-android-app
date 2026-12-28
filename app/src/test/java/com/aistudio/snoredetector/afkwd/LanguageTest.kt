package com.aistudio.snoredetector.afkwd

import android.content.Context
import android.provider.Settings
import androidx.test.core.app.ApplicationProvider
import com.aistudio.snoredetector.afkwd.data.MonitoringSession
import com.aistudio.snoredetector.afkwd.data.SnoreScore
import com.aistudio.snoredetector.afkwd.data.SnoreSession
import com.aistudio.snoredetector.afkwd.data.formatSessionRange
import com.aistudio.snoredetector.afkwd.dsp.Criterion
import com.aistudio.snoredetector.afkwd.keyboard.KeyChord
import com.aistudio.snoredetector.afkwd.ui.format
import com.aistudio.snoredetector.afkwd.ui.scoreExplanation
import com.aistudio.snoredetector.afkwd.ui.titleWithLimit
import java.io.File
import java.util.TimeZone
import javax.xml.parsers.DocumentBuilderFactory
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.w3c.dom.Element

/** What the languages have in common, and what differs between them. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "en-rUS")
class LanguageTest {
    private val context: Context = ApplicationProvider.getApplicationContext()
    private val zone = TimeZone.getDefault()

    @Before
    fun inUtc() = TimeZone.setDefault(TimeZone.getTimeZone("UTC"))

    @After
    fun inTheOldZone() = TimeZone.setDefault(zone)

    /** The texts of a language by name. Those with several forms, such as plurals, have several. */
    private fun texts(folder: File): Map<String, List<String>> {
        val root = DocumentBuilderFactory.newInstance().newDocumentBuilder().parse(File(folder, "strings.xml")).documentElement
        return (0 until root.childNodes.length).mapNotNull { root.childNodes.item(it) as? Element }.associate { entry ->
            val items = entry.getElementsByTagName("item")
            entry.getAttribute("name") to if (items.length == 0) listOf(entry.textContent) else List(items.length) { items.item(it).textContent }
        }
    }

    @Test
    fun translationsKeepThePlacesThatTheAppFillsIn() {
        val resources = File("src/main/res")
        val english = texts(File(resources, "values"))
        val places = Regex("%\\d\\$[\\d.]*[a-z]")
        val translations = resources.listFiles()!!.filter { it.name.startsWith("values-") && File(it, "strings.xml").exists() }
        assertTrue(translations.isNotEmpty())
        for (folder in translations) {
            for ((name, translated) in texts(folder)) {
                val original = checkNotNull(english[name]) { "$name in ${folder.name} is not used" }
                val expected = original.flatMap { places.findAll(it) }.map { it.value }.toSet()
                assertEquals("$name in ${folder.name}", expected, translated.flatMap { places.findAll(it) }.map { it.value }.toSet())
                for (text in translated) {
                    // A lone percent sign would crash the app when the text is filled in
                    val rest = text.replace(places, "").replace("%%", "")
                    assertTrue("$name in ${folder.name}", expected.isEmpty() || '%' !in rest)
                }
            }
        }
    }

    // 2020-11-05 23:00 UTC, a Thursday. A night of this year would be shown without the year
    private val night = 1_604_617_200_000L
    private fun session(hours: Int) = SnoreSession(
        emptyList(), MonitoringSession(id = 1, startTime = night, endTime = night + hours * 3_600_000L, monitoredMinutes = hours * 60.0)
    )

    /** Android puts narrow or thin spaces around some parts, depending on its version. */
    private fun String.withPlainSpaces() = replace(Regex("[\\u2009\\u202f\\u00a0]"), " ")

    @Test
    fun anAmericanPhoneShowsAmericanTimesAndNumbers() {
        assertEquals("Thu, Nov 5, 2020, 11:00 PM – Fri, Nov 6, 2020, 6:00 AM", formatSessionRange(context, session(7)).withPlainSpaces())
        assertEquals("55%", Criterion.LIKENESS.format(context.resources, 55f))
        val text = scoreExplanation(context.resources, SnoreScore.calculate(480.0, 48.0, 20.0)!!)
        assertTrue(text, "10.0%, so 20.0 points" in text && "20 dB above the room, so 1.3 times" in text)
        assertTrue("times" !in scoreExplanation(context.resources, SnoreScore.calculate(480.0, 48.0, null)!!))
    }

    @Test
    @Config(sdk = [34], qualifiers = "de-rDE")
    fun aGermanPhoneShowsGermanTimesAndNumbers() {
        Settings.System.putString(context.contentResolver, Settings.System.TIME_12_24, "24")
        assertEquals("Do., 5. Nov. 2020, 23:00 – Fr., 6. Nov. 2020, 06:00", formatSessionRange(context, session(7)).withPlainSpaces())
        assertEquals("55\u00a0%", Criterion.LIKENESS.format(context.resources, 55f))
        assertEquals("Lautstärke: mindestens 7 dB lauter als der Raum", Criterion.LOUDNESS.titleWithLimit(context.resources, 7f))
        assertTrue("10,0\u00a0%, also 20,0 Punkte" in scoreExplanation(context.resources, SnoreScore.calculate(480.0, 48.0, 20.0)!!))
    }

    @Test
    fun shortcutsAreStoredTheSameInEveryLanguage() {
        val shortcut = KeyChord.parse("Ctrl+Shift+Space")!!
        assertEquals("Strg+Umschalt+Leertaste", shortcut.label("Strg", "Alt", "Umschalt", "Leertaste"))
        assertEquals("Ctrl+Shift+Space", shortcut.toString())
    }
}
