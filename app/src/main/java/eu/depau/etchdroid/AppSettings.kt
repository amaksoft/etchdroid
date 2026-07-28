package eu.depau.etchdroid

import android.content.Context
import eu.depau.etchdroid.ui.utils.SettingsChangeNotifier
import eu.depau.etchdroid.ui.utils.delegate


interface SettingChangeListener {
    fun refreshSettings(settings: AppSettings)
}

enum class ThemeMode {
    SYSTEM, LIGHT, DARK
}

class AppSettings(context: Context, val tileId: Int? = null) : SettingsChangeNotifier {
    private val settings = context.getSharedPreferences("settings", Context.MODE_PRIVATE)
    private val listeners = mutableListOf<SettingChangeListener>()

    fun addListener(listener: SettingChangeListener) {
        listeners.add(listener)
    }

    override fun notifyListeners() {
        listeners.forEach { it.refreshSettings(this) }
    }

    var themeMode: ThemeMode by settings.delegate("theme_mode", ThemeMode.SYSTEM)
    var dynamicColors: Boolean by settings.delegate("dynamic_colors", false)
    var showNotificationsBanner: Boolean by settings.delegate("show_notifications_banner", true)
    var showTelemetryBanner: Boolean by settings.delegate("show_telemetry_banner", true)

    var rpiHostname: String by settings.delegate("rpi_hostname", "raspberrypi")
    var rpiUsername: String by settings.delegate("rpi_username", "pi")
    var rpiWifiSsid: String by settings.delegate("rpi_wifi_ssid", "")
    var rpiWifiCountry: String by settings.delegate("rpi_wifi_country", "")
    var rpiWifiHidden: Boolean by settings.delegate("rpi_wifi_hidden", false)
    var rpiTimezone: String by settings.delegate("rpi_timezone", "")
    var rpiKeyboardLayout: String by settings.delegate("rpi_keyboard_layout", "")
    var rpiLocale: String by settings.delegate("rpi_locale", "")
    var rpiSshEnabled: Boolean by settings.delegate("rpi_ssh_enabled", false)
    var rpiSshPasswordAuthentication: Boolean by settings.delegate("rpi_ssh_password_authentication", false)
    var rpiSshPublicKey: String by settings.delegate("rpi_ssh_public_key", "")
    var rpiPasswordlessSudo: Boolean by settings.delegate("rpi_passwordless_sudo", false)
    var rpiEnableUsbGadget: Boolean by settings.delegate("rpi_enable_usb_gadget", false)
    var rpiEnableI2c: Boolean by settings.delegate("rpi_enable_i2c", false)
    var rpiEnableSpi: Boolean by settings.delegate("rpi_enable_spi", false)
    var rpiEnableOneWire: Boolean by settings.delegate("rpi_enable_one_wire", false)
    var rpiEnableSerialConsole: Boolean by settings.delegate("rpi_enable_serial_console", false)
    var rpiEnableSerialHardware: Boolean by settings.delegate("rpi_enable_serial_hardware", false)
}
