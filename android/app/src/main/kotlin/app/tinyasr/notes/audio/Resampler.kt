package app.tinyasr.notes.audio

import kotlin.math.PI
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.roundToInt
import kotlin.math.sin

/** Brings sound of another sampling rate to [to], block by block, without what is too high for the new one. */
class Resampler(from: Int, to: Int) {
    private val divisor = gcd(from, to)

    /** Output [n] lies at input `n * down / up`. */
    private val up = to / divisor
    private val down = from / divisor
    private val cutoff = EDGE * minOf(1.0, to.toDouble() / from)

    /** How many inputs on each side make an output. */
    private val half = ceil(CROSSINGS / cutoff).toInt()
    private val weights = Array(up) { phase -> weights(phase.toDouble() / up) }

    /** The inputs that are still needed, the first of which is number [first]. It begins with silence. */
    private var kept = ShortArray(half)
    private var first = -half.toLong()
    private var taken = 0L
    private var given = 0L

    fun next(block: ShortArray): ShortArray {
        taken += block.size
        return convert(block, until = taken - half)
    }

    /** What is left once all input was given. */
    fun end(): ShortArray = convert(ShortArray(half), until = taken)

    /** All outputs that lie before input [until]. */
    private fun convert(block: ShortArray, until: Long): ShortArray {
        val input = kept + block
        val count = maxOf(0L, (until * up + down - 1).floorDiv(down.toLong()) - given).toInt()
        val output = ShortArray(count) { value(input, given + it) }
        given += count
        val needed = (given * down / up - half + 1 - first).coerceIn(0L, input.size.toLong()).toInt()
        kept = input.copyOfRange(needed, input.size)
        first += needed
        return output
    }

    private fun value(input: ShortArray, n: Long): Short {
        val at = n * down
        val start = (at / up - half + 1 - first).toInt()
        val weights = weights[(at % up).toInt()]
        var sum = 0f
        for (i in weights.indices) sum += input[start + i] * weights[i]
        return sum.roundToInt().coerceIn(Short.MIN_VALUE.toInt(), Short.MAX_VALUE.toInt()).toShort()
    }

    /** A low pass (sinc with a Hann window) for an output that lies [offset] after an input. They add up to 1. */
    private fun weights(offset: Double): FloatArray {
        val raw =
            DoubleArray(2 * half) {
                val x = it - half + 1 - offset
                val sinc = if (x == 0.0) 1.0 else sin(PI * x * cutoff) / (PI * x * cutoff)
                sinc * (1 + cos(PI * x / half)) / 2
            }
        val sum = raw.sum()
        return FloatArray(raw.size) { (raw[it] / sum).toFloat() }
    }

    private companion object {
        /** Where the low pass begins, as a share of what the lower rate can hold. */
        const val EDGE = 0.92
        const val CROSSINGS = 16

        tailrec fun gcd(a: Int, b: Int): Int = if (b == 0) a else gcd(b, a % b)
    }
}
