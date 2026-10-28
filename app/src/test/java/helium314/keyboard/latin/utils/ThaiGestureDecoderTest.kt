// SPDX-License-Identifier: GPL-3.0-only
package helium314.keyboard.latin.utils

import org.junit.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class ThaiGestureDecoderTest {
    private val d = ThaiGestureDecoder.KeyPosition(0f, 0f, 100f)
    private val y = ThaiGestureDecoder.KeyPosition(400f, 0f, 100f)
    private val layout = mapOf(
        0x0E14 to d, 0x0E42 to d, 0x0E22 to y, 0x0E0D to y,
        0x0E01 to ThaiGestureDecoder.KeyPosition(200f, 200f, 100f)
    )
    private fun word(text: String, frequency: Int = 100, offensive: Boolean = false) =
        ThaiGestureDecoder.Word(text, frequency, offensive)

    @Test fun thaiVowelsAndToneMarksCanStartGestureRecognition() {
        for (code in listOf(0x0E31, 0x0E34, 0x0E35, 0x0E38, 0x0E48, 0x0E49, 0x0E4C)) {
            assertTrue(!Character.isLetter(code))
            assertTrue(ThaiGestureDecoder.canStartGestureOn(code, "th"))
            assertTrue(!ThaiGestureDecoder.canStartGestureOn(code, "en"))
        }
        for (language in listOf("th", "en")) {
            assertTrue(ThaiGestureDecoder.canStartGestureOn('a'.code, language))
            assertTrue(ThaiGestureDecoder.canStartGestureOn(0x0E17, language))
            for (code in listOf(' '.code, '\''.code, '1'.code, '.'.code, -1, 0x0301, 0x0E3F))
                assertTrue(!ThaiGestureDecoder.canStartGestureOn(code, language))
        }
    }

    @Test fun thiMatchesConsonantVowelToneMarkPath() {
        val thi = "\u0E17\u0E35\u0E48"
        val keys = mapOf(
            0x0E17 to ThaiGestureDecoder.KeyPosition(100f, 300f, 100f),
            0x0E35 to ThaiGestureDecoder.KeyPosition(100f, 100f, 100f),
            0x0E48 to ThaiGestureDecoder.KeyPosition(100f, 200f, 100f)
        )
        val result = ThaiGestureDecoder().match(listOf(word(thi, 254)), keys,
            intArrayOf(100, 100, 100), intArrayOf(300, 100, 200), 3, true)
        assertEquals(thi, result.first().word.text)
    }

    @Test fun excludedWordsAreFilteredBeforeResultLimitAndCanReturnWithoutCacheRebuild() {
        val decoder = ThaiGestureDecoder()
        val words = (1..10).map { word("\u0E14".repeat(it) + "\u0E22", 255 - it) }
        val custom = word("\u0E42\u0E14\u0E22", 255)
        fun match(excluded: Set<String>) = decoder.match(words, layout,
            intArrayOf(0, 400), IntArray(2), 2, true, customWords = listOf(custom),
            excludedWords = excluded)
        val original = match(emptySet())
        val excluded = original.mapTo(mutableSetOf()) { it.word.text }
        val remaining = match(excluded)
        assertEquals(3, remaining.size)
        assertTrue(remaining.none { it.word.text in excluded })
        assertEquals(original, match(emptySet()))
        assertTrue(match((words + custom).mapTo(mutableSetOf()) { it.text }).isEmpty())
    }

    @Test fun shiftedAndUnshiftedCharactersShareOneVisit() {
        assertEquals(listOf(d, y), ThaiGestureDecoder.physicalPath("\u0E42\u0E14\u0E22", layout))
        assertEquals(listOf(d, y), ThaiGestureDecoder.physicalPath("\u0E14\u0E14\u0E22", layout))
        assertEquals(listOf(d, y), ThaiGestureDecoder.physicalPath("\u0E14\u0E0D\u0E22", layout))
    }

    @Test fun directSwipeFindsWordMissingFromNativeSuggestions() {
        val result = ThaiGestureDecoder().match(
            listOf(word("\u0E42\u0E14\u0E22", 220), word("\u0E14\u0E01\u0E22")),
            layout, intArrayOf(0, 100, 200, 300, 400), IntArray(5), 5, true
        )
        assertEquals("\u0E42\u0E14\u0E22", result.first().word.text)
        assertEquals(0f, result.first().cost, 0.00001f)
    }

    @Test fun fullEndpointIsUsedBeyondTwelveTransitions() {
        val x = IntArray(100) { it * 400 / 99 }
        val result = ThaiGestureDecoder().match(
            listOf(word("\u0E42\u0E14\u0E22")), layout, x, IntArray(100), 100, true
        )
        assertEquals("\u0E42\u0E14\u0E22", result.single().word.text)
        x[99] = 1000
        assertTrue(ThaiGestureDecoder().match(
            listOf(word("\u0E42\u0E14\u0E22")), layout, x, IntArray(100), 100, true
        ).isEmpty())
    }

    @Test fun frequencyDisambiguatesIdenticalShapes() {
        val result = ThaiGestureDecoder().match(
            listOf(word("\u0E14\u0E22", 50), word("\u0E42\u0E14\u0E22", 220)),
            layout, intArrayOf(0, 400), intArrayOf(0, 0), 2, true
        )
        assertEquals("\u0E42\u0E14\u0E22", result.first().word.text)
    }

    @Test fun frequencyOverridesAndBoostsApplyWithoutRebuildingCachedTemplates() {
        val decoder = ThaiGestureDecoder()
        val first = "\u0E14\u0E22"
        val second = "\u0E42\u0E14\u0E22"
        val words = listOf(word(first, 200), word(second, 100))
        fun match(priorities: Map<String, ThaiGestureWordPriorities.Priority> = emptyMap()) =
            decoder.match(words, layout, intArrayOf(0, 400), IntArray(2), 2, true, priorities)
        assertEquals(first, match().first().word.text)
        assertEquals(second, match(mapOf(
            second to ThaiGestureWordPriorities.Priority(255, 0f)
        )).first().word.text)
        assertEquals(second, match(mapOf(
            second to ThaiGestureWordPriorities.Priority(null, 0.1f)
        )).first().word.text)
        assertEquals(second, match(mapOf(
            first to ThaiGestureWordPriorities.Priority(null, -0.1f)
        )).first().word.text)
        assertEquals(first, match().first().word.text)
        assertEquals(200, words.first().frequency)
    }

    @Test fun boostsCannotBypassPathOrOffensiveFilters() {
        val text = "\u0E42\u0E14\u0E22"
        val priorities = mapOf(text to ThaiGestureWordPriorities.Priority(255, 0.8f))
        val decoder = ThaiGestureDecoder()
        assertTrue(decoder.match(
            listOf(word(text)), layout, intArrayOf(0, 400), intArrayOf(800, 800),
            2, false, priorities
        ).isEmpty())
        assertTrue(decoder.match(
            listOf(word(text, offensive = true)), layout, intArrayOf(0, 400), IntArray(2),
            2, true, priorities
        ).isEmpty())
    }

    @Test fun overridesAreAppliedBeforeEightCandidateLimit() {
        val texts = (1..9).map { "\u0E14".repeat(it) + "\u0E22" }
        val target = texts.last()
        val matches = ThaiGestureDecoder().match(
            texts.map { word(it, 0) }, layout, intArrayOf(0, 400), IntArray(2),
            2, false, mapOf(target to ThaiGestureWordPriorities.Priority(255, 0f))
        )
        assertEquals(8, matches.size)
        assertEquals(target, matches.first().word.text)
    }

    @Test fun unsupportedWordsOffensiveWordsAndDistantPathsAreNotPromoted() {
        val words = listOf(word("english"), word("\u0E42\u0E14\u0E22", offensive = true))
        assertTrue(ThaiGestureDecoder().match(
            words, layout, intArrayOf(0, 400), intArrayOf(0, 0), 2, true
        ).isEmpty())
        assertEquals(1, ThaiGestureDecoder().match(
            words, layout, intArrayOf(0, 400), intArrayOf(0, 0), 2, false
        ).size)
        assertTrue(ThaiGestureDecoder().match(
            words, layout, intArrayOf(0, 400), intArrayOf(800, 800), 2, false
        ).isEmpty())
    }

    @Test fun layoutChangeInvalidatesTemplates() {
        val decoder = ThaiGestureDecoder()
        val words = listOf(word("\u0E42\u0E14\u0E22"))
        decoder.match(words, layout, intArrayOf(0, 400), intArrayOf(0, 0), 2, true)
        val moved = layout.mapValues { (_, point) -> point.copy(y = 500f) }
        assertTrue(decoder.match(words, moved, intArrayOf(0, 400), intArrayOf(0, 0), 2, true).isEmpty())
        assertEquals(1, decoder.match(words, moved, intArrayOf(0, 400), intArrayOf(500, 500), 2, true).size)
    }

    @Test fun wordCanStayEntirelyOnOnePhysicalKey() {
        val result = ThaiGestureDecoder().match(
            listOf(word("\u0E14\u0E14")), layout, intArrayOf(0, 0, 0), intArrayOf(0, 0, 0), 3, true
        )
        assertEquals("\u0E14\u0E14", result.single().word.text)
    }

    @Test fun missingMarkUsesDictionaryWordWithoutChangingItsSpelling() {
        val markedLayout = layout + (0x0E47 to ThaiGestureDecoder.KeyPosition(200f, 250f, 100f))
        val text = "\u0E14\u0E47\u0E22"
        val result = ThaiGestureDecoder().match(
            listOf(word(text)), markedLayout, intArrayOf(0, 400), intArrayOf(0, 0), 2, true
        )
        assertEquals(text, result.single().word.text)
        assertEquals(0.25f, result.single().cost, 0.00001f)
    }

    @Test fun customChangesPreserveMainTemplatesAndRemoveStaleCustomCandidates() {
        val decoder = ThaiGestureDecoder()
        val main = listOf(word("\u0E14\u0E22", 100))
        val custom = listOf(word("\u0E14\u0E14\u0E22", 220))
        fun match(customWords: List<ThaiGestureDecoder.Word>) = decoder.match(
            main, layout, intArrayOf(0, 400), IntArray(2), 2, true, customWords = customWords)
        assertEquals(main.single().text, match(emptyList()).first().word.text)
        val field = ThaiGestureDecoder::class.java.getDeclaredField("templates").apply { isAccessible = true }
        val cached = field.get(decoder)
        assertEquals(custom.single().text, match(custom).first().word.text)
        kotlin.test.assertSame(cached, field.get(decoder))
        assertEquals(main.single().text, match(emptyList()).single().word.text)
        kotlin.test.assertSame(cached, field.get(decoder))
        val moved = layout.mapValues { (_, point) -> point.copy(y = 500f) }
        assertTrue(decoder.match(main, moved, intArrayOf(0, 400), IntArray(2), 2,
            true, customWords = custom).isEmpty())
        assertEquals(2, decoder.match(main, moved, intArrayOf(0, 400), intArrayOf(500, 500), 2,
            true, customWords = custom).size)
    }

    @Test fun customWordsCannotBypassMainOffensiveClassificationOrPathFiltering() {
        val text = "\u0E14\u0E22"
        val decoder = ThaiGestureDecoder()
        val custom = listOf(word(text, 255))
        assertTrue(decoder.match(listOf(word(text, 100, true)), layout,
            intArrayOf(0, 400), IntArray(2), 2, true, customWords = custom).isEmpty())
        assertTrue(decoder.match(emptyList(), layout,
            intArrayOf(0, 400), intArrayOf(800, 800), 2, false, customWords = custom).isEmpty())
        assertTrue(decoder.match(emptyList(), layout,
            intArrayOf(0, 400), IntArray(2), 2, false, customWords = listOf(word("unsupported"))).isEmpty())
    }
}
