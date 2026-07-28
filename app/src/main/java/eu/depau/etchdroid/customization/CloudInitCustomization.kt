package eu.depau.etchdroid.customization

import eu.depau.etchdroid.massstorage.fat.Fat32RootFileWriter
import java.util.UUID

data class CloudInitCustomizationArtifacts(
    val userData: ByteArray,
    val networkConfig: ByteArray?,
    val wifiCountry: String?,
)

object CloudInitCustomizationGenerator {
    fun generate(settings: SystemdCustomizationSettings): CloudInitCustomizationArtifacts {
        val base = SystemdCustomizationGenerator.validate(settings)
        val userData = buildString {
            appendLine("#cloud-config")
            appendLine("manage_resolv_conf: false")
            if (base.hostname != null) {
                appendLine("hostname: ${base.hostname}")
                appendLine("manage_etc_hosts: true")
            }
            if (base.timezone != null) appendLine("timezone: ${base.timezone}")
            if (base.locale != null) appendLine("locale: ${base.locale}")
            if (base.keyboard != null) {
                appendLine("keyboard:")
                appendLine("  model: pc105")
                appendLine("  layout: ${yamlQuote(base.keyboard)}")
            }
            val hasCredentials = base.username != null && base.passwordHash != null
            val hasKeys = settings.sshEnabled && base.sshKeys.isNotEmpty()
            if (hasCredentials || hasKeys) {
                appendLine("user:")
                appendLine("  name: ${base.username ?: "pi"}")
                appendLine("  shell: /bin/bash")
                if (base.passwordHash != null) {
                    appendLine("  lock_passwd: false")
                    appendLine("  passwd: ${yamlQuote(base.passwordHash)}")
                } else {
                    appendLine("  lock_passwd: true")
                }
                if (hasKeys) {
                    appendLine("  ssh_authorized_keys:")
                    base.sshKeys.forEach { appendLine("    - ${yamlQuote(it)}") }
                }
                if (settings.passwordlessSudo) {
                    appendLine("  sudo: ALL=(ALL) NOPASSWD:ALL")
                }
            }
            if (settings.sshEnabled) {
                appendLine("ssh_pwauth: ${settings.sshPasswordAuthentication}")
                appendLine("runcmd:")
                appendLine("  - [ systemctl, enable, --now, ssh ]")
            }
            if (
                settings.enableUsbGadget || settings.enableI2c || settings.enableSpi ||
                settings.enableOneWire || settings.enableSerialConsole || settings.enableSerialHardware
            ) {
                appendLine("rpi:")
                if (settings.enableUsbGadget) appendLine("  enable_usb_gadget: true")
                if (
                    settings.enableI2c || settings.enableSpi || settings.enableOneWire ||
                    settings.enableSerialConsole || settings.enableSerialHardware
                ) {
                    appendLine("  interfaces:")
                    if (settings.enableI2c) appendLine("    i2c: true")
                    if (settings.enableSpi) appendLine("    spi: true")
                    if (settings.enableOneWire) appendLine("    onewire: true")
                    if (settings.enableSerialConsole || settings.enableSerialHardware) {
                        appendLine("    serial:")
                        appendLine("      console: ${settings.enableSerialConsole}")
                        appendLine("      hardware: ${settings.enableSerialHardware}")
                    }
                }
            }
        }.toByteArray()

        val network = base.wifiSsid?.let { ssid ->
            buildString {
                appendLine("network:")
                appendLine("  version: 2")
                appendLine("  ethernets:")
                appendLine("    eth0:")
                appendLine("      dhcp4: true")
                appendLine("      dhcp6: true")
                appendLine("      optional: true")
                appendLine("  wifis:")
                appendLine("    wlan0:")
                appendLine("      dhcp4: true")
                if (base.wifiCountry != null) {
                    appendLine("      regulatory-domain: ${yamlQuote(base.wifiCountry)}")
                }
                appendLine("      access-points:")
                appendLine("        ${yamlQuote(ssid)}:")
                if (settings.wifiHidden) appendLine("          hidden: true")
                if (base.wifiPsk == null) {
                    appendLine("          auth:")
                    appendLine("            key-management: none")
                } else {
                    appendLine("          password: ${yamlQuote(base.wifiPsk)}")
                }
                appendLine("      optional: true")
            }.toByteArray()
        }
        return CloudInitCustomizationArtifacts(userData, network, base.wifiCountry)
    }

    private fun yamlQuote(value: String): String = buildString {
        append('"')
        value.forEach { character ->
            when (character) {
                '\\' -> append("\\\\")
                '"' -> append("\\\"")
                '\n' -> append("\\n")
                '\r' -> append("\\r")
                '\t' -> append("\\t")
                else -> if (character.code < 0x20) append("\\x%02x".format(character.code)) else append(character)
            }
        }
        append('"')
    }
}

class CloudInitCustomizationApplier(private val files: Fat32RootFileWriter) {
    fun apply(artifacts: CloudInitCustomizationArtifacts) {
        val instanceId = "etchdroid-${UUID.randomUUID()}"
        files.putFile("meta-data", "instance-id: $instanceId\n".toByteArray())
        files.putFile("user-data", artifacts.userData)
        artifacts.networkConfig?.let { files.putFile("network-config", it) }
        val original = files.readFile("cmdline.txt").toString(Charsets.UTF_8).trim()
        require('\n' !in original && '\r' !in original) { "cmdline.txt must contain one line" }
        val country = artifacts.wifiCountry?.let { " cfg80211.ieee80211_regdom=$it" }.orEmpty()
        files.putFile("cmdline.txt", "$original$country ds=nocloud;i=$instanceId".toByteArray())
    }
}
