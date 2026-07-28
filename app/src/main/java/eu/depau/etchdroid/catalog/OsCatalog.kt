package eu.depau.etchdroid.catalog

import org.json.JSONArray
import org.json.JSONObject
import java.net.URI

enum class InitFormat(val manifestValue: String?) {
    NONE("none"),
    SYSTEMD("systemd"),
    CLOUD_INIT("cloudinit"),
    CLOUD_INIT_RPI("cloudinit-rpi"),
    RPI_PRESEED("rpi-preseed"),
    UNSUPPORTED(null);

    companion object {
        fun fromManifest(value: String?): InitFormat = when (value) {
            null, "", "none" -> NONE
            else -> entries.firstOrNull { it.manifestValue == value } ?: UNSUPPORTED
        }
    }
}

data class PiDevice(
    val name: String,
    val description: String,
    val tags: Set<String>,
    val icon: URI? = null,
)

data class OsCatalog(
    val items: List<CatalogItem>,
    val devices: List<PiDevice> = emptyList(),
)

sealed interface CatalogItem {
    val name: String
    val description: String
    val icon: URI?
}

data class OsImage(
    override val name: String,
    override val description: String,
    override val icon: URI?,
    val url: URI,
    val extractSize: Long,
    val extractSha256: String,
    val downloadSize: Long,
    val downloadSha256: String?,
    val releaseDate: String,
    val devices: Set<String>,
    val architecture: String?,
    val capabilities: Set<String>,
    val initFormat: InitFormat,
) : CatalogItem {
    val isSecureDownload: Boolean get() = url.scheme.equals("https", ignoreCase = true)
    val supportsCustomization: Boolean get() = initFormat !in setOf(InitFormat.NONE, InitFormat.UNSUPPORTED)
}

data class OsCategory(
    override val name: String,
    override val description: String,
    override val icon: URI?,
    val items: List<CatalogItem>,
    val subitemsUrl: URI?,
) : CatalogItem

data class UnsupportedCatalogImage(
    override val name: String,
    override val description: String,
    override val icon: URI?,
    val reason: String,
) : CatalogItem

object OsCatalogParser {
    private val SHA256 = Regex("^[0-9a-fA-F]{64}$")

    fun parse(json: String, baseUri: URI? = null): OsCatalog {
        val root = JSONObject(json)
        val list = root.requireArray("os_list")
        val devicesJson = root.optJSONObject("imager")?.optJSONArray("devices")
        val devices = devicesJson?.let { array ->
            (0 until array.length()).map { index ->
                val device = array.getJSONObject(index)
                PiDevice(
                    device.requireNonBlankString("name"),
                    device.requireNonBlankString("description"),
                    device.stringSet("tags"),
                    device.optionalUri("icon", baseUri),
                )
            }
        }.orEmpty()
        return OsCatalog(
            (0 until list.length()).map { parseItem(list.getJSONObject(it), baseUri) },
            devices,
        )
    }

    private fun parseItem(json: JSONObject, baseUri: URI?): CatalogItem {
        val name = json.requireNonBlankString("name")
        val description = json.requireNonBlankString("description")
        val icon = json.optionalUri("icon", baseUri)
        val imageUrl = json.optionalString("url")
        val subitems = json.optJSONArray("subitems")
        val subitemsUrl = json.optionalUri("subitems_url", baseUri)

        val variants = listOf(imageUrl != null, subitems != null, subitemsUrl != null).count { it }
        require(variants == 1) { "Catalog item '$name' must contain exactly one payload" }

        if (imageUrl != null) {
            val extractHash = json.optionalString("extract_sha256")
                ?: return UnsupportedCatalogImage(
                    name,
                    description,
                    icon,
                    "This recovery image does not provide an extracted checksum",
                )
            require(SHA256.matches(extractHash)) { "Invalid extracted SHA-256 for '$name'" }
            val downloadHash = json.optionalString("image_download_sha256")
            require(downloadHash == null || SHA256.matches(downloadHash)) {
                "Invalid download SHA-256 for '$name'"
            }
            return OsImage(
                name,
                description,
                icon,
                resolveUri(imageUrl, baseUri),
                json.requirePositiveLong("extract_size"),
                extractHash.lowercase(),
                json.requirePositiveLong("image_download_size"),
                downloadHash?.lowercase(),
                json.requireNonBlankString("release_date"),
                json.stringSet("devices"),
                json.optionalString("architecture"),
                json.stringSet("capabilities"),
                InitFormat.fromManifest(json.optionalString("init_format")),
            )
        }

        val children = subitems?.let { array ->
            (0 until array.length()).map { parseItem(array.getJSONObject(it), baseUri) }
        }.orEmpty()
        return OsCategory(name, description, icon, children, subitemsUrl)
    }

    private fun JSONObject.requireArray(key: String): JSONArray =
        requireNotNull(optJSONArray(key)) { "Missing array '$key'" }

    private fun JSONObject.requireNonBlankString(key: String): String =
        requireNotNull(optionalString(key)) { "Missing string '$key'" }

    private fun JSONObject.optionalString(key: String): String? =
        if (!has(key) || isNull(key)) null else getString(key).trim().ifEmpty { null }

    private fun JSONObject.optionalUri(key: String, baseUri: URI?): URI? =
        optionalString(key)?.let { resolveUri(it, baseUri) }

    private fun resolveUri(value: String, baseUri: URI?): URI =
        baseUri?.resolve(value) ?: URI.create(value)

    private fun JSONObject.requirePositiveLong(key: String): Long {
        require(has(key) && !isNull(key)) { "Missing number '$key'" }
        return getLong(key).also { require(it > 0) { "'$key' must be positive" } }
    }

    private fun JSONObject.stringSet(key: String): Set<String> {
        val array = optJSONArray(key) ?: return emptySet()
        return (0 until array.length()).map { array.getString(it).trim() }
            .onEach { require(it.isNotEmpty()) { "Empty value in '$key'" } }
            .toSet()
    }
}
