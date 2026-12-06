package org.scrib.transcriber

/**
 * Accept the bundled GTCRN export layout with replacement FLOAT initializer weights.
 * Keep every operator, shape, integer constant and streaming metadata identical; do not
 * pass third-party graphs, external-data references or custom ops to the native loader.
 */
internal object GtcrnWeightImport {
    const val MAX_BYTES = 1024 * 1024

    fun isCompatible(reference: ByteArray, candidate: ByteArray): Boolean {
        if (reference.size != candidate.size || reference.size > MAX_BYTES) return false
        return try {
            val weights = mutableListOf<IntRange>()
            fields(reference, 0, reference.size) { id, kind, start, end ->
                if (id == 7 && kind == 2) { // ModelProto.graph
                    fields(reference, start, end) { field, wire, first, last ->
                        if (field == 5 && wire == 2) { // GraphProto.initializer
                            var type = 0
                            var raw: IntRange? = null
                            fields(reference, first, last) { tag, encoding, a, b ->
                                if (tag == 2 && encoding == 0 && b == a + 1) type = reference[a].toInt()
                                if (tag == 9 && encoding == 2) raw = a until b
                            }
                            if (type == 1) raw?.takeIf { !it.isEmpty() && it.count() % 4 == 0 }?.let(weights::add)
                        }
                    }
                }
            }
            if (weights.isEmpty()) return false
            var end = 0
            for (range in weights) {
                val first = range.first
                if ((end until first).any { reference[it] != candidate[it] }) return false
                // ONNX raw_data stores little-endian IEEE754 floats.
                for (i in first..range.last step 4) {
                    val exponent = ((candidate[i + 3].toInt() and 0x7f) shl 1) or
                        ((candidate[i + 2].toInt() ushr 7) and 1)
                    if (exponent == 255) return false
                }
                end = range.last + 1
            }
            (end until reference.size).none { reference[it] != candidate[it] }
        } catch (_: IllegalArgumentException) {
            false
        }
    }

    private inline fun fields(
        bytes: ByteArray, from: Int, until: Int, consume: (Int, Int, Int, Int) -> Unit
    ) {
        val cursor = Cursor(bytes, from, until)
        while (cursor.position < until) {
            val key = cursor.variable()
            require(key in 8..Int.MAX_VALUE.toLong())
            val kind = (key and 7).toInt()
            val length = when (kind) {
                0 -> 0L
                1 -> 8L
                2 -> cursor.variable()
                5 -> 4L
                else -> throw IllegalArgumentException("Unsupported protobuf field")
            }
            val start = cursor.position
            if (kind == 0) {
                cursor.variable()
            } else {
                require(length in 0..(until - start).toLong())
                cursor.position += length.toInt()
            }
            consume((key shr 3).toInt(), kind, start, cursor.position)
        }
    }

    private class Cursor(val bytes: ByteArray, var position: Int, val end: Int) {
        fun variable(): Long {
            var value = 0L
            for (shift in 0..63 step 7) {
                require(position < end)
                val b = bytes[position++].toInt() and 255
                require(shift < 63 || b <= 1)
                value = value or ((b and 127).toLong() shl shift)
                if (b < 128) return value
            }
            throw IllegalArgumentException("Invalid protobuf varint")
        }
    }
}
