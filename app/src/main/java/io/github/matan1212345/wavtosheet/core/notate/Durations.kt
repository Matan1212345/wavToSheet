package io.github.matan1212345.wavtosheet.core.notate

/** How notes and rests are split into printable values with ties, and how they're beamed. */
object Durations {
    /** Printable lengths in 16ths: whole, dotted half, half, dotted quarter, quarter, dotted eighth, eighth, 16th. */
    val PRINTABLE = intArrayOf(16, 12, 8, 6, 4, 3, 2, 1)

    fun type(len: Int): Pair<String, Int> = when (len) {
        16 -> "whole" to 0
        12 -> "half" to 1
        8 -> "half" to 0
        6 -> "quarter" to 1
        4 -> "quarter" to 0
        3 -> "eighth" to 1
        2 -> "eighth" to 0
        1 -> "16th" to 0
        else -> throw IllegalArgumentException("Not printable: $len")
    }

    /**
     * Beat-group boundaries in units, from 0 to the bar length. Quarter-note meters group by beat;
     * eighth-note meters in 3s, ending with a 2 or a 4 (13/8 = 3+3+3+4, 7/8 = 3+4, 8/8 = 3+3+2).
     */
    fun groups(num: Int, den: Int): IntArray {
        if (den != 8) {
            val upb = 16 / den
            return IntArray(num + 1) { it * upb }
        }
        val sizes = ArrayList<Int>()
        var left = num
        while (left > 0) {
            when {
                left == 4 -> { sizes.add(4); left = 0 }
                left == 2 -> { sizes.add(2); left = 0 }
                left == 1 -> { sizes.add(1); left = 0 }
                else -> { sizes.add(3); left -= 3 }
            }
        }
        val out = IntArray(sizes.size + 1)
        for (i in sizes.indices) out[i + 1] = out[i] + sizes[i] * 2
        return out
    }

    /** Splits [pos, pos + len) of a bar into printable pieces: list of (position, length). */
    fun split(pos: Int, len: Int, num: Int, den: Int, rest: Boolean): List<IntArray> {
        val end = pos + len
        val cuts = java.util.TreeSet<Int>()
        if (den == 8) {
            for (g in groups(num, den)) if (g in (pos + 1) until end) cuts.add(g)
        } else if (num == 4 && den == 4) {
            val crossOk = !rest && pos == 0 && (end == 12 || end == 16)
            if (!crossOk && 8 in (pos + 1) until end) cuts.add(8)
        }
        val out = ArrayList<IntArray>()
        var a = pos
        val bounds = cuts.toMutableList().apply { add(end) }
        for (b in bounds) {
            while (a < b) {
                var chosen = 1
                for (d in PRINTABLE) {
                    if (a + d <= b && ok(a, d, num, den, rest)) { chosen = d; break }
                }
                out.add(intArrayOf(a, chosen))
                a += chosen
            }
        }
        return out
    }

    private fun ok(a: Int, d: Int, num: Int, den: Int, rest: Boolean): Boolean {
        if (den == 8) {
            val g = groups(num, den)
            var g0 = 0
            var g1 = g.last()
            for (i in 0 until g.size - 1) if (a >= g[i] && a < g[i + 1]) { g0 = g[i]; g1 = g[i + 1] }
            val rel = a - g0
            val glen = g1 - g0
            if (rest) {
                return (d == glen && rel == 0 && d != 12 && d != 3) || (d == 4 && rel % 4 == 0 && glen == 8) ||
                    (d == 2 && rel % 2 == 0) || d == 1
            }
            return (d == glen && rel == 0) || d == 1 || d == 2 || (rel % 2 == 0 && d <= glen)
        }
        val upb = 16 / den
        val inBeat = a % upb
        if (rest) {
            return when (d) {
                8 -> a % 8 == 0 && num % 2 == 0 && upb == 4
                4 -> inBeat == 0 && upb == 4
                2 -> a % 2 == 0
                1 -> true
                else -> false
            }
        }
        if (d >= upb) return inBeat == 0
        return inBeat + d <= upb
    }

    /**
     * Beam values for a bar's pieces: for each piece, null or (level 1, level 2) values such as
     * "begin", "continue", "end", "forward hook", "backward hook". [lens] are the piece lengths,
     * [rests] marks rests, [positions] their start units.
     */
    fun beams(positions: IntArray, lens: IntArray, rests: BooleanArray, num: Int, den: Int): Array<Array<String?>> {
        val out = Array(lens.size) { arrayOfNulls<String>(2) }
        val g = groups(num, den)
        fun groupOf(p: Int): Int {
            for (i in 0 until g.size - 1) if (p >= g[i] && p < g[i + 1]) return i
            return g.size - 2
        }
        var i = 0
        while (i < lens.size) {
            if (rests[i] || lens[i] > 3) { i++; continue }
            val group = groupOf(positions[i])
            var e = i
            while (e + 1 < lens.size && !rests[e + 1] && lens[e + 1] <= 3 && groupOf(positions[e + 1]) == group) e++
            if (e > i) {
                for (k in i..e) out[k][0] = when (k) { i -> "begin"; e -> "end"; else -> "continue" }
                for (k in i..e) {
                    if (lens[k] != 1) continue
                    val prev16 = k > i && lens[k - 1] == 1
                    val next16 = k < e && lens[k + 1] == 1
                    out[k][1] = when {
                        !prev16 && next16 -> "begin"
                        prev16 && next16 -> "continue"
                        prev16 && !next16 -> "end"
                        k == e -> "backward hook"
                        k == i -> "forward hook"
                        lens[k - 1] == 3 -> "backward hook"
                        else -> "forward hook"
                    }
                }
            }
            i = e + 1
        }
        return out
    }
}

/** Note spelling in a key: diatonic first, the raised 7th in minor, then sharps or flats by key. */
object Spelling {
    private val NATURAL = intArrayOf(0, 2, 4, 5, 7, 9, 11)
    val STEPS = arrayOf("C", "D", "E", "F", "G", "A", "B")

    class Spelled(val step: Int, val alter: Int, val octave: Int) {
        val stepName: String get() = STEPS[step]
    }

    /** Alteration of each letter (C..B) in a key with [fifths] sharps (negative: flats). */
    fun keyAlters(fifths: Int): IntArray {
        val out = IntArray(7)
        val sharps = intArrayOf(3, 0, 4, 1, 5, 2, 6)
        val flats = intArrayOf(6, 2, 5, 1, 4, 0, 3)
        if (fifths > 0) for (i in 0 until minOf(7, fifths)) out[sharps[i]] = 1
        if (fifths < 0) for (i in 0 until minOf(7, -fifths)) out[flats[i]] = -1
        return out
    }

    fun spell(midi: Int, fifths: Int, minor: Boolean): Spelled {
        val pc = midi.mod(12)
        val ka = keyAlters(fifths)
        fun make(step: Int, alter: Int): Spelled = Spelled(step, alter, (midi - alter).floorDiv(12) - 1)
        fun alterFor(step: Int): Int {
            var d = pc - NATURAL[step]
            if (d > 6) d -= 12
            if (d < -6) d += 12
            return d
        }
        for (s in 0 until 7) if (alterFor(s) == ka[s]) return make(s, ka[s])
        if (minor) {
            val majorTonic = (fifths * 7).mod(12)
            val tonic = (majorTonic + 9) % 12
            if (pc == (tonic + 11) % 12) {
                val tonicStep = (0 until 7).first { alterFor0(it, tonic) == ka[it] }
                val step = (tonicStep + 6) % 7
                val alt = alterFor(step)
                if (alt in -2..2) return make(step, alt)
            }
        }
        for (s in 0 until 7) if (NATURAL[s] == pc) return make(s, 0)
        return if (fifths >= 0) {
            val s = (0 until 7).first { NATURAL[it] == (pc + 11) % 12 }
            make(s, 1)
        } else {
            val s = (0 until 7).first { NATURAL[it] == (pc + 1) % 12 }
            make(s, -1)
        }
    }

    private fun alterFor0(step: Int, pc: Int): Int {
        var d = pc - NATURAL[step]
        if (d > 6) d -= 12
        if (d < -6) d += 12
        return d
    }

    fun accidentalName(alter: Int): String = when (alter) {
        -2 -> "flat-flat"
        -1 -> "flat"
        1 -> "sharp"
        2 -> "double-sharp"
        else -> "natural"
    }
}
