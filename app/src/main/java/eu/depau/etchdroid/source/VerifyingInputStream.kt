package eu.depau.etchdroid.source

import java.io.FilterInputStream
import java.io.IOException
import java.io.InputStream
import java.security.MessageDigest

class VerifyingInputStream(
    input: InputStream,
    private val expectedSize: Long,
    expectedSha256: String,
) : FilterInputStream(input) {
    private val expectedHash = expectedSha256.lowercase()
    private val digest = MessageDigest.getInstance("SHA-256")
    private var processed = 0L
    private var verified = false

    init {
        require(expectedSize > 0)
        require(expectedHash.matches(Regex("^[0-9a-f]{64}$")))
    }

    override fun read(): Int {
        val value = super.read()
        if (value >= 0) record(byteArrayOf(value.toByte()), 0, 1)
        else verifyComplete()
        return value
    }

    override fun read(buffer: ByteArray, offset: Int, length: Int): Int {
        val read = super.read(buffer, offset, length)
        if (read > 0) record(buffer, offset, read)
        else if (read == -1) verifyComplete()
        return read
    }

    override fun skip(byteCount: Long): Long {
        if (byteCount <= 0) return 0
        val buffer = ByteArray(minOf(64 * 1024L, byteCount).toInt())
        var skipped = 0L
        while (skipped < byteCount) {
            val read = read(buffer, 0, minOf(buffer.size.toLong(), byteCount - skipped).toInt())
            if (read == -1) break
            skipped += read
        }
        return skipped
    }

    private fun record(buffer: ByteArray, offset: Int, length: Int) {
        processed = Math.addExact(processed, length.toLong())
        if (processed > expectedSize) throw IOException("Extracted image exceeds catalog size")
        digest.update(buffer, offset, length)
        if (processed == expectedSize) verifyComplete()
    }

    private fun verifyComplete() {
        if (verified) return
        if (processed != expectedSize) throw IOException("Extracted image is incomplete")
        val actual = digest.digest().joinToString("") { "%02x".format(it) }
        if (actual != expectedHash) throw IOException("Extracted image SHA-256 mismatch")
        verified = true
    }
}
