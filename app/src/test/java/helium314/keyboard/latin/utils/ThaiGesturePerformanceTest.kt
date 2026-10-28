// SPDX-License-Identifier: GPL-3.0-only
package helium314.keyboard.latin.utils

import org.junit.Test
import kotlin.math.hypot
import kotlin.random.Random
import kotlin.test.assertEquals
import kotlin.test.assertSame
import kotlin.test.assertNotSame
import kotlin.test.assertTrue

class ThaiGesturePerformanceTest {
    private val random = Random(421)
    private val layout = (0x0E01..0x0E4E).associateWith {
        val key = (it - 0x0E01) % 36
        ThaiGestureDecoder.KeyPosition(key % 12 * 100f, key / 12 * 100f, 100f)
    }
    private fun vocabulary(count: Int) = List(count) {
        ThaiGestureDecoder.Word(buildString {
            repeat(random.nextInt(2, 10)) { append(random.nextInt(0x0E01, 0x0E4F).toChar()) }
        }, random.nextInt(256), it % 19 == 0)
    }

    @Test fun optimizedResultsExactlyMatchExhaustiveScoring() {
        val words = vocabulary(600)
        val custom = vocabulary(50) + words.first().copy(frequency = 255, offensive = false)
        val priorities = (words + custom).filterIndexed { index, _ -> index % 7 == 0 }
            .associate { it.text to ThaiGestureWordPriorities.Priority(
                if (random.nextBoolean()) null else random.nextInt(256), random.nextInt(-80, 81) / 100f) }
        val decoder = ThaiGestureDecoder()
        repeat(100) { iteration ->
            val activeLayout = if (iteration < 50) layout else layout.mapValues { (_, key) -> key.copy(y = key.y + 75) }
            val activeCustom = if (iteration % 3 == 0) emptyList() else custom
            val target = (words + custom)[random.nextInt(words.size + custom.size)]
            val path = ThaiGestureDecoder.physicalPath(target.text, activeLayout)
            val x = path.map { it.x.toInt() + random.nextInt(-90, 91) }.toIntArray()
            val y = path.map { it.y.toInt() + random.nextInt(-90, 91) }.toIntArray()
            val blocked = iteration % 2 == 0
            val reference = Exhaustive(words, activeCustom, activeLayout)
            assertEquals(reference.match(x, y, blocked, priorities),
                decoder.match(words, activeLayout, x, y, x.size, blocked, priorities, activeCustom),
                "ranking/cost mismatch on case $iteration")
        }
    }

    @Test fun endpointBoundaryStationaryAndOmittedMarkResultsAreUnchanged() {
        val words = listOf(
            ThaiGestureDecoder.Word("\u0E01\u0E01", 255, false),
            ThaiGestureDecoder.Word("\u0E01\u0E47\u0E02", 200, false),
            ThaiGestureDecoder.Word("\u0E01\u0E02", 100, false),
            ThaiGestureDecoder.Word("\u0E01\u0E02", 200, false)
        )
        val decoder = ThaiGestureDecoder()
        val reference = Exhaustive(words, emptyList(), layout)
        for (delta in listOf(-91, -90, -89, 0, 89, 90, 91)) {
            val x = intArrayOf(delta, 100 + delta)
            val y = intArrayOf(0, 0)
            assertEquals(reference.match(x, y), decoder.match(words, layout, x, y, 2, true))
        }
        assertEquals(reference.match(IntArray(3), IntArray(3)),
            decoder.match(words, layout, IntArray(3), IntArray(3), 3, true))
    }

    @Test fun benchmarkAtFullVocabularySize() {
        val words = vocabulary(87_329)
        val start = System.nanoTime()
        val reference = Exhaustive(words, emptyList(), layout)
        val referenceCold = System.nanoTime() - start
        val decoder = ThaiGestureDecoder()
        val x = intArrayOf(0, 250, 500, 800, 1100)
        val y = intArrayOf(0, 120, 200, 100, 0)
        val coldStart = System.nanoTime()
        val actual = decoder.match(words, layout, x, y, x.size, true)
        val optimizedCold = System.nanoTime() - coldStart
        assertEquals(reference.match(x, y), actual)
        repeat(5) {
            reference.match(x, y)
            decoder.match(words, layout, x, y, x.size, true)
        }
        val referenceTimes = ArrayList<Long>()
        val optimizedTimes = ArrayList<Long>()
        repeat(15) {
            var time = System.nanoTime()
            val expected = reference.match(x, y)
            referenceTimes.add(System.nanoTime() - time)
            time = System.nanoTime()
            assertEquals(expected, decoder.match(words, layout, x, y, x.size, true))
            optimizedTimes.add(System.nanoTime() - time)
        }
        val baseline = referenceTimes.sorted()[7] / 1_000_000.0
        val optimized = optimizedTimes.sorted()[7] / 1_000_000.0
        println("87,329-word matcher: exhaustive medianMs=$baseline, optimized medianMs=$optimized, " +
            "speedup=${baseline / optimized}, exhaustiveBuildMs=${referenceCold / 1_000_000}, " +
            "optimizedColdMatchMs=${optimizedCold / 1_000_000}")
        assertTrue(actual.size <= 8)
    }

    @Test fun sharedPhysicalShapesStoreOneSampleArrayAndRetainAllSpellings() {
        val words = (1..1000).map {
            ThaiGestureDecoder.Word("\u0E01".repeat(it), it % 256, false)
        }
        val decoder = ThaiGestureDecoder()
        val expected = Exhaustive(words, emptyList(), layout).match(IntArray(2), IntArray(2))
        assertEquals(expected, decoder.match(words, layout, IntArray(2), IntArray(2), 2, true))
        val field = ThaiGestureDecoder::class.java.getDeclaredField("templates").apply { isAccessible = true }
        val buckets = field.get(decoder) as List<*>
        assertEquals(1, buckets.size)
        val bucket = requireNotNull(buckets.single())
        val shapesField = bucket.javaClass.getDeclaredField("shapes").apply { isAccessible = true }
        assertEquals(1, (shapesField.get(bucket) as List<*>).size)
    }

    @Test fun rebuildReleasesBothObsoleteCachesBeforeReadingReplacementWords() {
        val decoder = ThaiGestureDecoder()
        val words = vocabulary(100)
        val custom = vocabulary(10)
        val x = intArrayOf(0, 100)
        val y = intArrayOf(0, 0)
        decoder.match(words, layout, x, y, 2, true, customWords = custom)
        fun cached(name: String) = ThaiGestureDecoder::class.java.getDeclaredField(name)
            .apply { isAccessible = true }.get(decoder)
        assertTrue((cached("templates") as List<*>).isNotEmpty())
        assertTrue((cached("customTemplates") as List<*>).isNotEmpty())
        val replacement = object : AbstractList<ThaiGestureDecoder.Word>() {
            private var checked = false
            override val size = words.size + 1
            override fun get(index: Int): ThaiGestureDecoder.Word {
                if (!checked) {
                    assertTrue((cached("templates") as List<*>).isEmpty())
                    assertTrue((cached("customTemplates") as List<*>).isEmpty())
                    assertEquals(null, cached("cachedWords"))
                    assertEquals(null, cached("cachedCustomWords"))
                    checked = true
                }
                return words[index % words.size]
            }
        }
        val expected = Exhaustive(words + words.first(), custom, layout).match(x, y)
        assertEquals(expected, decoder.match(replacement, layout, x, y, 2, true, customWords = custom))
    }

    @Test fun reloadedEquivalentWordsReuseBothCachesAndChangedContentInvalidatesThem() {
        val decoder = ThaiGestureDecoder()
        val words = vocabulary(100)
        val custom = vocabulary(10)
        val x = intArrayOf(0, 100)
        val y = IntArray(2)
        fun cached(name: String) = ThaiGestureDecoder::class.java.getDeclaredField(name)
            .apply { isAccessible = true }.get(decoder)
        val expected = decoder.match(words, layout, x, y, 2, true, customWords = custom)
        val mainTemplates = cached("templates")
        val customTemplates = cached("customTemplates")
        val reloaded = words.map { it.copy() }
        val reloadedCustom = custom.map { it.copy() }
        assertEquals(expected, decoder.match(reloaded, layout.toMap(), x, y, 2, true,
            customWords = reloadedCustom))
        assertSame(mainTemplates, cached("templates"))
        assertSame(customTemplates, cached("customTemplates"))
        assertSame(reloaded, cached("cachedWords"))
        assertSame(reloadedCustom, cached("cachedCustomWords"))

        val replacements = listOf(
            reloaded.mapIndexed { index, word -> if (index == 0) word.copy(frequency = (word.frequency + 1) % 256) else word },
            reloaded.mapIndexed { index, word -> if (index == 0) word.copy(offensive = !word.offensive) else word },
            reloaded.drop(1),
            reloaded.reversed()
        )
        for (replacement in replacements) {
            val previous = cached("templates")
            assertEquals(Exhaustive(replacement, custom, layout).match(x, y),
                decoder.match(replacement, layout, x, y, 2, true, customWords = custom))
            assertNotSame(previous, cached("templates"))
        }
        val previous = cached("templates")
        val shiftedLayout = layout.mapValues { (_, key) -> key.copy(y = key.y + 75) }
        decoder.match(reloaded, shiftedLayout, x, y, 2, true, customWords = custom)
        assertNotSame(previous, cached("templates"))
    }

    @Test fun equivalentLayoutsAndPersonalEditsReuseMainTemplates() {
        val decoder = ThaiGestureDecoder()
        val words = vocabulary(100)
        val x = intArrayOf(0, 100)
        val y = intArrayOf(0, 0)
        decoder.match(words, layout, x, y, 2, true)
        val field = ThaiGestureDecoder::class.java.getDeclaredField("templates").apply { isAccessible = true }
        val original = field.get(decoder)
        val custom = vocabulary(10)
        val priorities = mapOf(words.first().text to ThaiGestureWordPriorities.Priority(255, 0.1f))
        val expected = Exhaustive(words, custom, layout).match(x, y, true, priorities)
        assertEquals(expected, decoder.match(words, layout.toMap(), x, y, 2, true, priorities, custom))
        assertSame(original, field.get(decoder))
        decoder.match(words, layout, x, y, 2, true, priorities, custom, setOf(words.first().text))
        assertSame(original, field.get(decoder))
    }

    @Test fun repeatedFullVocabularyRebuildsStayWithinHeapBudget() {
        val words = vocabulary(87_329)
        val decoder = ThaiGestureDecoder()
        val x = intArrayOf(0, 250, 500, 800, 1100)
        val y = intArrayOf(0, 120, 200, 100, 0)
        var expected: List<ThaiGestureDecoder.Match>? = null
        repeat(6) { iteration ->
            val offset = iteration * 25
            val activeLayout = layout.mapValues { (_, key) -> key.copy(y = key.y + offset) }
            val result = decoder.match(words, activeLayout, x, y.map { it + offset }.toIntArray(),
                x.size, true)
            val previous = expected
            if (previous == null) expected = result else {
                assertEquals(previous.map { it.word }, result.map { it.word })
                previous.zip(result).forEach { (a, b) -> assertEquals(a.cost, b.cost, 0.000001f) }
            }
        }
        val heap = java.lang.management.ManagementFactory.getMemoryMXBean().heapMemoryUsage
        println("Full-vocabulary six-layout rebuilds: usedMiB=${heap.used / 1048576}, " +
            "maxMiB=${heap.max / 1048576}")
    }

    /** Frozen Stage 2 exhaustive algorithm: an independent ranking/cost oracle. */
    private class Exhaustive(
        words: List<ThaiGestureDecoder.Word>, custom: List<ThaiGestureDecoder.Word>,
        layout: Map<Int, ThaiGestureDecoder.KeyPosition>
    ) {
        private data class Template(
            val word: ThaiGestureDecoder.Word, val path: List<ThaiGestureDecoder.KeyPosition>,
            val samples: FloatArray, val penalty: Float
        )
        private val width = layout.values.map { it.width }.average().toFloat()
        private val templates = buildList {
            val mainTexts = words.mapTo(HashSet()) { it.text }
            for (word in words + custom.filterNot { it.text in mainTexts }) {
                val path = ThaiGestureDecoder.physicalPath(word.text, layout)
                if (path.isEmpty()) continue
                add(Template(word, path, resample(path), 0f))
                word.text.forEachIndexed { i, char ->
                    if (char.code == 0x0E31 || char.code in 0x0E34..0x0E39 || char.code in 0x0E47..0x0E4B) {
                        val shortened = ThaiGestureDecoder.physicalPath(word.text.removeRange(i, i + 1), layout)
                        if (shortened.isNotEmpty()) add(Template(word, shortened, resample(shortened), 0.25f))
                    }
                }
            }
        }

        fun match(x: IntArray, y: IntArray, blocked: Boolean = true,
            priorities: Map<String, ThaiGestureWordPriorities.Priority> = emptyMap()
        ): List<ThaiGestureDecoder.Match> {
            if (x.size < 2) return emptyList()
            val path = x.indices.map { ThaiGestureDecoder.KeyPosition(x[it].toFloat(), y[it].toFloat(), width) }
            val samples = resample(path)
            val matches = ArrayList<ThaiGestureDecoder.Match>()
            for (template in templates) {
                if (blocked && template.word.offensive) continue
                val start = distance(path.first(), template.path.first()) / width
                val end = distance(path.last(), template.path.last()) / width
                if (start > 0.9f || end > 0.9f) continue
                var cost = 0f
                for (i in 0 until 32) {
                    val dx = (samples[2 * i] - template.samples[2 * i]) / width
                    val dy = (samples[2 * i + 1] - template.samples[2 * i + 1]) / width
                    cost += dx * dx + dy * dy
                }
                cost = cost / 32 + (start * start + end * end) / 2
                if (cost <= 0.8f) matches.add(ThaiGestureDecoder.Match(template.word, cost + template.penalty))
            }
            return matches.sortedWith(compareBy<ThaiGestureDecoder.Match> { it.rankingCost(priorities) }
                .thenBy { it.word.text }).distinctBy { it.word.text }.take(8)
        }

        private fun distance(a: ThaiGestureDecoder.KeyPosition, b: ThaiGestureDecoder.KeyPosition) =
            hypot(a.x - b.x, a.y - b.y)

        private fun resample(points: List<ThaiGestureDecoder.KeyPosition>): FloatArray {
            if (points.size == 1) return FloatArray(64) { if (it % 2 == 0) points[0].x else points[0].y }
            val lengths = FloatArray(points.size)
            for (i in 1 until points.size) lengths[i] = lengths[i - 1] + distance(points[i - 1], points[i])
            val result = FloatArray(64)
            var segment = 1
            for (i in 0 until 32) {
                val target = lengths.last() * i / 31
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
