package eu.depau.etchdroid.source

import android.os.Parcelable
import kotlinx.parcelize.Parcelize
import org.tukaani.xz.XZInputStream
import java.io.BufferedInputStream
import java.io.File
import java.io.FileInputStream
import java.io.FilterInputStream
import java.io.IOException
import java.io.InputStream
import java.util.zip.GZIPInputStream
import java.util.zip.ZipInputStream

enum class ImageCompression { RAW, GZIP, ZIP, XZ }

@Parcelize
data class SystemdCustomizationPayload(
    val firstRunScript: ByteArray,
    val cmdlineArguments: String,
) : Parcelable

@Parcelize
data class CloudInitCustomizationPayload(
    val userData: ByteArray,
    val networkConfig: ByteArray?,
    val wifiCountry: String?,
) : Parcelable

@Parcelize
data class DownloadedImageDescriptor(
    val filePath: String,
    val displayName: String,
    val extractedSize: Long,
    val compression: ImageCompression,
    val extractedSha256: String,
    val systemdCustomization: SystemdCustomizationPayload? = null,
    val cloudInitCustomization: CloudInitCustomizationPayload? = null,
) : Parcelable {
    fun openSource(): DownloadedImageSource = DownloadedImageSource(
        File(filePath), displayName, extractedSize, compression, extractedSha256,
    )
}

class DownloadedImageSource(
    private val file: File,
    override val displayName: String,
    override val size: Long,
    private val compression: ImageCompression,
    override val expectedSha256: String,
) : ImageSource {
    init {
        require(file.isFile) { "Downloaded image does not exist" }
        require(size > 0) { "Extracted image size must be positive" }
        require(expectedSha256.matches(Regex("^[0-9a-fA-F]{64}$"))) { "Invalid extracted SHA-256" }
    }

    fun descriptor(
        systemdCustomization: SystemdCustomizationPayload? = null,
        cloudInitCustomization: CloudInitCustomizationPayload? = null,
    ): DownloadedImageDescriptor = DownloadedImageDescriptor(
        file.absolutePath, displayName, size, compression, expectedSha256,
        systemdCustomization, cloudInitCustomization,
    )

    override fun openStream(): InputStream {
        val input = BufferedInputStream(FileInputStream(file))
        return try {
            when (compression) {
                ImageCompression.RAW -> input
                ImageCompression.GZIP -> GZIPInputStream(input)
                ImageCompression.XZ -> XZInputStream(input)
                ImageCompression.ZIP -> openSingleZipEntry(input)
            }
        } catch (failure: Exception) {
            input.close()
            throw failure
        }
    }

    private fun openSingleZipEntry(input: InputStream): InputStream {
        val zip = ZipInputStream(input)
        var entry = zip.nextEntry
        while (entry?.isDirectory == true) entry = zip.nextEntry
        if (entry == null) {
            zip.close()
            throw IOException("ZIP archive contains no image entry")
        }
        return object : FilterInputStream(zip) {
            override fun close() {
                try {
                    (this.`in` as ZipInputStream).closeEntry()
                } finally {
                    super.close()
                }
            }
        }
    }
}
