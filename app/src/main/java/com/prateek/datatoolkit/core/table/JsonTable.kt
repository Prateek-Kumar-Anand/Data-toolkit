package com.prateek.datatoolkit.core.table

import java.io.IOException
import java.io.Reader

/**
 * Reads a JSON array of objects as a table, one object at a time.
 *
 * The column headers are the union of all keys, so the file is read twice: once to collect the
 * keys and once to deliver the rows. Array items that are not objects are ignored.
 */
class JsonTableSource(private val open: () -> Reader) : TableSource {
    override fun forEachRow(onRow: (List<String>) -> Unit) {
        val keys = LinkedHashSet<String>()

        readObjects { item ->
            keys.addAll(item.keys)

            if (keys.size > CsvReader.MAX_COLUMNS) {
                throw IOException("This JSON file has more than ${CsvReader.MAX_COLUMNS} different keys")
            }
        }

        if (keys.isEmpty()) {
            return
        }

        val header = keys.toList()
        onRow(header)

        readObjects { item ->
            onRow(header.map { key -> item[key].orEmpty() })
        }
    }

    private fun readObjects(onObject: (Map<String, String?>) -> Unit) {
        open().use { reader ->
            JsonArrayParser(reader).parse(onObject)
        }
    }
}

/** Writes rows as a JSON array of objects keyed by the first (header) row. */
class JsonTableWriter(private val output: Appendable) {
    private var header: List<String>? = null
    private var objectCount = 0

    fun writeRow(row: List<String>) {
        val keys = header

        if (keys == null) {
            header = row.toList()
            output.append('[')
            return
        }

        // Duplicate column names collapse into one key; the last value wins.
        val entries = LinkedHashMap<String, String>()
        keys.forEachIndexed { index, key ->
            entries[key] = row.getOrElse(index) { "" }
        }

        output.append(if (objectCount == 0) "\n  {" else ",\n  {")

        entries.entries.forEachIndexed { index, entry ->
            output.append(if (index == 0) "\n    " else ",\n    ")
            appendString(entry.key)
            output.append(": ")
            appendString(entry.value)
        }

        output.append("\n  }")
        objectCount++
    }

    fun finish() {
        if (header == null) {
            output.append("[]")
        } else {
            output.append(if (objectCount == 0) "]" else "\n]")
        }
    }

    private fun appendString(value: String) {
        output.append('"')

        for (char in value) {
            when (char) {
                '"' -> output.append("\\\"")
                '\\' -> output.append("\\\\")
                '\n' -> output.append("\\n")
                '\r' -> output.append("\\r")
                '\t' -> output.append("\\t")
                else -> {
                    if (char < ' ') {
                        output.append("\\u").append(char.code.toString(16).padStart(4, '0'))
                    } else {
                        output.append(char)
                    }
                }
            }
        }

        output.append('"')
    }
}

/** A small pull parser that only keeps the current object in memory. */
private class JsonArrayParser(private val reader: Reader) {
    private val buffer = CharArray(32 * 1024)
    private var length = 0
    private var position = 0
    private var objectChars = 0

    fun parse(onObject: (Map<String, String?>) -> Unit) {
        skipWhitespace()

        if (peek() == '﻿'.code) {
            next()
            skipWhitespace()
        }

        expect('[')
        skipWhitespace()

        if (peek() == ']'.code) {
            return
        }

        while (true) {
            skipWhitespace()
            objectChars = 0

            if (peek() == '{'.code) {
                onObject(readObject())
            } else {
                readRawValue(0)
            }

            skipWhitespace()

            when (next()) {
                ','.code -> continue
                ']'.code -> return
                else -> fail("expected ',' or ']'")
            }
        }
    }

    private fun readObject(): Map<String, String?> {
        val result = LinkedHashMap<String, String?>()
        expect('{')
        skipWhitespace()

        if (peek() == '}'.code) {
            next()
            return result
        }

        while (true) {
            skipWhitespace()
            val key = readString()
            skipWhitespace()
            expect(':')
            skipWhitespace()
            result[key] = readValue()
            skipWhitespace()

            when (next()) {
                ','.code -> continue
                '}'.code -> return result
                else -> fail("expected ',' or '}'")
            }
        }
    }

    /** Strings are unescaped, `null` becomes null, everything else is kept as written. */
    private fun readValue(): String? {
        if (peek() == '"'.code) {
            return readString()
        }

        val raw = readRawValue(0)
        return if (raw == "null") {
            null
        } else {
            raw
        }
    }

    /** Returns the compact text of any JSON value, including nested objects and arrays. */
    private fun readRawValue(depth: Int): String {
        if (depth > MAX_DEPTH) {
            fail("the data is nested too deeply")
        }

        return when (peek()) {
            '"'.code -> quote(readString())
            '{'.code -> readRawContainer('{', '}', depth)
            '['.code -> readRawContainer('[', ']', depth)
            else -> readLiteral()
        }
    }

    private fun readRawContainer(open: Char, close: Char, depth: Int): String {
        val text = StringBuilder().append(open)
        expect(open)
        skipWhitespace()

        if (peek() == close.code) {
            next()
            return text.append(close).toString()
        }

        while (true) {
            skipWhitespace()

            if (open == '{') {
                text.append(quote(readString()))
                skipWhitespace()
                expect(':')
                skipWhitespace()
                text.append(':')
            }

            text.append(readRawValue(depth + 1))
            skipWhitespace()

            val separator = next()

            if (separator == ','.code) {
                text.append(',')
            } else if (separator == close.code) {
                return text.append(close).toString()
            } else {
                fail("expected ',' or '$close'")
            }
        }
    }

    private fun readLiteral(): String {
        val text = StringBuilder()

        while (true) {
            val code = peek()

            if (code < 0 || code.toChar() in ",]}" || code.toChar().isWhitespace()) {
                break
            }

            count()
            text.append(next().toChar())
        }

        val literal = text.toString()
        val isValid = literal == "true" ||
            literal == "false" ||
            literal == "null" ||
            literal.toDoubleOrNull() != null

        if (!isValid) {
            fail("unexpected value")
        }

        return literal
    }

    private fun readString(): String {
        expect('"')
        val text = StringBuilder()

        while (true) {
            val code = next()

            if (code < 0) {
                fail("a string is not closed")
            }

            if (code == '"'.code) {
                return text.toString()
            }

            count()

            if (code != '\\'.code) {
                text.append(code.toChar())
                continue
            }

            when (val escaped = next()) {
                'n'.code -> text.append('\n')
                'r'.code -> text.append('\r')
                't'.code -> text.append('\t')
                'b'.code -> text.append('\b')
                'f'.code -> text.append('\u000C')
                'u'.code -> text.append(readUnicodeEscape())
                '"'.code, '\\'.code, '/'.code -> text.append(escaped.toChar())
                else -> fail("unknown escape sequence")
            }
        }
    }

    private fun readUnicodeEscape(): Char {
        val digits = StringBuilder()

        repeat(4) {
            digits.append(next().toChar())
        }

        val code = digits.toString().toIntOrNull(16) ?: fail("bad unicode escape")
        return code.toChar()
    }

    private fun quote(value: String): String {
        val text = StringBuilder().append('"')

        for (char in value) {
            when {
                char == '"' || char == '\\' -> text.append('\\').append(char)
                char < ' ' -> text.append("\\u").append(char.code.toString(16).padStart(4, '0'))
                else -> text.append(char)
            }
        }

        return text.append('"').toString()
    }

    private fun count() {
        objectChars++

        if (objectChars > MAX_OBJECT_CHARS) {
            fail("one record is unreasonably large")
        }
    }

    private fun peek(): Int {
        if (position >= length) {
            length = reader.read(buffer)
            position = 0

            if (length <= 0) {
                length = 0
                return -1
            }
        }

        return buffer[position].code
    }

    private fun next(): Int {
        val code = peek()

        if (code >= 0) {
            position++
        }

        return code
    }

    private fun skipWhitespace() {
        while (peek() >= 0 && peek().toChar().isWhitespace()) {
            position++
        }
    }

    private fun expect(char: Char) {
        if (next() != char.code) {
            fail("expected '$char'")
        }
    }

    private fun fail(reason: String): Nothing {
        throw IOException("This is not a valid JSON table: $reason")
    }

    private companion object {
        const val MAX_DEPTH = 64
        const val MAX_OBJECT_CHARS = 4_000_000
    }
}
