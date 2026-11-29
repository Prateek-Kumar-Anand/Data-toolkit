package com.prateek.datatoolkit.core.table

import java.nio.ByteBuffer
import java.security.MessageDigest

/**
 * A memory-efficient "have I seen this row before?" set.
 *
 * Only a 128-bit fingerprint of each row is stored (16 bytes), so hundreds of thousands of rows
 * can be de-duplicated without keeping the rows themselves in memory.
 */
class DigestSet {
    private val digest = MessageDigest.getInstance("MD5")
    private val lengthBytes = ByteArray(4)
    private var high = LongArray(INITIAL_CAPACITY)
    private var low = LongArray(INITIAL_CAPACITY)
    private var size = 0
    private var hasZero = false

    /** Adds the row and returns true, or returns false if an equal row was added before. */
    fun add(cells: List<String>): Boolean {
        digest.reset()

        for (cell in cells) {
            val bytes = cell.toByteArray(Charsets.UTF_8)
            ByteBuffer.wrap(lengthBytes).putInt(bytes.size)
            digest.update(lengthBytes)
            digest.update(bytes)
        }

        val result = ByteBuffer.wrap(digest.digest())
        return insert(result.long, result.long)
    }

    private fun insert(first: Long, second: Long): Boolean {
        // (0, 0) marks an empty slot, so that one value is tracked separately.
        if (first == 0L && second == 0L) {
            val isNew = !hasZero
            hasZero = true
            return isNew
        }

        if ((size + 1) * 4 > high.size * 3) {
            grow()
        }

        val mask = high.size - 1
        var slot = second.toInt() and mask

        while (high[slot] != 0L || low[slot] != 0L) {
            if (high[slot] == first && low[slot] == second) {
                return false
            }

            slot = (slot + 1) and mask
        }

        high[slot] = first
        low[slot] = second
        size++
        return true
    }

    private fun grow() {
        val oldHigh = high
        val oldLow = low

        high = LongArray(oldHigh.size * 2)
        low = LongArray(oldLow.size * 2)
        size = 0

        for (index in oldHigh.indices) {
            if (oldHigh[index] != 0L || oldLow[index] != 0L) {
                insert(oldHigh[index], oldLow[index])
            }
        }
    }

    private companion object {
        const val INITIAL_CAPACITY = 1024
    }
}
