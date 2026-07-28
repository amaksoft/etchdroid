package eu.depau.etchdroid.source

import android.content.Context
import android.net.Uri
import eu.depau.etchdroid.utils.ktexts.getFileName
import eu.depau.etchdroid.utils.ktexts.getFileSize
import java.io.InputStream

/** A sized image payload that can be reopened for writing and verification. */
interface ImageSource {
    val displayName: String
    val size: Long
    val expectedSha256: String? get() = null

    fun openStream(): InputStream

    fun openVerifiedStream(): InputStream = openStream().let { stream ->
        expectedSha256?.let { VerifyingInputStream(stream, size, it) } ?: stream
    }
}

class ContentUriImageSource(
    private val context: Context,
    private val uri: Uri,
) : ImageSource {
    override val displayName: String by lazy { uri.getFileName(context) ?: "Unknown file" }
    override val size: Long by lazy { uri.getFileSize(context) }

    override fun openStream(): InputStream =
        requireNotNull(context.contentResolver.openInputStream(uri)) {
            "Content resolver returned no stream for $uri"
        }
}
