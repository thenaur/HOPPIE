package com.example.hoppie.data.nearby

import java.io.ByteArrayOutputStream
import java.io.DataInputStream
import java.io.DataOutputStream
import java.security.MessageDigest
import java.security.SecureRandom

internal object WifiDirectWire {
    const val PROTOCOL_VERSION = 1
    const val NONCE_BYTES = 16
    const val CHUNK_BYTES = 64 * 1024
    const val MAX_PACKET_BYTES = 256 * 1024

    const val PACKET_HELLO: Byte = 1
    const val PACKET_HELLO_ACK: Byte = 2
    const val PACKET_AUTH_ACCEPT: Byte = 3
    const val PACKET_AUTH_DECLINE: Byte = 4
    const val PACKET_CONTROL: Byte = 10
    const val PACKET_FILE_HEADER: Byte = 11
    const val PACKET_FILE_CHUNK: Byte = 12
    const val PACKET_FILE_EOF: Byte = 13
    const val PACKET_BYE: Byte = 14

    private val random = SecureRandom()

    fun newNonce(): ByteArray = ByteArray(NONCE_BYTES).also(random::nextBytes)

    fun writePacket(out: DataOutputStream, type: Byte, payload: ByteArray = ByteArray(0), length: Int = payload.size) {
        require(length in 0..MAX_PACKET_BYTES) { "Packet too large: $length" }
        out.writeByte(type.toInt())
        out.writeInt(length)
        if (length > 0) out.write(payload, 0, length)
        out.flush()
    }

    fun readPacket(input: DataInputStream): Pair<Byte, ByteArray> {
        val type = input.readByte()
        val length = input.readInt()
        require(length in 0..MAX_PACKET_BYTES) { "Invalid packet length: $length" }
        val payload = ByteArray(length)
        if (length > 0) input.readFully(payload)
        return type to payload
    }

    fun deriveVerificationDigits(senderNonce: ByteArray, receiverNonce: ByteArray): String {
        require(senderNonce.size == NONCE_BYTES && receiverNonce.size == NONCE_BYTES)
        val digest = MessageDigest.getInstance("SHA-256").apply {
            update(senderNonce)
            update(receiverNonce)
        }.digest()
        val value = ((digest[0].toInt() and 0x7f) shl 24) or
            ((digest[1].toInt() and 0xff) shl 16) or
            ((digest[2].toInt() and 0xff) shl 8) or
            (digest[3].toInt() and 0xff)
        return "%04d".format(value % 10_000)
    }
}

internal data class HelloPayload(val name: String, val nonce: ByteArray) {
    fun encode(): ByteArray {
        require(nonce.size == WifiDirectWire.NONCE_BYTES)
        val safeName = name.take(128)
        val bytes = ByteArrayOutputStream()
        DataOutputStream(bytes).use { out ->
            out.writeInt(WifiDirectWire.PROTOCOL_VERSION)
            out.writeUTF(safeName)
            out.writeInt(nonce.size)
            out.write(nonce)
        }
        return bytes.toByteArray()
    }

    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is HelloPayload) return false
        return name == other.name && nonce.contentEquals(other.nonce)
    }

    override fun hashCode(): Int = 31 * name.hashCode() + nonce.contentHashCode()

    companion object {
        fun decode(bytes: ByteArray): HelloPayload {
            return DataInputStream(bytes.inputStream()).use { input ->
                val version = input.readInt()
                require(version == WifiDirectWire.PROTOCOL_VERSION) { "Unsupported version: $version" }
                val name = input.readUTF().take(128)
                val nonceLength = input.readInt()
                require(nonceLength == WifiDirectWire.NONCE_BYTES) { "Invalid nonce length: $nonceLength" }
                val nonce = ByteArray(nonceLength)
                input.readFully(nonce)
                require(input.available() == 0)
                HelloPayload(name, nonce)
            }
        }
    }
}

internal data class FileHeaderPayload(val fileId: String, val sizeBytes: Long) {
    fun encode(): ByteArray {
        require(fileId.length in 1..64 && sizeBytes >= 0)
        val bytes = ByteArrayOutputStream()
        DataOutputStream(bytes).use { out ->
            out.writeUTF(fileId)
            out.writeLong(sizeBytes)
        }
        return bytes.toByteArray()
    }

    companion object {
        fun decode(bytes: ByteArray): FileHeaderPayload {
            return DataInputStream(bytes.inputStream()).use { input ->
                val id = input.readUTF()
                val size = input.readLong()
                require(id.length in 1..64 && size >= 0)
                require(input.available() == 0)
                FileHeaderPayload(id, size)
            }
        }
    }
}

internal object FileIdPayload {
    fun encode(fileId: String): ByteArray {
        require(fileId.length in 1..64)
        val bytes = ByteArrayOutputStream()
        DataOutputStream(bytes).use { out -> out.writeUTF(fileId) }
        return bytes.toByteArray()
    }

    fun decode(bytes: ByteArray): String = DataInputStream(bytes.inputStream()).use { input ->
        val id = input.readUTF()
        require(id.length in 1..64 && input.available() == 0)
        id
    }
}
