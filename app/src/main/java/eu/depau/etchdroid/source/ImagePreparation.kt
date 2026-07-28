package eu.depau.etchdroid.source

import eu.depau.etchdroid.catalog.OsImage
import java.io.File
import java.io.IOException
import java.security.MessageDigest

class ImagePreparation(
    private val cacheDirectory: File,
    private val downloader: ImageDownload = ImageDownloader(),
) {
    fun prepare(
        image: OsImage,
        onProgress: (DownloadProgress) -> Unit = {},
    ): DownloadedImageSource {
        require(image.isSecureDownload) { "Image URL must use HTTPS" }
        val compression = compressionFor(image.url.path.orEmpty())
        val suffix = when (compression) {
            ImageCompression.RAW -> ".img"
            ImageCompression.GZIP -> ".img.gz"
            ImageCompression.ZIP -> ".zip"
            ImageCompression.XZ -> ".img.xz"
        }
        val cached = File(cacheDirectory, "${image.extractSha256}$suffix")
        if (!isReusable(cached, image)) {
            downloader.download(
                image.url,
                cached,
                image.downloadSize,
                image.downloadSha256,
                onProgress,
            )
        }
        return DownloadedImageSource(
            cached,
            image.name,
            image.extractSize,
            compression,
            image.extractSha256,
        )
    }

    private fun isReusable(file: File, image: OsImage): Boolean {
        if (!file.isFile || file.length() != image.downloadSize) return false
        val expectedHash = image.downloadSha256 ?: return true
        val digest = MessageDigest.getInstance("SHA-256")
        file.inputStream().buffered().use { input ->
            val buffer = ByteArray(128 * 1024)
            while (true) {
                val read = input.read(buffer)
                if (read == -1) break
                digest.update(buffer, 0, read)
            }
        }
        val actual = digest.digest().joinToString("") { "%02x".format(it) }
        return actual.equals(expectedHash, ignoreCase = true)
    }

    private fun compressionFor(path: String): ImageCompression = when {
        path.endsWith(".zip", ignoreCase = true) -> ImageCompression.ZIP
        path.endsWith(".xz", ignoreCase = true) -> ImageCompression.XZ
        path.endsWith(".gz", ignoreCase = true) -> ImageCompression.GZIP
        path.endsWith(".img", ignoreCase = true) || path.endsWith(".wic", ignoreCase = true) ->
            ImageCompression.RAW
        path.endsWith(".zst", ignoreCase = true) -> throw IOException("Zstandard images are not supported yet")
        else -> throw IOException("Unsupported image compression")
    }
}
