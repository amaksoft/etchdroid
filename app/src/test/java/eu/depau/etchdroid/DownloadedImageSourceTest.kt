package eu.depau.etchdroid

import eu.depau.etchdroid.source.DownloadedImageSource
import eu.depau.etchdroid.source.ImageCompression
import org.junit.jupiter.api.Assertions.assertArrayEquals
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.io.File
import java.io.FileOutputStream
import java.security.MessageDigest
import java.util.zip.GZIPOutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

class DownloadedImageSourceTest {
    @TempDir
    lateinit var directory: File

    @Test
    fun gzipSourceCanBeReopenedForVerification() {
        val payload = ByteArray(4096) { it.toByte() }
        val file = File(directory, "image.img.gz")
        GZIPOutputStream(FileOutputStream(file)).use { it.write(payload) }
        val source = DownloadedImageSource(file, file.name, payload.size.toLong(), ImageCompression.GZIP, payload.sha256())

        assertArrayEquals(payload, source.openVerifiedStream().use { it.readBytes() })
        assertArrayEquals(payload, source.openVerifiedStream().use { it.readBytes() })
    }

    @Test
    fun zipSourceSkipsDirectoryEntry() {
        val payload = "image bytes".toByteArray()
        val file = File(directory, "image.zip")
        ZipOutputStream(FileOutputStream(file)).use { zip ->
            zip.putNextEntry(ZipEntry("folder/")); zip.closeEntry()
            zip.putNextEntry(ZipEntry("folder/image.img")); zip.write(payload); zip.closeEntry()
        }
        val source = DownloadedImageSource(file, file.name, payload.size.toLong(), ImageCompression.ZIP, payload.sha256())

        assertArrayEquals(payload, source.openStream().use { it.readBytes() })
    }

    private fun ByteArray.sha256() = MessageDigest.getInstance("SHA-256")
        .digest(this).joinToString("") { "%02x".format(it) }
}
