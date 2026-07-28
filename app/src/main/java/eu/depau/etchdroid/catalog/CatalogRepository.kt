package eu.depau.etchdroid.catalog

import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URI
import javax.net.ssl.HttpsURLConnection

data class CatalogRequest(val uri: URI, val etag: String? = null)

data class CatalogResponse(
    val statusCode: Int,
    val body: ByteArray = ByteArray(0),
    val etag: String? = null,
)

fun interface CatalogTransport {
    fun execute(request: CatalogRequest): CatalogResponse
}

class HttpsCatalogTransport(
    private val connectTimeoutMs: Int = 15_000,
    private val readTimeoutMs: Int = 30_000,
    private val maxResponseBytes: Int = 8 * 1024 * 1024,
) : CatalogTransport {
    override fun execute(request: CatalogRequest): CatalogResponse {
        require(request.uri.scheme.equals("https", ignoreCase = true)) { "Catalog URL must use HTTPS" }
        var uri = request.uri
        repeat(MAX_REDIRECTS + 1) redirectLoop@{ redirectCount ->
            val connection = uri.toURL().openConnection() as? HttpsURLConnection
                ?: throw IOException("Catalog URL did not open an HTTPS connection")
            try {
            with(connection) {
            instanceFollowRedirects = false
            connectTimeout = connectTimeoutMs
            readTimeout = readTimeoutMs
            requestMethod = "GET"
            setRequestProperty("Accept", "application/json")
            setRequestProperty("User-Agent", "EtchDroid/${eu.depau.etchdroid.BuildConfig.VERSION_NAME}")
            request.etag?.let { setRequestProperty("If-None-Match", it) }

            val status = responseCode
            if (status in 300..399) {
                if (redirectCount == MAX_REDIRECTS) throw IOException("Too many catalog redirects")
                val location = getHeaderField("Location")
                    ?: throw IOException("Catalog redirect has no location")
                uri = uri.resolve(location)
                if (!uri.scheme.equals("https", ignoreCase = true)) {
                    throw IOException("Catalog redirect must use HTTPS")
                }
                return@redirectLoop
            }
            val body = when (status) {
                HttpURLConnection.HTTP_OK -> inputStream.use { input ->
                    val output = java.io.ByteArrayOutputStream()
                    val buffer = ByteArray(16 * 1024)
                    var total = 0
                    while (true) {
                        val read = input.read(buffer)
                        if (read == -1) break
                        total += read
                        if (total > maxResponseBytes) throw IOException("Catalog response is too large")
                        output.write(buffer, 0, read)
                    }
                    output.toByteArray()
                }
                HttpURLConnection.HTTP_NOT_MODIFIED -> ByteArray(0)
                else -> throw IOException("Catalog request failed with HTTP $status")
            }
            return CatalogResponse(status, body, getHeaderField("ETag"))
            }
            } finally {
                connection.disconnect()
            }
        }
        throw IOException("Too many catalog redirects")
    }

    private companion object { const val MAX_REDIRECTS = 5 }
}

enum class CatalogSource { NETWORK, CACHE_NOT_MODIFIED, STALE_CACHE }

data class CatalogLoadResult(val catalog: OsCatalog, val source: CatalogSource)

class CatalogRepository(
    cacheDirectory: File,
    private val transport: CatalogTransport = HttpsCatalogTransport(),
) {
    private val manifestFile = File(cacheDirectory, "os-catalog.json")
    private val etagFile = File(cacheDirectory, "os-catalog.etag")

    fun load(uri: URI): CatalogLoadResult {
        require(uri.scheme.equals("https", ignoreCase = true)) { "Catalog URL must use HTTPS" }
        val cachedBody = manifestFile.takeIf(File::isFile)?.readBytes()
        val cachedEtag = etagFile.takeIf(File::isFile)?.readText()?.trim()?.ifEmpty { null }
        try {
            val response = transport.execute(CatalogRequest(uri, cachedEtag))
            return when (response.statusCode) {
                HttpURLConnection.HTTP_OK -> {
                    val text = response.body.toString(Charsets.UTF_8)
                    val catalog = OsCatalogParser.parse(text, uri)
                    writeAtomically(manifestFile, response.body)
                    if (response.etag != null) writeAtomically(etagFile, response.etag.toByteArray())
                    else etagFile.delete()
                    CatalogLoadResult(catalog, CatalogSource.NETWORK)
                }
                HttpURLConnection.HTTP_NOT_MODIFIED -> {
                    requireNotNull(cachedBody) { "Server returned 304 without a cached catalog" }
                    CatalogLoadResult(
                        OsCatalogParser.parse(cachedBody.toString(Charsets.UTF_8), uri),
                        CatalogSource.CACHE_NOT_MODIFIED,
                    )
                }
                else -> throw IOException("Unexpected catalog response ${response.statusCode}")
            }
        } catch (failure: Exception) {
            if (cachedBody == null) throw failure
            return CatalogLoadResult(
                OsCatalogParser.parse(cachedBody.toString(Charsets.UTF_8), uri),
                CatalogSource.STALE_CACHE,
            )
        }
    }

    private fun writeAtomically(destination: File, bytes: ByteArray) {
        destination.parentFile?.let { parent ->
            if (!parent.isDirectory && !parent.mkdirs()) throw IOException("Cannot create catalog cache")
        }
        val temporary = File(destination.parentFile, "${destination.name}.tmp")
        FileOutputStream(temporary).use { output ->
            output.write(bytes)
            output.fd.sync()
        }
        if (!temporary.renameTo(destination)) {
            temporary.delete()
            throw IOException("Cannot replace catalog cache")
        }
    }
}
