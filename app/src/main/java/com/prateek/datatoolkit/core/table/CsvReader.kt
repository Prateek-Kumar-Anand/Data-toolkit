package com.prateek.datatoolkit.core.table

import java.io.IOException
import java.io.Reader

/**
 * Streaming, quote-aware CSV parser.
 *
 * The delimiter (`,`, `;` or tab) is detected from the first line. Blank lines are skipped.
 * A single cell or row that grows beyond a sane size (usually caused by an unclosed quote) is
 * reported as an error instead of silently consuming all the memory.
 */
object CsvReader {
    const val MAX_CELL_CHARS = 1_000_000
    const val MAX_COLUMNS = 2_000

    private const val BUFFER_CHARS = 64 * 1024
    private const val BYTE_ORDER_MARK = '﻿'

    fun read(reader: Reader, onRow: (List<String>) -> Unit) {
        val buffer = CharArray(BUFFER_CHARS)
        var length = fill(reader, buffer)

        if (length <= 0) {
            return
        }

        var start = if (buffer[0] == BYTE_ORDER_MARK) {
            1
        } else {
            0
        }
        val parser = Parser(detectDelimiter(buffer, start, length), onRow)

        while (length > 0) {
            for (index in start until length) {
                parser.accept(buffer[index])
            }

            start = 0
            length = fill(reader, buffer)
        }

        parser.finish()
    }

    /** Reads until the buffer is full or the input ends, so delimiter detection sees a full line. */
    private fun fill(reader: Reader, buffer: CharArray): Int {
        var total = 0

        while (total < buffer.size) {
            val count = reader.read(buffer, total, buffer.size - total)

            if (count < 0) {
                break
            }

            total += count
        }

        return total
    }

    /** Picks , ; or tab from the first line (outside quotes). European Excel exports use ';'. */
    private fun detectDelimiter(buffer: CharArray, start: Int, length: Int): Char {
        var commas = 0
        var semicolons = 0
        var tabs = 0
        var inQuotes = false

        for (index in start until length) {
            val char = buffer[index]

            if (char == '"') {
                inQuotes = !inQuotes
                continue
            }

            if (inQuotes) {
                continue
            }

            if (char == '\n') {
                break
            }

            when (char) {
                ',' -> commas++
                ';' -> semicolons++
                '\t' -> tabs++
            }
        }

        return when {
            commas >= semicolons && commas >= tabs -> ','
            semicolons >= tabs -> ';'
            else -> '\t'
        }
    }

    /** Character-by-character state machine. Keeps its state between buffer refills. */
    private class Parser(
        private val delimiter: Char,
        private val onRow: (List<String>) -> Unit
    ) {
        private var row = ArrayList<String>()
        private val cell = StringBuilder()
        private var inQuotes = false
        private var quotePending = false
        private var skipLineFeed = false
        private var rowHasQuotes = false

        fun accept(char: Char) {
            if (skipLineFeed) {
                skipLineFeed = false

                if (char == '\n') {
                    return
                }
            }

            if (inQuotes) {
                acceptQuoted(char)
            } else {
                acceptPlain(char)
            }
        }

        fun finish() {
            if (cell.isNotEmpty() || row.isNotEmpty() || rowHasQuotes) {
                endRow()
            }
        }

        private fun acceptQuoted(char: Char) {
            if (quotePending) {
                quotePending = false

                if (char == '"') {
                    append('"')
                } else {
                    inQuotes = false
                    acceptPlain(char)
                }

                return
            }

            if (char == '"') {
                quotePending = true
            } else {
                append(char)
            }
        }

        private fun acceptPlain(char: Char) {
            when {
                char == '"' && cell.isEmpty() -> {
                    inQuotes = true
                    rowHasQuotes = true
                }

                char == delimiter -> endCell()

                char == '\r' -> {
                    endRow()
                    skipLineFeed = true
                }

                char == '\n' -> endRow()

                else -> append(char)
            }
        }

        private fun append(char: Char) {
            if (cell.length >= MAX_CELL_CHARS) {
                throw IOException(
                    "A cell is longer than $MAX_CELL_CHARS characters. " +
                        "Check the file for a quote (\") that is never closed."
                )
            }

            cell.append(char)
        }

        private fun endCell() {
            if (row.size >= MAX_COLUMNS) {
                throw IOException("A row has more than $MAX_COLUMNS columns")
            }

            row.add(cell.toString())
            cell.setLength(0)
        }

        private fun endRow() {
            endCell()

            val isBlankLine = row.size == 1 && row[0].isEmpty() && !rowHasQuotes

            if (!isBlankLine) {
                onRow(row)
            }

            row = ArrayList(row.size)
            inQuotes = false
            quotePending = false
            rowHasQuotes = false
        }
    }
}
