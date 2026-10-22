// SPDX-License-Identifier: GPL-3.0-only
package helium314.keyboard.latin.utils

object ThaiGestureWordPriorities {
    const val PREF_KEY = "thai_gesture_word_priorities"

    data class Priority(val frequency: Int?, val boost: Float) {
        init {
            require(frequency == null || frequency in 0..255)
            require(boost.isFinite() && boost in -0.8f..0.8f)
        }
    }

    /** One row per word: word, frequency (or - to keep dictionary value), boost. */
    fun parse(text: String): Map<String, Priority> = buildMap {
        text.lineSequence().forEachIndexed { index, line ->
            if (line.isBlank()) return@forEachIndexed
            val fields = line.trim().split(Regex("\\s+"))
            val frequency = fields.getOrNull(1)?.toIntOrNull()
            val boost = fields.getOrNull(2)?.toFloatOrNull()
            require(fields.size == 3
                && fields[0].all { it.code in 0x0E01..0x0E3A || it.code in 0x0E40..0x0E4E }
                && (fields[1] == "-" || frequency != null && frequency in 0..255)
                && boost != null && boost.isFinite() && boost in -0.8f..0.8f
                && fields[0] !in this) { (index + 1).toString() }
            put(fields[0], Priority(frequency, requireNotNull(boost)))
        }
    }

}
