package eu.depau.etchdroid

import eu.depau.etchdroid.catalog.InitFormat
import eu.depau.etchdroid.catalog.OsImage
import eu.depau.etchdroid.source.ImageDownload
import eu.depau.etchdroid.source.ImagePreparation
import org.junit.jupiter.api.Assertions.assertArrayEquals
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.io.File
import java.io.FileOutputStream
import java.net.URI
import java.security.MessageDigest
import java.util.zip.GZIPOutputStream

class ImagePreparationTest {
    @TempDir
    lateinit var cache: File

    @Test
    fun downloadsAndReopensVerifiedGzipImage() {
        val payload = ByteArray(2048) { it.toByte() }
        val compressed = gzip(payload)
        var downloads = 0
        val download = ImageDownload { _, destination, expectedSize, _, progress ->
            downloads++
            assertEquals(compressed.size.toLong(), expectedSize)
            destination.parentFile!!.mkdirs()
            destination.writeBytes(compressed)
            progress(eu.depau.etchdroid.source.DownloadProgress(compressed.size.toLong(), expectedSize))
            destination
        }
        val image = image(compressed, payload)
        val preparation = ImagePreparation(cache, download)

        val source = preparation.prepare(image)
        assertArrayEquals(payload, source.openVerifiedStream().use { it.readBytes() })
        preparation.prepare(image)
        assertEquals(1, downloads)
    }

    private fun image(compressed: ByteArray, payload: ByteArray) = OsImage(
        "Test OS", "Test", null, URI.create("https://example.com/image.img.gz"),
        payload.size.toLong(), payload.sha256(), compressed.size.toLong(), compressed.sha256(),
        "2026-07-01", emptySet(), null, emptySet(), InitFormat.NONE,
    )

    private fun gzip(payload: ByteArray): ByteArray {
        val file = File(cache, "fixture.gz")
        GZIPOutputStream(FileOutputStream(file)).use { it.write(payload) }
        return file.readBytes().also { file.delete() }
    }

    private fun ByteArray.sha256() = MessageDigest.getInstance("SHA-256")
        .digest(this).joinToString("") { "%02x".format(it) }
}
