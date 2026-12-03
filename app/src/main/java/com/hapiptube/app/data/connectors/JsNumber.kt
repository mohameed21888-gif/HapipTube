package com.hapiptube.app.data.connectors

import kotlin.math.abs
import kotlin.math.floor

/**
 * JavaScript's `Number.prototype.toString(radix)` for positive doubles, ported from V8's DoubleToRadixCString.
 * Needed because X's public tweet endpoint expects a token computed as
 * `((id / 1e15) * Math.PI).toString(36).replace(/(0+|\.)/g, '')` and the shortest-round-trip digit generation of a
 * fractional number in base 36 is not something Kotlin's own formatting does.
 */
object JsNumber {
    private const val CHARS = "0123456789abcdefghijklmnopqrstuvwxyz"

    fun toRadixString(value: Double, radix: Int): String {
        require(radix in 2..36 && value >= 0.0 && value.isFinite())
        var integer = floor(value)
        var fraction = value - integer
        var delta = maxOf(0.5 * (Math.nextUp(value) - value), Math.nextUp(0.0))

        val frac = StringBuilder()
        if (fraction >= delta) {
            do {
                fraction *= radix
                delta *= radix
                val digit = fraction.toInt()
                frac.append(CHARS[digit])
                fraction -= digit
                if (fraction > 0.5 || (fraction == 0.5 && (digit and 1) == 1)) {
                    if (fraction + delta > 1) {
                        // Round up, carrying through already written digits.
                        while (true) {
                            if (frac.isEmpty()) { integer += 1; break }
                            val c = frac[frac.length - 1]
                            frac.setLength(frac.length - 1)
                            val d = CHARS.indexOf(c)
                            if (d + 1 < radix) { frac.append(CHARS[d + 1]); break }
                        }
                        break
                    }
                }
            } while (fraction >= delta)
        }

        val intPart = StringBuilder()
        var rest = integer
        do {
            val remainder = rest % radix
            intPart.append(CHARS[remainder.toInt()])
            rest = (rest - remainder) / radix
        } while (rest > 0)
        intPart.reverse()
        return if (frac.isEmpty()) intPart.toString() else "$intPart.$frac"
    }

    /** The syndication token for a tweet id (see class doc). */
    fun xSyndicationToken(tweetId: String): String {
        val n = tweetId.toDouble()
        return toRadixString(n / 1e15 * Math.PI, 36).replace("0", "").replace(".", "")
    }
}
