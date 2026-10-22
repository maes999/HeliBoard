// SPDX-License-Identifier: GPL-3.0-only
package helium314.keyboard.latin.utils

import org.junit.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

class ThaiGestureWordPrioritiesTest {
    @Test fun parsesFrequencyBoostAndDictionaryDefault() {
        val result = ThaiGestureWordPriorities.parse(
            "\n\u0E08\u0E39\u0E1A 240 0.05\n\u0E08\u0E38\u0E1A\t-\t-0.1\n"
        )
        assertEquals(ThaiGestureWordPriorities.Priority(240, 0.05f), result["\u0E08\u0E39\u0E1A"])
        assertEquals(ThaiGestureWordPriorities.Priority(null, -0.1f), result["\u0E08\u0E38\u0E1A"])
        assertTrue(ThaiGestureWordPriorities.parse(" \n").isEmpty())
    }

    @Test fun rejectsInvalidRowsAndReportsLine() {
        val word = "\u0E08\u0E39\u0E1A"
        val invalid = listOf(
            "$word 256 0", "$word -1 0", "$word 1 NaN", "$word 1 Infinity",
            "$word 1 0.81", "$word 1 -0.81", "$word 1", "$word 1 0 extra",
            "english 100 0", "$word nope 0", "$word - nope", "$word - 0\n$word 100 0"
        )
        invalid.forEach {
            assertFailsWith<IllegalArgumentException>(it) { ThaiGestureWordPriorities.parse(it) }
        }
        assertEquals("2", assertFailsWith<IllegalArgumentException> {
            ThaiGestureWordPriorities.parse("\n$word 999 0")
        }.message)
    }

}
