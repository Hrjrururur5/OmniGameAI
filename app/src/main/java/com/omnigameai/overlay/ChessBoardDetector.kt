package com.omnigameai.overlay

import android.graphics.Bitmap
import android.graphics.Color
import kotlin.math.abs

data class BoardBox(
    val x0: Int,
    val y0: Int,
    val x1: Int,
    val y1: Int,
    val screenW: Int,
    val screenH: Int
) {
    fun squareCenter(sq: String, side: String): Pair<Float, Float>? {
        if (sq.length < 2) return null
        val fileIdx = sq[0].lowercaseChar() - 'a'
        val rankIdx = sq[1] - '1'
        if (fileIdx !in 0..7 || rankIdx !in 0..7) return null
        val col = if (side == "white") fileIdx else 7 - fileIdx
        val row = if (side == "white") 7 - rankIdx else rankIdx
        val sqW = (x1 - x0) / 8f
        val sqH = (y1 - y0) / 8f
        return Pair(x0 + (col + 0.5f) * sqW, y0 + (row + 0.5f) * sqH)
    }
}

object ChessBoardDetector {

    /**
     * Automatically locates the 8x8 square board on a portrait Chess.com screen.
     * Scans rows for alternating checkerboard periodicity across 8 equal columns.
     */
    fun detect(bitmap: Bitmap): BoardBox {
        val w = bitmap.width
        val h = bitmap.height
        val boardSize = minOf(w, h)
        val x0 = (w - boardSize) / 2
        val sq = boardSize / 8f
        val colXs = IntArray(8) { c -> (x0 + (c + 0.5f) * sq).toInt().coerceIn(0, w - 1) }

        fun rowCheckerScore(y: Int): Float {
            if (y !in 0 until h) return -1000f
            val r = IntArray(8)
            val g = IntArray(8)
            val b = IntArray(8)
            for (c in 0..7) {
                val px = bitmap.getPixel(colXs[c], y)
                r[c] = Color.red(px)
                g[c] = Color.green(px)
                b[c] = Color.blue(px)
            }
            var altDiff = 0f
            for (c in 0..6) {
                altDiff += abs(r[c] - r[c + 1]) + abs(g[c] - g[c + 1]) + abs(b[c] - b[c + 1])
            }
            var sameDiff = 0f
            for (c in 0..5) {
                sameDiff += abs(r[c] - r[c + 2]) + abs(g[c] - g[c + 2]) + abs(b[c] - b[c + 2])
            }
            return (altDiff / 7f) - 1.5f * (sameDiff / 6f)
        }

        val yMin = (h * 0.10f).toInt()
        val yMax = minOf(h - boardSize - 4, (h * 0.58f).toInt()).coerceAtLeast(yMin + 1)
        var bestScore = Float.NEGATIVE_INFINITY
        var bestY0 = ((h - boardSize) * 0.48f).toInt()

        var y0 = yMin
        while (y0 <= yMax) {
            var total = 0f
            for (rank in 0..7) {
                val sampleY = (y0 + (rank + 0.14f) * sq).toInt()
                total += rowCheckerScore(sampleY)
            }
            if (total > bestScore) {
                bestScore = total
                bestY0 = y0
            }
            y0 += 8
        }

        // Refine exact top edge transition +/- 16px
        var fineBest = bestY0
        var fineScore = Float.NEGATIVE_INFINITY
        val lo = (bestY0 - 16).coerceAtLeast(0)
        val hi = (bestY0 + 16).coerceAtMost((h - boardSize).coerceAtLeast(0))
        var fy = lo
        while (fy <= hi) {
            val sc = rowCheckerScore(fy + 6) - rowCheckerScore(fy - 6)
            if (sc > fineScore) {
                fineScore = sc
                fineBest = fy
            }
            fy += 2
        }

        return BoardBox(
            x0 = x0,
            y0 = fineBest,
            x1 = x0 + boardSize,
            y1 = fineBest + boardSize,
            screenW = w,
            screenH = h
        )
    }

    /** Fast 128-point RGB board fingerprint to detect bot replies without extra API calls. */
    fun fingerprint(bitmap: Bitmap, box: BoardBox): IntArray {
        val out = IntArray(64 * 2 * 3)
        val sqW = (box.x1 - box.x0) / 8f
        val sqH = (box.y1 - box.y0) / 8f
        var idx = 0
        for (r in 0..7) {
            for (c in 0..7) {
                for (pt in 0..1) {
                    val f = if (pt == 0) 0.5f else 0.18f
                    val px = (box.x0 + (c + f) * sqW).toInt().coerceIn(0, bitmap.width - 1)
                    val py = (box.y0 + (r + f) * sqH).toInt().coerceIn(0, bitmap.height - 1)
                    val color = bitmap.getPixel(px, py)
                    out[idx++] = Color.red(color)
                    out[idx++] = Color.green(color)
                    out[idx++] = Color.blue(color)
                }
            }
        }
        return out
    }

    fun diff(a: IntArray?, b: IntArray?): Float {
        if (a == null || b == null || a.size != b.size) return 999f
        var sum = 0L
        for (i in a.indices) sum += abs(a[i] - b[i])
        return sum.toFloat() / (a.size / 3f)
    }
}
