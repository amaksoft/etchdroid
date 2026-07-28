package eu.depau.etchdroid

import eu.depau.etchdroid.source.VerifyingInputStream
import org.junit.jupiter.api.Assertions.assertArrayEquals
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import java.io.ByteArrayInputStream
import java.io.IOException
import java.security.MessageDigest

class VerifyingInputStreamTest {
    @Test
    fun verifiesExpectedPayload() {
        val payload = ByteArray(1024) { it.toByte() }
        val stream = VerifyingInputStream(ByteArrayInputStream(payload), payload.size.toLong(), payload.sha256())
        assertArrayEquals(payload, stream.readBytes())
    }

    @Test
    fun skippedBytesAreIncludedInDigest() {
        val payload = ByteArray(1024) { it.toByte() }
        val stream = VerifyingInputStream(ByteArrayInputStream(payload), payload.size.toLong(), payload.sha256())
        assertEquals(900, stream.skip(900))
        assertEquals(124, stream.readBytes().size)
    }

    @Test
    fun rejectsHashMismatchAtExpectedSize() {
        val payload = "payload".toByteArray()
        val stream = VerifyingInputStream(ByteArrayInputStream(payload), payload.size.toLong(), ByteArray(32).sha256())
        assertThrows<IOException> { stream.readBytes() }
    }

    private fun ByteArray.sha256() = MessageDigest.getInstance("SHA-256")
        .digest(this).joinToString("") { "%02x".format(it) }
}
