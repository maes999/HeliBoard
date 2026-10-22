// SPDX-License-Identifier: GPL-3.0-only
package helium314.keyboard.latin.database

import helium314.keyboard.latin.dictionary.Dictionary
import helium314.keyboard.latin.dictionary.DictionaryCollection
import helium314.keyboard.latin.dictionary.KoreanDictionary
import helium314.keyboard.latin.utils.ThaiGestureDecoder
import org.junit.Test
import org.mockito.Mockito
import java.text.Normalizer
import java.util.Locale
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class WordCatalogTest {
    @Test fun collectionEnumeratesNonThaiWordsWithoutPopulatingGestureSnapshot() {
        val dictionary = Mockito.mock(Dictionary::class.java)
        val words = listOf(ThaiGestureDecoder.Word("hello", 200, false))
        Mockito.`when`(dictionary.wordsForEditing).thenReturn(words)
        Mockito.`when`(dictionary.thaiGestureWords).thenReturn(emptyList())
        val collection = DictionaryCollection(Dictionary.TYPE_MAIN, Locale.US, listOf(dictionary), floatArrayOf(1f))
        assertTrue(collection.thaiGestureWords.isEmpty())
        assertEquals(words, collection.wordsForEditing)
    }

    @Test fun koreanEditorCatalogShowsComposedSyllables() {
        val dictionary = Mockito.mock(Dictionary::class.java)
        val word = "\uD55C\uAE00"
        Mockito.`when`(dictionary.wordsForEditing).thenReturn(listOf(
            ThaiGestureDecoder.Word(Normalizer.normalize(word, Normalizer.Form.NFD), 210, false)
        ))
        val result = KoreanDictionary(dictionary).wordsForEditing.single()
        assertEquals(word, result.text)
        assertEquals(210, result.frequency)
    }
}
