package com.example.hoppie.data.nearby

import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.DataInputStream
import java.io.DataOutputStream
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Test

class WifiDirectWireTest {
    @Test fun helloPayloadRoundTrips() {
        val nonce = WifiDirectWire.newNonce()
        val encoded = HelloPayload("CPH2473", nonce).encode()
        val decoded = HelloPayload.decode(encoded)
        assertEquals("CPH2473", decoded.name)
        assertArrayEquals(nonce, decoded.nonce)
    }

    @Test fun verificationDigitsAreFourDigitsAndOrderDependent() {
        val senderNonce = ByteArray(16) { it.toByte() }
        val receiverNonce = ByteArray(16) { (it + 10).toByte() }
        val codeA = WifiDirectWire.deriveVerificationDigits(senderNonce, receiverNonce)
        val codeB = WifiDirectWire.deriveVerificationDigits(senderNonce, receiverNonce)
        val reversed = WifiDirectWire.deriveVerificationDigits(receiverNonce, senderNonce)
        assertEquals(4, codeA.length)
        assertEquals(codeA, codeB)
        assertNotEquals(codeA, reversed)
    }

    @Test fun packetFramingAndFilePayloadsRoundTrip() {
        val bytes = ByteArrayOutputStream()
        DataOutputStream(bytes).use { out ->
            val header = FileHeaderPayload("file-1", 4096L).encode()
            val chunk = byteArrayOf(1, 2, 3, 4, 5)
            val eof = FileIdPayload.encode("file-1")
            WifiDirectWire.writePacket(out, WifiDirectWire.PACKET_FILE_HEADER, header)
            WifiDirectWire.writePacket(out, WifiDirectWire.PACKET_FILE_CHUNK, chunk)
            WifiDirectWire.writePacket(out, WifiDirectWire.PACKET_FILE_EOF, eof)
        }
        DataInputStream(ByteArrayInputStream(bytes.toByteArray())).use { input ->
            val (t1, p1) = WifiDirectWire.readPacket(input)
            assertEquals(WifiDirectWire.PACKET_FILE_HEADER, t1)
            assertEquals(FileHeaderPayload("file-1", 4096L), FileHeaderPayload.decode(p1))

            val (t2, p2) = WifiDirectWire.readPacket(input)
            assertEquals(WifiDirectWire.PACKET_FILE_CHUNK, t2)
            assertArrayEquals(byteArrayOf(1, 2, 3, 4, 5), p2)

            val (t3, p3) = WifiDirectWire.readPacket(input)
            assertEquals(WifiDirectWire.PACKET_FILE_EOF, t3)
            assertEquals("file-1", FileIdPayload.decode(p3))
        }
    }
}
