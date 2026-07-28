package eu.depau.etchdroid.customization

import java.security.MessageDigest

/** SHA-256 crypt ($5$), as specified by Ulrich Drepper's public-domain implementation. */
object Sha256Crypt {
    private const val ROUNDS = 5000
    private const val ALPHABET = "./0123456789ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz"

    fun hash(password: ByteArray, salt: String): String {
        require(password.isNotEmpty()) { "Password cannot be empty" }
        require(salt.length in 1..16 && salt.all { it.isLetterOrDigit() || it == '.' || it == '/' }) {
            "Invalid SHA-256 crypt salt"
        }
        val saltBytes = salt.toByteArray(Charsets.UTF_8)

        val alternate = sha256(password, saltBytes, password)
        val initial = MessageDigest.getInstance("SHA-256").apply {
            update(password)
            update(saltBytes)
            var remaining = password.size
            while (remaining > alternate.size) {
                update(alternate)
                remaining -= alternate.size
            }
            update(alternate, 0, remaining)
            var count = password.size
            while (count > 0) {
                if (count and 1 != 0) update(alternate) else update(password)
                count = count ushr 1
            }
        }.digest()

        val pDigest = MessageDigest.getInstance("SHA-256").apply {
            repeat(password.size) { update(password) }
        }.digest()
        val pBytes = repeatToLength(pDigest, password.size)

        val sDigest = MessageDigest.getInstance("SHA-256").apply {
            repeat(16 + (initial[0].toInt() and 0xff)) { update(saltBytes) }
        }.digest()
        val sBytes = repeatToLength(sDigest, saltBytes.size)

        var result = initial
        repeat(ROUNDS) { round ->
            result = MessageDigest.getInstance("SHA-256").apply {
                if (round and 1 != 0) update(pBytes) else update(result)
                if (round % 3 != 0) update(sBytes)
                if (round % 7 != 0) update(pBytes)
                if (round and 1 != 0) update(result) else update(pBytes)
            }.digest()
        }

        return buildString {
            append("\$5\$").append(salt).append('$')
            append64(result[0], result[10], result[20], 4)
            append64(result[21], result[1], result[11], 4)
            append64(result[12], result[22], result[2], 4)
            append64(result[3], result[13], result[23], 4)
            append64(result[24], result[4], result[14], 4)
            append64(result[15], result[25], result[5], 4)
            append64(result[6], result[16], result[26], 4)
            append64(result[27], result[7], result[17], 4)
            append64(result[18], result[28], result[8], 4)
            append64(result[9], result[19], result[29], 4)
            append64(0, result[31], result[30], 3)
        }
    }

    private fun sha256(vararg chunks: ByteArray) = MessageDigest.getInstance("SHA-256").apply {
        chunks.forEach(::update)
    }.digest()

    private fun repeatToLength(source: ByteArray, length: Int) = ByteArray(length) { source[it % source.size] }

    private fun StringBuilder.append64(a: Byte, b: Byte, c: Byte, count: Int) =
        append64(a.toInt() and 0xff, b, c, count)

    private fun StringBuilder.append64(a: Int, b: Byte, c: Byte, count: Int) {
        var value = (a shl 16) or ((b.toInt() and 0xff) shl 8) or (c.toInt() and 0xff)
        repeat(count) {
            append(ALPHABET[value and 0x3f])
            value = value ushr 6
        }
    }
}
