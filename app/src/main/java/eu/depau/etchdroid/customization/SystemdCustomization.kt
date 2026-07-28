package eu.depau.etchdroid.customization

import eu.depau.etchdroid.massstorage.fat.Fat32RootFileWriter
import java.nio.charset.StandardCharsets
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.PBEKeySpec
import java.security.SecureRandom

data class SystemdCustomizationSettings(
    val hostname: String? = null,
    val username: String? = null,
    val passwordHash: String? = null,
    val sshEnabled: Boolean = false,
    val sshPasswordAuthentication: Boolean = false,
    val sshAuthorizedKeys: List<String> = emptyList(),
    val wifiSsid: String? = null,
    val wifiPassword: String? = null,
    val wifiHidden: Boolean = false,
    val wifiCountry: String? = null,
    val timezone: String? = null,
    val keyboardLayout: String? = null,
    val locale: String? = null,
    val passwordlessSudo: Boolean = false,
    val enableUsbGadget: Boolean = false,
    val enableI2c: Boolean = false,
    val enableSpi: Boolean = false,
    val enableOneWire: Boolean = false,
    val enableSerialConsole: Boolean = false,
    val enableSerialHardware: Boolean = false,
)

data class SystemdCustomizationArtifacts(
    val firstRunScript: ByteArray,
    val cmdlineArguments: String,
)

data class ValidatedCustomizationSettings(
    val hostname: String?,
    val username: String?,
    val passwordHash: String?,
    val sshKeys: List<String>,
    val wifiSsid: String?,
    val wifiPsk: String?,
    val wifiCountry: String?,
    val timezone: String?,
    val keyboard: String?,
    val locale: String?,
)

object SystemdCustomizationGenerator {
    private val HOSTNAME = Regex("^[A-Za-z0-9](?:[A-Za-z0-9-]{0,61}[A-Za-z0-9])?$")
    private val USERNAME = Regex("^[a-z_][a-z0-9_-]{0,31}$")
    private val COUNTRY = Regex("^[A-Z]{2}$")
    private val TIMEZONE = Regex("^[A-Za-z0-9_+.-]+(?:/[A-Za-z0-9_+.-]+)+$")
    private val KEYBOARD = Regex("^[A-Za-z0-9_-]{1,16}$")
    private val PASSWORD_HASH = Regex("^\\$(?:5|6|y)\\$[^\\r\\n:]+$")
    private val SSH_KEY = Regex("^(?:ssh-(?:rsa|ed25519)|ecdsa-sha2-nistp(?:256|384|521)|sk-(?:ssh-ed25519|ecdsa-sha2-nistp256)@openssh.com) [A-Za-z0-9+/=]+(?: .*)?$")

    fun generate(settings: SystemdCustomizationSettings): SystemdCustomizationArtifacts {
        val validated = validate(settings)
        val (hostname, username, passwordHash, keys, ssid, psk, country, timezone, keyboard, locale) = validated

        val script = buildString {
            appendLine("#!/bin/sh")
            appendLine()
            appendLine("set +e")
            appendLine("FIRSTUSER=\$(getent passwd 1000 | cut -d: -f1)")
            appendLine("FIRSTUSERHOME=\$(getent passwd 1000 | cut -d: -f6)")
            if (hostname != null) {
                appendLine("if [ -x /usr/lib/raspberrypi-sys-mods/imager_custom ]; then")
                appendLine("  /usr/lib/raspberrypi-sys-mods/imager_custom set_hostname ${shellQuote(hostname)}")
                appendLine("else")
                appendLine("  printf '%s\\n' ${shellQuote(hostname)} >/etc/hostname")
                appendLine("fi")
            }
            if (keys.isNotEmpty()) {
                appendLine("install -o \"\$FIRSTUSER\" -m 700 -d \"\$FIRSTUSERHOME/.ssh\"")
                appendLine("cat >\"\$FIRSTUSERHOME/.ssh/authorized_keys\" <<'ETCHDROID_KEYS'")
                keys.forEach(::appendLine)
                appendLine("ETCHDROID_KEYS")
                appendLine("chown \"\$FIRSTUSER:\$FIRSTUSER\" \"\$FIRSTUSERHOME/.ssh/authorized_keys\"")
                appendLine("chmod 600 \"\$FIRSTUSERHOME/.ssh/authorized_keys\"")
            }
            if (settings.sshEnabled || keys.isNotEmpty()) {
                appendLine("systemctl enable ssh")
                appendLine("printf '%s\\n' 'PasswordAuthentication ${if (settings.sshPasswordAuthentication) "yes" else "no"}' >/etc/ssh/sshd_config.d/99-etchdroid.conf")
            }
            if (username != null || passwordHash != null || keys.isNotEmpty()) {
                val effectiveUser = username ?: "pi"
                appendLine("if [ -x /usr/lib/userconf-pi/userconf ]; then")
                appendLine("  /usr/lib/userconf-pi/userconf ${shellQuote(effectiveUser)} ${shellQuote(passwordHash.orEmpty())}")
                appendLine("elif [ -n ${shellQuote(passwordHash.orEmpty())} ]; then")
                appendLine("  printf '%s:%s\\n' \"\$FIRSTUSER\" ${shellQuote(passwordHash.orEmpty())} | chpasswd -e")
                appendLine("fi")
                if (settings.passwordlessSudo) {
                    val effectiveUser = username ?: "pi"
                    appendLine("printf '%s\\n' ${shellQuote("$effectiveUser ALL=(ALL) NOPASSWD:ALL")} >/etc/sudoers.d/010_etchdroid-nopasswd")
                    appendLine("chmod 0440 /etc/sudoers.d/010_etchdroid-nopasswd")
                }
            }
            if (ssid != null) appendWifi(ssid, psk, settings.wifiHidden, country)
            if (timezone != null) appendLine("timedatectl set-timezone ${shellQuote(timezone)}")
            if (keyboard != null) appendLine("raspi-config nonint do_configure_keyboard ${shellQuote(keyboard)}")
            if (locale != null) appendLine("raspi-config nonint do_change_locale ${shellQuote(locale)}")
            appendLine("rm -f /boot/firstrun.sh")
            appendLine("sed -i 's| systemd.run.*||g' /boot/cmdline.txt")
            appendLine("exit 0")
        }.toByteArray(StandardCharsets.UTF_8)

        val countryArg = country?.let { " cfg80211.ieee80211_regdom=$it" }.orEmpty()
        return SystemdCustomizationArtifacts(
            script,
            "$countryArg systemd.run=/boot/firstrun.sh systemd.run_success_action=reboot systemd.unit=kernel-command-line.target",
        )
    }

    fun validate(settings: SystemdCustomizationSettings): ValidatedCustomizationSettings {
        val hostname = settings.hostname?.trim()?.also { require(HOSTNAME.matches(it)) { "Invalid hostname" } }
        val username = settings.username?.trim()?.also { require(USERNAME.matches(it)) { "Invalid username" } }
        val passwordHash = settings.passwordHash?.also { require(PASSWORD_HASH.matches(it)) { "Invalid password hash" } }
        val country = settings.wifiCountry?.uppercase()?.also { require(COUNTRY.matches(it)) { "Invalid Wi-Fi country" } }
        val timezone = settings.timezone?.also { require(TIMEZONE.matches(it)) { "Invalid timezone" } }
        val keyboard = settings.keyboardLayout?.also { require(KEYBOARD.matches(it)) { "Invalid keyboard layout" } }
        val locale = settings.locale?.also {
            require(Regex("^[A-Za-z]{2,3}_[A-Za-z]{2}\\.UTF-8$").matches(it)) { "Invalid locale" }
        }
        val keys = settings.sshAuthorizedKeys.map(String::trim).filter(String::isNotEmpty)
            .onEach { require(SSH_KEY.matches(it) && '\n' !in it && '\r' !in it) { "Invalid SSH public key" } }
        require(username == null || passwordHash != null || keys.isNotEmpty()) {
            "A configured user requires a password or SSH public key"
        }
        val ssid = settings.wifiSsid?.also { require(it.isNotEmpty() && '\u0000' !in it) { "Invalid Wi-Fi SSID" } }
        val psk = when {
            ssid == null || settings.wifiPassword.isNullOrEmpty() -> null
            else -> deriveWifiPsk(ssid, settings.wifiPassword)
        }
        return ValidatedCustomizationSettings(
            hostname, username, passwordHash, keys, ssid, psk, country, timezone, keyboard, locale,
        )
    }

    fun deriveWifiPsk(ssid: String, password: String): String {
        require(password.length in 8..63) { "Wi-Fi password must contain 8 to 63 characters" }
        val spec = PBEKeySpec(password.toCharArray(), ssid.toByteArray(), 4096, 256)
        return SecretKeyFactory.getInstance("PBKDF2WithHmacSHA1").generateSecret(spec).encoded
            .joinToString("") { "%02x".format(it) }
    }

    fun hashPassword(password: CharArray): String {
        val sanitized = password.concatToString().replace("\r", "").replace("\n", "")
        require(sanitized.isNotEmpty()) { "Password cannot be empty" }
        val alphabet = "./0123456789ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz"
        val random = SecureRandom()
        val salt = buildString {
            append("\$5\$")
            repeat(12) { append(alphabet[random.nextInt(alphabet.length)]) }
            append('$')
        }
        return try {
            Sha256Crypt.hash(sanitized.toByteArray(), salt.removePrefix("\$5\$").removeSuffix("$"))
        } finally {
            password.fill('\u0000')
        }
    }

    private fun StringBuilder.appendWifi(ssid: String, psk: String?, hidden: Boolean, country: String?) {
        appendLine("cat >/etc/wpa_supplicant/wpa_supplicant.conf <<'ETCHDROID_WIFI'")
        if (country != null) appendLine("country=$country")
        appendLine("ctrl_interface=DIR=/var/run/wpa_supplicant GROUP=netdev")
        appendLine("update_config=1")
        appendLine("network={")
        appendLine("  ssid=${wpaQuote(ssid)}")
        if (hidden) appendLine("  scan_ssid=1")
        if (psk == null) appendLine("  key_mgmt=NONE") else {
            appendLine("  key_mgmt=WPA-PSK SAE")
            appendLine("  psk=$psk")
            appendLine("  ieee80211w=1")
        }
        appendLine("}")
        appendLine("ETCHDROID_WIFI")
        appendLine("chmod 600 /etc/wpa_supplicant/wpa_supplicant.conf")
        appendLine("rfkill unblock wifi")
    }

    private fun shellQuote(value: String) = "'${value.replace("'", "'\"'\"'")}'"
    private fun wpaQuote(value: String) = "\"${value.replace("\\", "\\\\").replace("\"", "\\\"").replace("\n", "\\n").replace("\r", "\\r")}\""
}

class SystemdCustomizationApplier(private val files: Fat32RootFileWriter) {
    fun apply(artifacts: SystemdCustomizationArtifacts) {
        val cmdline = files.readFile("CMDLINE.TXT").toString(Charsets.UTF_8).trim()
        require('\n' !in cmdline && '\r' !in cmdline) { "cmdline.txt must contain one line" }
        files.putFile("FIRSTRUN.SH", artifacts.firstRunScript)
        files.putFile("CMDLINE.TXT", (cmdline + artifacts.cmdlineArguments).trim().toByteArray())
    }
}
