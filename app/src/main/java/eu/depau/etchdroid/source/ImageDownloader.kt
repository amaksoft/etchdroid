package eu.depau.etchdroid.source

import eu.depau.etchdroid.BuildConfig
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URI
import java.security.MessageDigest
import javax.net.ssl.HttpsURLConnection

data class DownloadProgress(val downloadedBytes: Long, val totalBytes: Long)

fun interface ImageDownload {
    fun download(
        uri: URI,
        destination: File,
        expectedSize: Long,
        expectedSha256: String?,
        onProgress: (DownloadProgress) -> Unit,
    ): File
}

class ImageDownloader(
    private val connectTimeoutMs: Int = 15_000,
    private val readTimeoutMs: Int = 30_000,
) : ImageDownload {
    override fun download(
        uri: URI,
        destination: File,
        expectedSize: Long,
        expectedSha256: String?,
        onProgress: (DownloadProgress) -> Unit,
    ): File {
        require(uri.scheme.equals("https", ignoreCase = true)) { "Image URL must use HTTPS" }
        require(expectedSize > 0) { "Expected download size must be positive" }
        require(expectedSha256 == null || expectedSha256.matches(Regex("^[0-9a-fA-F]{64}$"))) {
            "Invalid expected download SHA-256"
        }
        destination.parentFile?.let { parent ->
            if (!parent.isDirectory && !parent.mkdirs()) throw IOException("Cannot create image cache")
            if (parent.usableSpace < expectedSize + MIN_FREE_SPACE_BYTES) {
                throw IOException("Not enough free storage for image download")
            }
        }
        val temporary = File(destination.parentFile, "${destination.name}.part")
        temporary.delete()

        val connection = openFollowingRedirects(uri)
        try {
            val status = connection.responseCode
            if (status != HttpURLConnection.HTTP_OK) throw IOException("Image request failed with HTTP $status")
            val contentLength = connection.contentLengthLong
            if (contentLength >= 0 && contentLength != expectedSize) {
                throw IOException("Image download size does not match catalog")
            }

            val digest = MessageDigest.getInstance("SHA-256")
            var downloaded = 0L
            connection.inputStream.use { input ->
                FileOutputStream(temporary).use { output ->
                    val buffer = ByteArray(128 * 1024)
                    while (true) {
                        val read = input.read(buffer)
                        if (read == -1) break
                        downloaded = Math.addExact(downloaded, read.toLong())
                        if (downloaded > expectedSize) throw IOException("Image download exceeds catalog size")
                        digest.update(buffer, 0, read)
                        output.write(buffer, 0, read)
                        onProgress(DownloadProgress(downloaded, expectedSize))
                    }
                    output.fd.sync()
                }
            }
            if (downloaded != expectedSize) throw IOException("Image download is incomplete")
            val actualHash = digest.digest().joinToString("") { "%02x".format(it) }
            if (expectedSha256 != null && !actualHash.equals(expectedSha256, ignoreCase = true)) {
                throw IOException("Image download SHA-256 mismatch")
            }
            if (!temporary.renameTo(destination)) throw IOException("Cannot publish downloaded image")
            return destination
        } catch (failure: Exception) {
            temporary.delete()
            throw failure
        } finally {
            connection.disconnect()
        }
    }

    private fun openFollowingRedirects(initialUri: URI): HttpsURLConnection {
        var uri = initialUri
        repeat(MAX_REDIRECTS + 1) { redirectCount ->
            val connection = uri.toURL().openConnection() as? HttpsURLConnection
                ?: throw IOException("Image URL did not open an HTTPS connection")
            connection.instanceFollowRedirects = false
            connection.connectTimeout = connectTimeoutMs
            connection.readTimeout = readTimeoutMs
            connection.requestMethod = "GET"
            connection.setRequestProperty("User-Agent", "EtchDroid/${BuildConfig.VERSION_NAME}")
            val status = connection.responseCode
            if (status !in 300..399) return connection
            try {
                if (redirectCount == MAX_REDIRECTS) throw IOException("Too many image redirects")
                val location = connection.getHeaderField("Location")
                    ?: throw IOException("Image redirect has no location")
                uri = uri.resolve(location)
                if (!uri.scheme.equals("https", ignoreCase = true)) {
                    throw IOException("Image redirect must use HTTPS")
                }
            } finally {
                connection.disconnect()
            }
        }
        throw IOException("Too many image redirects")
    }

    private companion object {
        const val MAX_REDIRECTS = 5
        const val MIN_FREE_SPACE_BYTES = 64L * 1024 * 1024
    }
}
