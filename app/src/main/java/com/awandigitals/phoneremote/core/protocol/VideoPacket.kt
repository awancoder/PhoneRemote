package com.awandigitals.phoneremote.core.protocol

import java.nio.ByteBuffer

/**
 * Amplop biner ringan (header 18 byte) untuk frame video H.264 (Annex-B) yang dikirim
 * lewat WebSocket `Frame.Binary` dari Host ke Client.
 *
 * Layout (Big-Endian):
 * - `[0]`      : packetType (`TYPE_H264 = 1`)
 * - `[1]`      : flags (`FLAG_CODEC_CONFIG = 1`, `FLAG_KEY_FRAME = 2`)
 * - `[2..5]`   : width (px)
 * - `[6..9]`   : height (px)
 * - `[10..17]` : presentationTimeUs (microseconds)
 * - `[18..]`   : payload H.264 encoded bytes
 *
 * Mendukung zero-copy view lewat [offset] dan [length] agar hot-path decoding tidak perlu
 * mengalokasikan array dan menyalin payload dua kali di setiap frame.
 */
data class VideoPacket(
    val flags: Int,
    val width: Int,
    val height: Int,
    val ptsUs: Long,
    val data: ByteArray,
    val offset: Int = 0,
    val length: Int = data.size - offset,
) {
    val isCodecConfig: Boolean get() = (flags and FLAG_CODEC_CONFIG) != 0
    val isKeyFrame: Boolean get() = (flags and FLAG_KEY_FRAME) != 0

    fun encode(): ByteArray {
        val out = ByteArray(HEADER_SIZE + length)
        writeHeader(out, flags, width, height, ptsUs)
        System.arraycopy(data, offset, out, HEADER_SIZE, length)
        return out
    }

    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is VideoPacket) return false
        if (flags != other.flags || width != other.width || height != other.height || ptsUs != other.ptsUs) {
            return false
        }
        if (length != other.length) return false
        for (i in 0 until length) {
            if (data[offset + i] != other.data[other.offset + i]) return false
        }
        return true
    }

    override fun hashCode(): Int {
        var result = flags
        result = 31 * result + width
        result = 31 * result + height
        result = 31 * result + ptsUs.hashCode()
        var payloadHash = 1
        for (i in 0 until length) {
            payloadHash = 31 * payloadHash + data[offset + i].toInt()
        }
        result = 31 * result + payloadHash
        return result
    }

    companion object {
        const val HEADER_SIZE = 18
        const val TYPE_H264: Byte = 1

        const val FLAG_CODEC_CONFIG = 1 shl 0
        const val FLAG_KEY_FRAME = 1 shl 1

        private fun writeHeader(out: ByteArray, flags: Int, width: Int, height: Int, ptsUs: Long) {
            val buf = ByteBuffer.wrap(out, 0, HEADER_SIZE)
            buf.put(TYPE_H264)
            buf.put(flags.toByte())
            buf.putInt(width)
            buf.putInt(height)
            buf.putLong(ptsUs)
        }

        /**
         * Membangun byte array paket siap kirim langsung dari output [ByteBuffer] encoder dalam
         * 1 alokasi + 1 salinan (menghindari double-copy pada 60fps).
         */
        fun encodeFromBuffer(
            flags: Int,
            width: Int,
            height: Int,
            ptsUs: Long,
            source: ByteBuffer,
            payloadSize: Int,
        ): ByteArray {
            val out = ByteArray(HEADER_SIZE + payloadSize)
            writeHeader(out, flags, width, height, ptsUs)
            source.get(out, HEADER_SIZE, payloadSize)
            return out
        }

        /**
         * Zero-copy decode: membungkus [bytes] langsung dengan [offset] = [HEADER_SIZE] tanpa
         * mengalokasikan array payload tambahan.
         */
        fun decode(bytes: ByteArray): VideoPacket? {
            if (bytes.size < HEADER_SIZE) return null
            val buf = ByteBuffer.wrap(bytes, 0, HEADER_SIZE)
            if (buf.get() != TYPE_H264) return null
            val flags = buf.get().toInt() and 0xFF
            val width = buf.int
            val height = buf.int
            val ptsUs = buf.long
            if (width <= 0 || height <= 0) return null
            return VideoPacket(
                flags = flags,
                width = width,
                height = height,
                ptsUs = ptsUs,
                data = bytes,
                offset = HEADER_SIZE,
                length = bytes.size - HEADER_SIZE,
            )
        }
    }
}
