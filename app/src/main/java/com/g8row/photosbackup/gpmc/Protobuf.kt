package com.g8row.photosbackup.gpmc

import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer
import java.nio.charset.CharacterCodingException
import java.nio.charset.CodingErrorAction

class ProtoException(message: String) : Exception(message)

/**
 * Minimal wire codec. Length-delimited fields stay opaque until a known path is
 * read. Port of GPMC/Core/Protobuf.swift.
 */
object Proto {
    /** Unsigned base-128 varint. [value] is treated as an unsigned 64-bit number. */
    fun varint(value: Long): ByteArray {
        val out = ByteArrayOutputStream()
        var n = value
        while ((n ushr 7) != 0L) {
            out.write(((n and 127L) or 128L).toInt())
            n = n ushr 7
        }
        out.write(n.toInt())
        return out.toByteArray()
    }

    fun int(field: Int, value: Long): ByteArray = varint((field shl 3).toLong()) + varint(value)

    fun bytes(field: Int, value: ByteArray): ByteArray =
        varint(((field shl 3) or 2).toLong()) + varint(value.size.toLong()) + value

    fun string(field: Int, value: String): ByteArray = bytes(field, value.toByteArray(Charsets.UTF_8))

    /** One field of a message: the two wire types this codec surfaces. */
    private sealed class Value {
        class Num(val value: Long) : Value()
        class Bytes(val value: ByteArray) : Value()
    }

    /**
     * Walks the wire format once, handing every readable field to [visit]. Both
     * readers below are built on it, so the bounds and length checks that keep a
     * malformed body from being read as data live in one place.
     */
    private fun scan(data: ByteArray, visit: (Int, Value) -> Unit) {
        var index = 0

        fun readVarint(): Long {
            var value = 0L
            var shift = 0
            while (shift <= 63) {
                if (index >= data.size) throw ProtoException("truncated varint")
                val byte = data[index++].toInt() and 0xFF
                if (shift == 63 && byte > 1) throw ProtoException("varint overflow")
                value = value or ((byte and 127).toLong() shl shift)
                if (byte and 128 == 0) return value
                shift += 7
            }
            throw ProtoException("varint too long")
        }

        while (index < data.size) {
            val tag = readVarint()
            val field = tag ushr 3
            if (field <= 0L || field > 536870911L) throw ProtoException("bad field number")
            val wire = (tag and 7L).toInt()
            val length: Int
            when (wire) {
                0 -> {
                    visit(field.toInt(), Value.Num(readVarint()))
                    continue
                }
                1 -> length = 8
                5 -> length = 4
                2 -> {
                    val n = readVarint()
                    if (n < 0 || n > (data.size - index).toLong()) throw ProtoException("bad length")
                    length = n.toInt()
                }
                else -> throw ProtoException("unsupported wire type $wire")
            }
            if (length > data.size - index) throw ProtoException("bad length")
            if (wire == 2) visit(field.toInt(), Value.Bytes(data.copyOfRange(index, index + length)))
            index += length
        }
    }

    /** Length-delimited values by field number, in wire order. */
    fun fields(data: ByteArray): Map<Int, List<ByteArray>> {
        val result = LinkedHashMap<Int, MutableList<ByteArray>>()
        scan(data) { field, value ->
            if (value is Value.Bytes) result.getOrPut(field) { mutableListOf() }.add(value.value)
        }
        return result
    }

    /**
     * The first varint at [field]. [fields] cannot answer this: it keeps only
     * length-delimited values, and the codes worth branching on, starting with
     * `google.rpc.Status.code`, are varints.
     */
    fun number(field: Int, data: ByteArray): Long? {
        var found: Long? = null
        scan(data) { candidate, value ->
            if (found == null && candidate == field && value is Value.Num) found = value.value
        }
        return found
    }

    /** Follows [path] through nested messages and reads the last field as UTF-8. */
    fun stringAt(path: List<Int>, data: ByteArray): String? {
        var current = data
        for (field in path) {
            current = fields(current)[field]?.firstOrNull() ?: return null
        }
        val decoder = Charsets.UTF_8.newDecoder()
            .onMalformedInput(CodingErrorAction.REPORT)
            .onUnmappableCharacter(CodingErrorAction.REPORT)
        val text = try {
            decoder.decode(ByteBuffer.wrap(current)).toString()
        } catch (_: CharacterCodingException) {
            return null
        }
        return text.ifEmpty { null }
    }
}
