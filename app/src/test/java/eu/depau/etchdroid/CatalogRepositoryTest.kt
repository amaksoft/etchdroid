package eu.depau.etchdroid

import eu.depau.etchdroid.catalog.CatalogRepository
import eu.depau.etchdroid.catalog.CatalogResponse
import eu.depau.etchdroid.catalog.CatalogSource
import eu.depau.etchdroid.catalog.CatalogTransport
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import org.junit.jupiter.api.extension.ExtendWith
import org.junit.jupiter.api.io.TempDir
import org.robolectric.annotation.Config
import tech.apter.junit.jupiter.robolectric.RobolectricExtension
import java.io.File
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URI

@ExtendWith(RobolectricExtension::class)
@Config(application = EtchDroidApplication::class)
class CatalogRepositoryTest {
    @TempDir
    lateinit var cache: File

    @Test
    fun cachesValidNetworkResponseAndUsesEtag() {
        var receivedEtag: String? = null
        val transport = CatalogTransport { request ->
            receivedEtag = request.etag
            if (request.etag == null) CatalogResponse(200, manifest().toByteArray(), "v1")
            else CatalogResponse(HttpURLConnection.HTTP_NOT_MODIFIED)
        }
        val repository = CatalogRepository(cache, transport)

        assertEquals(CatalogSource.NETWORK, repository.load(URL).source)
        assertEquals(CatalogSource.CACHE_NOT_MODIFIED, repository.load(URL).source)
        assertEquals("v1", receivedEtag)
    }

    @Test
    fun fallsBackToLastValidCatalog() {
        var fail = false
        val repository = CatalogRepository(cache, CatalogTransport {
            if (fail) throw IOException("offline")
            CatalogResponse(200, manifest().toByteArray(), "v1")
        })
        repository.load(URL)
        fail = true

        assertEquals(CatalogSource.STALE_CACHE, repository.load(URL).source)
    }

    @Test
    fun doesNotReplaceCacheWithInvalidManifest() {
        var body = manifest()
        val repository = CatalogRepository(cache, CatalogTransport {
            CatalogResponse(200, body.toByteArray())
        })
        repository.load(URL)
        body = "{not-json}"

        assertEquals(CatalogSource.STALE_CACHE, repository.load(URL).source)
    }

    @Test
    fun rejectsCleartextCatalog() {
        assertThrows<IllegalArgumentException> {
            CatalogRepository(cache, CatalogTransport { error("unused") })
                .load(URI.create("http://example.com/catalog.json"))
        }
    }

    private fun manifest() = """
        {"os_list":[{
          "name":"Test OS","description":"Image","url":"https://example.com/os.img.xz",
          "extract_size":1024,"extract_sha256":"${"a".repeat(64)}",
          "image_download_size":512,"release_date":"2026-07-01"
        }]}
    """.trimIndent()

    private companion object {
        val URL: URI = URI.create("https://example.com/catalog.json")
    }
}
