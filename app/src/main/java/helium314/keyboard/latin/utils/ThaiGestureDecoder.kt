// SPDX-License-Identifier: GPL-3.0-only
package helium314.keyboard.latin.utils

import helium314.keyboard.keyboard.Keyboard
import kotlin.math.hypot
import kotlin.math.max

/** Dictionary templates use physical positions, not one character per visited key. */
class ThaiGestureDecoder {
    data class KeyPosition(val x: Float, val y: Float, val width: Float)
    data class Word(val text: String, val frequency: Int, val offensive: Boolean)
    data class Match(val word: Word, val cost: Float) {
        fun rankingCost(priorities: Map<String, ThaiGestureWordPriorities.Priority>): Float {
            val priority = priorities[word.text]
            val frequency = priority?.frequency ?: word.frequency
            return cost - frequency.coerceIn(0, 255) / 255f * 0.12f - (priority?.boost ?: 0f)
        }
    }
    private data class Variant(val word: Word, val penalty: Float, val order: Long)
    private data class Shape(val samples: FloatArray, val variants: Array<Variant>)
    private data class Endpoints(val start: KeyPosition, val end: KeyPosition)
    private data class Bucket(val endpoints: Endpoints, val shapes: List<Shape>)
    private data class RankedMatch(val match: Match, val rank: Float, val order: Long)

    private var cachedWords: List<Word>? = null
    private var cachedLayout: Map<Int, KeyPosition> = emptyMap()
    private var templates: List<Bucket> = emptyList()
    private var cachedCustomWords: List<Word>? = null
    private var customTemplates: List<Bucket> = emptyList()
    private var mainWordTexts: Set<String> = emptySet()

    private fun buildTemplates(words: List<Word>, layout: Map<Int, KeyPosition>): List<Bucket> {
        val paths = LinkedHashMap<List<KeyPosition>, MutableList<Variant>>()
        var order = 0L
        fun add(word: Word, points: List<KeyPosition>, penalty: Float) {
            if (points.isNotEmpty())
                paths.getOrPut(points) { ArrayList() }.add(Variant(word, penalty, order++))
        }
        for (word in words) {
            val points = physicalPath(word.text, layout)
            if (points.isNotEmpty()) {
                add(word, points, 0f)
                // An omitted combining mark is possible, but less likely than an explicit visit.
                word.text.forEachIndexed { index, character ->
                    if (character.code == 0x0E31 || character.code in 0x0E34..0x0E39
                        || character.code in 0x0E47..0x0E4B) {
                        val shortened = physicalPath(word.text.removeRange(index, index + 1), layout)
                        add(word, shortened, 0.25f)
                    }
                }
            }
        }
        val buckets = LinkedHashMap<Endpoints, MutableList<Shape>>()
        val iterator = paths.entries.iterator()
        while (iterator.hasNext()) {
            val (points, variants) = iterator.next()
            iterator.remove()
            buckets.getOrPut(Endpoints(points.first(), points.last())) { ArrayList() }
                .add(Shape(resample(points), variants.toTypedArray()))
        }
        return buckets.map { (endpoints, shapes) -> Bucket(endpoints, shapes) }
    }

    @Synchronized
    fun match(
        words: List<Word>, layout: Map<Int, KeyPosition>,
        x: IntArray, y: IntArray, count: Int, blockOffensive: Boolean,
        priorities: Map<String, ThaiGestureWordPriorities.Priority> = emptyMap(),
        customWords: List<Word> = emptyList(),
        excludedWords: Set<String> = emptySet(),
        maxCost: Float = 0.8f,
        maxEndpointDistance: Float = 0.9f
    ): List<Match> {
        if (count < 2 || layout.isEmpty()) return emptyList()
        val layoutChanged = cachedLayout != layout
        // Reloading a language creates a new list even when the dictionary is unchanged.
        val wordsChanged = cachedWords !== words && (cachedWords?.size != words.size || cachedWords != words)
        val rebuildMain = wordsChanged || layoutChanged
        val rebuildCustom = (cachedCustomWords !== customWords && cachedCustomWords != customWords) || rebuildMain
        // Drop obsolete caches before allocating replacements, including the custom cache
        // when a main rebuild invalidates it.
        if (rebuildCustom) {
            customTemplates = emptyList()
            cachedCustomWords = null
        }
        if (rebuildMain) {
            templates = emptyList()
            cachedWords = null
            if (wordsChanged) mainWordTexts = emptySet()
            templates = buildTemplates(words, layout)
            if (wordsChanged) mainWordTexts = words.mapTo(HashSet()) { it.text }
        }
        if (rebuildCustom) {
            customTemplates = buildTemplates(customWords.filterNot { it.text in mainWordTexts }, layout)
        }
        cachedWords = words
        cachedCustomWords = customWords
        cachedLayout = layout
        val width = layout.values.map { it.width }.average().toFloat()
        val path = (0 until count).map { KeyPosition(x[it].toFloat(), y[it].toFloat(), width) }
        val samples = resample(path)
        val matches = ArrayList<RankedMatch>()
        fun score(buckets: List<Bucket>, custom: Boolean) {
            for (bucket in buckets) {
                val startDistance = distance(path.first(), bucket.endpoints.start) / width
                val endDistance = distance(path.last(), bucket.endpoints.end) / width
                if (startDistance > maxEndpointDistance || endDistance > maxEndpointDistance) continue
                for (shape in bucket.shapes) {
                    var cost = 0f
                    for (i in 0 until SAMPLE_COUNT) {
                        val dx = (samples[2 * i] - shape.samples[2 * i]) / width
                        val dy = (samples[2 * i + 1] - shape.samples[2 * i + 1]) / width
                        cost += dx * dx + dy * dy
                    }
                    cost = cost / SAMPLE_COUNT + (startDistance * startDistance + endDistance * endDistance) / 2
                    // Poor fits must not displace the existing decoder.
                    if (cost <= maxCost) {
                        for (variant in shape.variants) {
                            if (variant.word.text in excludedWords) continue
                            if (blockOffensive && variant.word.offensive) continue
                            val match = Match(variant.word, cost + variant.penalty)
                            matches.add(RankedMatch(match, match.rankingCost(priorities),
                                if (custom) (1L shl 32) + variant.order else variant.order))
                        }
                    }
                }
            }
        }
        score(templates, false)
        score(customTemplates, true)
        return matches.sortedWith(compareBy<RankedMatch> { it.rank }
            .thenBy { it.match.word.text }.thenBy { it.order })
            .distinctBy { it.match.word.text }.take(8).map { it.match }
    }

    companion object {
        private const val SAMPLE_COUNT = 32

        @JvmStatic
        fun canStartGestureOn(code: Int, language: String): Boolean =
            Character.isLetter(code) || (language == "th" && code in 0x0E01..0x0E4E
                && Character.getType(code) == Character.NON_SPACING_MARK.toInt())

        // latin = true keeps Latin letters instead of Thai characters (used for English gestures).
        @JvmStatic
        @JvmOverloads
        fun layout(base: Keyboard, shifted: Keyboard, latin: Boolean = false): Map<Int, KeyPosition> {
            val result = HashMap<Int, KeyPosition>()
            for (keyboard in listOf(base, shifted)) {
                for (key in keyboard.sortedKeys) {
                    val isWanted = if (latin) key.code in 'a'.code..'z'.code || key.code in 'A'.code..'Z'.code
                        else key.code in 0x0E01..0x0E4E
                    if (!isWanted) continue
                    result[key.code] = KeyPosition(
                        key.x + key.width / 2f, key.y + key.height / 2f,
                        max(1, key.width).toFloat()
                    )
                }
            }
            return result.toMap()
        }

        fun physicalPath(word: String, layout: Map<Int, KeyPosition>): List<KeyPosition> {
            val result = ArrayList<KeyPosition>()
            for (character in word) {
                val point = layout[character.code] ?: return emptyList()
                if (result.lastOrNull() != point) result.add(point)
            }
            return result
        }

        private fun distance(a: KeyPosition, b: KeyPosition) = hypot(a.x - b.x, a.y - b.y)

        private fun resample(points: List<KeyPosition>): FloatArray {
            if (points.size == 1) return FloatArray(SAMPLE_COUNT * 2) {
                if (it % 2 == 0) points[0].x else points[0].y
            }
            val lengths = FloatArray(points.size)
            for (i in 1 until points.size) lengths[i] = lengths[i - 1] + distance(points[i - 1], points[i])
            val result = FloatArray(SAMPLE_COUNT * 2)
            var segment = 1
            for (i in 0 until SAMPLE_COUNT) {
                val target = lengths.last() * i / (SAMPLE_COUNT - 1)
                while (segment < points.lastIndex && lengths[segment] < target) segment++
                val a = points[segment - 1]
                val b = points[segment]
                val length = lengths[segment] - lengths[segment - 1]
                val fraction = if (length == 0f) 0f else (target - lengths[segment - 1]) / length
                result[2 * i] = a.x + (b.x - a.x) * fraction
                result[2 * i + 1] = a.y + (b.y - a.y) * fraction
            }
            return result
        }
    }
}
