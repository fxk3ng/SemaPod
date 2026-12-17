/*
 * Copyright 2026 Felix Knauff
 * SPDX-License-Identifier: Apache-2.0
 */
package app.semapod.sema.core.sem

import kotlin.math.sqrt

/**
 * An embedding vector. Stored L2-normalised, so cosine similarity is a plain dot product, and serialised as
 * little-endian IEEE-754 float32 (4 bytes per dimension) for the database BLOB.
 */
class Vector private constructor(private val values: FloatArray) {
    val dim: Int get() = values.size

    operator fun get(i: Int): Float = values[i]

    fun toFloatArray(): FloatArray = values.copyOf()

    /** Cosine similarity; both vectors are unit length, so this is the dot product. Accumulates in double. */
    infix fun cosine(other: Vector): Float {
        require(dim == other.dim) { "dimension mismatch: $dim vs ${other.dim}" }
        var acc = 0.0
        for (i in values.indices) acc += values[i].toDouble() * other.values[i]
        return acc.toFloat()
    }

    fun toBytes(): ByteArray {
        val out = ByteArray(values.size * Float.SIZE_BYTES)
        values.forEachIndexed { i, f ->
            val bits = f.toRawBits()
            val o = i * Float.SIZE_BYTES
            for (b in 0 until Float.SIZE_BYTES) out[o + b] = (bits ushr (b * Byte.SIZE_BITS)).toByte()
        }
        return out
    }

    override fun equals(other: Any?): Boolean = other is Vector && values.contentEquals(other.values)

    override fun hashCode(): Int = values.contentHashCode()

    override fun toString(): String = "Vector(dim=$dim)"

    companion object {
        /** Normalises [raw] to unit length. A zero vector stays zero (similarity 0 to everything). */
        fun of(raw: FloatArray): Vector {
            require(raw.isNotEmpty()) { "empty vector" }
            var sq = 0.0
            for (f in raw) {
                require(f.isFinite()) { "non-finite component" }
                sq += f.toDouble() * f
            }
            val norm = sqrt(sq)
            val scale = if (norm > 0.0) 1.0 / norm else 0.0
            return Vector(FloatArray(raw.size) { (raw[it] * scale).toFloat() })
        }

        /** Reads what [toBytes] wrote; the stored vector is already unit length and kept bit-exact. */
        fun fromBytes(bytes: ByteArray): Vector {
            require(bytes.isNotEmpty() && bytes.size % Float.SIZE_BYTES == 0) { "bad vector blob: ${bytes.size} bytes" }
            return Vector(
                FloatArray(bytes.size / Float.SIZE_BYTES) { i ->
                    var bits = 0
                    for (b in 0 until Float.SIZE_BYTES) {
                        bits =
                            bits or ((bytes[i * Float.SIZE_BYTES + b].toInt() and BYTE_MASK) shl (b * Byte.SIZE_BITS))
                    }
                    Float.fromBits(bits)
                },
            )
        }

        private const val BYTE_MASK = 0xFF
    }
}

/** Keeps the [k] best-scoring items seen so far; O(n log k) over a stream, so a whole library never sits in memory. */
class TopK<T>(private val k: Int) {
    init {
        require(k > 0) { "k must be positive" }
    }

    private val heap = ArrayList<Pair<Float, T>>(k + 1) // min-heap on score

    fun offer(score: Float, item: T) {
        if (heap.size < k) {
            heap.add(score to item)
            siftUp(heap.lastIndex)
        } else if (score > heap[0].first) {
            heap[0] = score to item
            siftDown(0)
        }
    }

    /** Best first; ties keep no particular order. */
    fun result(): List<Pair<Float, T>> = heap.sortedByDescending { it.first }

    private fun siftUp(start: Int) {
        var i = start
        while (i > 0) {
            val parent = (i - 1) / 2
            if (heap[parent].first <= heap[i].first) return
            swap(i, parent)
            i = parent
        }
    }

    private fun siftDown(start: Int) {
        var i = start
        while (true) {
            val l = 2 * i + 1
            val r = l + 1
            var smallest = i
            if (l < heap.size && heap[l].first < heap[smallest].first) smallest = l
            if (r < heap.size && heap[r].first < heap[smallest].first) smallest = r
            if (smallest == i) return
            swap(i, smallest)
            i = smallest
        }
    }

    private fun swap(a: Int, b: Int) {
        val t = heap[a]
        heap[a] = heap[b]
        heap[b] = t
    }
}
