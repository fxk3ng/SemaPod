/*
 * Copyright 2026 Felix Knauff
 * SPDX-License-Identifier: Apache-2.0
 */
package app.semapod.ai.android.bundled.eval

/**
 * Minimum-cost assignment for a rectangular cost matrix (rows ≤ or > cols both fine).
 * Classic O(n³) Kuhn–Munkres with potentials. Returns, per row, the assigned column or -1.
 */
object Hungarian {
    @Suppress("CyclomaticComplexMethod", "LongMethod", "NestedBlockDepth") // textbook Kuhn–Munkres; kept recognisable
    fun solve(cost: Array<DoubleArray>): IntArray {
        val rows = cost.size
        if (rows == 0) return IntArray(0)
        val cols = cost[0].size
        val n = maxOf(rows, cols)
        // Square, padded with zeros (dummy rows/cols), 1-based for the algorithm.
        val a = Array(n + 1) { i ->
            DoubleArray(n + 1) { j ->
                if (i in 1..rows &&
                    j in 1..cols
                ) {
                    cost[i - 1][j - 1]
                } else {
                    0.0
                }
            }
        }
        val u = DoubleArray(n + 1)
        val v = DoubleArray(n + 1)
        val p = IntArray(n + 1) // p[j] = row matched to column j
        val way = IntArray(n + 1)
        for (i in 1..n) {
            p[0] = i
            var j0 = 0
            val minv = DoubleArray(n + 1) { Double.POSITIVE_INFINITY }
            val used = BooleanArray(n + 1)
            do {
                used[j0] = true
                val i0 = p[j0]
                var delta = Double.POSITIVE_INFINITY
                var j1 = 0
                for (j in 1..n) {
                    if (!used[j]) {
                        val cur = a[i0][j] - u[i0] - v[j]
                        if (cur < minv[j]) {
                            minv[j] = cur
                            way[j] = j0
                        }
                        if (minv[j] < delta) {
                            delta = minv[j]
                            j1 = j
                        }
                    }
                }
                for (j in 0..n) {
                    if (used[j]) {
                        u[p[j]] += delta
                        v[j] -= delta
                    } else {
                        minv[j] -= delta
                    }
                }
                j0 = j1
            } while (p[j0] != 0)
            do {
                val j1 = way[j0]
                p[j0] = p[j1]
                j0 = j1
            } while (j0 != 0)
        }
        val result = IntArray(rows) { -1 }
        for (j in 1..n) {
            val i = p[j]
            if (i in 1..rows && j <= cols) result[i - 1] = j - 1
        }
        return result
    }
}
