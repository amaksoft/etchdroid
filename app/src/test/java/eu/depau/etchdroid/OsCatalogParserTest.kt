package eu.depau.etchdroid

import eu.depau.etchdroid.catalog.InitFormat
import eu.depau.etchdroid.catalog.OsCatalogParser
import eu.depau.etchdroid.catalog.OsCategory
import eu.depau.etchdroid.catalog.OsImage
import eu.depau.etchdroid.catalog.UnsupportedCatalogImage
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import org.junit.jupiter.api.extension.ExtendWith
import org.robolectric.annotation.Config
import tech.apter.junit.jupiter.robolectric.RobolectricExtension

@ExtendWith(RobolectricExtension::class)
@Config(application = EtchDroidApplication::class)
class OsCatalogParserTest {
    @Test
    fun parsesNestedImageAndCustomizationMetadata() {
        val catalog = OsCatalogParser.parse(manifest(initFormat = "cloudinit-rpi"))
        val category = catalog.items.single() as OsCategory
        val image = category.items.single() as OsImage

        assertEquals("Raspberry Pi OS", image.name)
        assertEquals(4_294_967_296L, image.extractSize)
        assertEquals(setOf("pi4", "pi5"), image.devices)
        assertEquals(InitFormat.CLOUD_INIT_RPI, image.initFormat)
        assertTrue(image.supportsCustomization)
        assertTrue(image.isSecureDownload)
    }

    @Test
    fun unknownInitFormatIsNeverCustomized() {
        val image = ((OsCatalogParser.parse(manifest("future-format")).items.single() as OsCategory)
            .items.single() as OsImage)
        assertEquals(InitFormat.UNSUPPORTED, image.initFormat)
        assertFalse(image.supportsCustomization)
    }

    @Test
    fun parsesSelectableDevices() {
        val json = manifest("systemd").replace(
            "{\n  \"os_list\"",
            "{\n  \"imager\": {\"devices\": [{\"name\":\"Raspberry Pi 5\",\"description\":\"Pi 5\",\"tags\":[\"pi5\"]}]},\n  \"os_list\"",
        )
        val device = OsCatalogParser.parse(json).devices.single()
        assertEquals("Raspberry Pi 5", device.name)
        assertEquals(setOf("pi5"), device.tags)
    }

    @Test
    fun acceptsEmptyDeviceTagsAndDisablesUnverifiedRecoveryImage() {
        val json = """
            {
              "imager": {"devices": [{"name":"Unknown board","description":"Other","tags":[]}]},
              "os_list": [{
                "name":"SD Card Boot","description":"EEPROM recovery",
                "url":"https://example.com/recovery.zip","extract_size":270532608,
                "image_download_size":1000,"release_date":"2026-05-11"
              }]
            }
        """.trimIndent()

        val catalog = OsCatalogParser.parse(json)

        assertTrue(catalog.devices.single().tags.isEmpty())
        assertTrue(catalog.items.single() is UnsupportedCatalogImage)
    }

    @Test
    fun rejectsInvalidExtractHash() {
        assertThrows<IllegalArgumentException> {
            OsCatalogParser.parse(manifest("systemd").replace("a".repeat(64), "bad-hash"))
        }
    }

    private fun manifest(initFormat: String) = """
        {
          "os_list": [{
            "name": "Raspberry Pi OS (other)",
            "description": "Other images",
            "subitems": [{
              "name": "Raspberry Pi OS",
              "description": "Test image",
              "icon": "https://example.com/icon.png",
              "url": "https://example.com/image.img.xz",
              "extract_size": 4294967296,
              "extract_sha256": "${"a".repeat(64)}",
              "image_download_size": 1073741824,
              "image_download_sha256": "${"b".repeat(64)}",
              "release_date": "2026-07-01",
              "devices": ["pi4", "pi5"],
              "capabilities": ["i2c", "spi"],
              "architecture": "armv8",
              "init_format": "$initFormat"
            }]
          }]
        }
    """.trimIndent()
}
