package eu.depau.etchdroid

import eu.depau.etchdroid.customization.SystemdCustomizationApplier
import eu.depau.etchdroid.customization.SystemdCustomizationGenerator
import eu.depau.etchdroid.customization.SystemdCustomizationSettings
import eu.depau.etchdroid.customization.Sha256Crypt
import eu.depau.etchdroid.customization.CloudInitCustomizationGenerator
import eu.depau.etchdroid.massstorage.fat.Fat32RootFileWriter
import eu.depau.etchdroid.massstorage.fat.FatType
import eu.depau.etchdroid.massstorage.fat.FatVolume
import eu.depau.etchdroid.massstorage.partition.ByteRangeAccess
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import java.nio.ByteBuffer
import java.nio.ByteOrder

class SystemdCustomizationTest {
    @Test
    fun sha256CryptMatchesOpenSslVector() {
        assertEquals(
            "\$5\$salt\$Gcm6FsVtF/Qa77ZKD.iwsJlCVPY0XSMgLJL0Hnww/c1",
            Sha256Crypt.hash("password".toByteArray(), "salt"),
        )
    }

    @Test
    fun derivesKnownWpaPskVector() {
        assertEquals(
            "f42c6fc52df0ebef9ebb4b90b38a5f902e83fe1b135a70e23aed762e9710a12e",
            SystemdCustomizationGenerator.deriveWifiPsk("IEEE", "password"),
        )
    }

    @Test
    fun generatesCoreFirstBootSettings() {
        val artifacts = SystemdCustomizationGenerator.generate(
            SystemdCustomizationSettings(
                hostname = "pi-kitchen",
                username = "operator",
                passwordHash = "\$5\$salt\$hash",
                sshEnabled = true,
                sshAuthorizedKeys = listOf("ssh-ed25519 AAAAC3NzaC1lZDI1NTE5AAAAITest test@example"),
                wifiSsid = "Home WiFi",
                wifiPassword = "password123",
                wifiCountry = "gb",
                timezone = "Europe/London",
                keyboardLayout = "gb",
            )
        )
        val script = artifacts.firstRunScript.toString(Charsets.UTF_8)

        assertTrue(script.startsWith("#!/bin/sh\n"))
        assertTrue("set_hostname 'pi-kitchen'" in script)
        assertTrue("authorized_keys" in script)
        assertTrue("country=GB" in script)
        assertTrue("rm -f /boot/firstrun.sh" in script)
        assertTrue("cfg80211.ieee80211_regdom=GB" in artifacts.cmdlineArguments)
    }

    @Test
    fun rejectsShellInjectionInHostname() {
        assertThrows<IllegalArgumentException> {
            SystemdCustomizationGenerator.generate(SystemdCustomizationSettings(hostname = "pi;reboot"))
        }
    }

    @Test
    fun generatesCloudInitRpiArtifacts() {
        val artifacts = CloudInitCustomizationGenerator.generate(
            SystemdCustomizationSettings(
                hostname = "cloud-pi",
                username = "operator",
                passwordHash = Sha256Crypt.hash("secret".toByteArray(), "testsalt"),
                sshEnabled = true,
                wifiSsid = "Test WiFi",
                wifiPassword = "password123",
                wifiCountry = "GB",
                passwordlessSudo = true,
                enableUsbGadget = true,
                enableI2c = true,
                enableSpi = true,
                enableOneWire = true,
                enableSerialConsole = true,
                enableSerialHardware = true,
            )
        )
        val userData = artifacts.userData.toString(Charsets.UTF_8)
        val network = requireNotNull(artifacts.networkConfig).toString(Charsets.UTF_8)
        assertTrue(userData.startsWith("#cloud-config"))
        assertTrue("hostname: cloud-pi" in userData)
        assertTrue("systemctl, enable, --now, ssh" in userData)
        assertTrue("Test WiFi" in network)
        assertTrue("regulatory-domain: \"GB\"" in network)
        assertTrue("  sudo: ALL=(ALL) NOPASSWD:ALL" in userData)
        assertTrue("rpi:" in userData)
        assertTrue("  enable_usb_gadget: true" in userData)
        assertTrue("    i2c: true" in userData)
        assertTrue("    spi: true" in userData)
        assertTrue("    onewire: true" in userData)
        assertTrue("      console: true" in userData)
        assertTrue("      hardware: true" in userData)
    }

    @Test
    fun appliesArtifactsToFatRoot() {
        val volume = FatVolume(FatType.FAT32, 512, 1, 1, 2, 2, 100, 0, 2)
        val disk = ByteArray(100 * 512)
        val access = disk.access()
        putFatEntry(disk, volume, 0, 2, 0x0fff_ffff)
        putFatEntry(disk, volume, 1, 2, 0x0fff_ffff)
        val files = Fat32RootFileWriter(access, volume)
        files.putFile("CMDLINE.TXT", "console=serial0 rootwait\n".toByteArray())
        val artifacts = SystemdCustomizationGenerator.generate(
            SystemdCustomizationSettings(hostname = "test-pi")
        )

        SystemdCustomizationApplier(files).apply(artifacts)

        val cmdline = files.readFile("CMDLINE.TXT").toString(Charsets.UTF_8)
        assertTrue(cmdline.startsWith("console=serial0 rootwait"))
        assertTrue("systemd.run=/boot/firstrun.sh" in cmdline)
        assertTrue(files.readFile("FIRSTRUN.SH").toString(Charsets.UTF_8).startsWith("#!/bin/sh"))
    }

    private fun ByteArray.access() = object : ByteRangeAccess {
        override fun read(offset: Long, length: Int) = copyOfRange(offset.toInt(), offset.toInt() + length)
        override fun write(offset: Long, bytes: ByteArray) {
            bytes.copyInto(this@access, offset.toInt())
        }
    }

    private fun putFatEntry(disk: ByteArray, volume: FatVolume, fat: Int, cluster: Int, value: Int) {
        val offset = ((volume.firstFatSector + fat * volume.sectorsPerFat) * 512 + cluster * 4).toInt()
        ByteBuffer.wrap(disk, offset, 4).order(ByteOrder.LITTLE_ENDIAN).putInt(value)
    }
}
