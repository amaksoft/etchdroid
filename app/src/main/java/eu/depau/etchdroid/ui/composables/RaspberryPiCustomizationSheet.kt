package eu.depau.etchdroid.ui.composables

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Visibility
import androidx.compose.material.icons.outlined.VisibilityOff
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import eu.depau.etchdroid.R
import eu.depau.etchdroid.catalog.InitFormat
import eu.depau.etchdroid.catalog.OsImage

data class RaspberryPiCustomizationInput(
    val hostname: String,
    val username: String,
    val password: CharArray,
    val wifiSsid: String,
    val wifiPassword: String,
    val wifiCountry: String,
    val sshEnabled: Boolean,
    val sshPasswordAuthentication: Boolean,
    val sshPublicKey: String,
    val wifiHidden: Boolean,
    val timezone: String,
    val keyboardLayout: String,
    val locale: String,
    val passwordlessSudo: Boolean,
    val enableUsbGadget: Boolean,
    val enableI2c: Boolean,
    val enableSpi: Boolean,
    val enableOneWire: Boolean,
    val enableSerialConsole: Boolean,
    val enableSerialHardware: Boolean,
)

data class RaspberryPiCustomizationDefaults(
    val hostname: String = "raspberrypi",
    val username: String = "pi",
    val wifiSsid: String = "",
    val wifiCountry: String = "",
    val sshEnabled: Boolean = false,
    val sshPasswordAuthentication: Boolean = false,
    val sshPublicKey: String = "",
    val wifiHidden: Boolean = false,
    val timezone: String = "",
    val keyboardLayout: String = "",
    val locale: String = "",
    val passwordlessSudo: Boolean = false,
    val enableUsbGadget: Boolean = false,
    val enableI2c: Boolean = false,
    val enableSpi: Boolean = false,
    val enableOneWire: Boolean = false,
    val enableSerialConsole: Boolean = false,
    val enableSerialHardware: Boolean = false,
)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun RaspberryPiCustomizationSheet(
    image: OsImage,
    defaults: RaspberryPiCustomizationDefaults = RaspberryPiCustomizationDefaults(),
    onDismiss: () -> Unit,
    onDefaultsChanged: (RaspberryPiCustomizationDefaults) -> Unit = {},
    onContinue: (RaspberryPiCustomizationInput?) -> Unit,
) {
    var hostname by remember { mutableStateOf(defaults.hostname) }
    var username by remember { mutableStateOf(defaults.username) }
    var password by remember { mutableStateOf("") }
    var passwordVisible by remember { mutableStateOf(false) }
    var wifiSsid by remember { mutableStateOf(defaults.wifiSsid) }
    var wifiPassword by remember { mutableStateOf("") }
    var wifiPasswordVisible by remember { mutableStateOf(false) }
    var wifiCountry by remember { mutableStateOf(defaults.wifiCountry) }
    var sshEnabled by remember { mutableStateOf(defaults.sshEnabled) }
    var sshPasswordAuthentication by remember { mutableStateOf(defaults.sshPasswordAuthentication) }
    var sshPublicKey by remember { mutableStateOf(defaults.sshPublicKey) }
    var wifiHidden by remember { mutableStateOf(defaults.wifiHidden) }
    var timezone by remember { mutableStateOf(defaults.timezone) }
    var keyboardLayout by remember { mutableStateOf(defaults.keyboardLayout) }
    var locale by remember { mutableStateOf(defaults.locale) }
    var passwordlessSudo by remember { mutableStateOf(defaults.passwordlessSudo) }
    var enableUsbGadget by remember { mutableStateOf(defaults.enableUsbGadget) }
    var enableI2c by remember { mutableStateOf(defaults.enableI2c) }
    var enableSpi by remember { mutableStateOf(defaults.enableSpi) }
    var enableOneWire by remember { mutableStateOf(defaults.enableOneWire) }
    var enableSerialConsole by remember { mutableStateOf(defaults.enableSerialConsole) }
    var enableSerialHardware by remember { mutableStateOf(defaults.enableSerialHardware) }
    val supported = image.initFormat in setOf(
        InitFormat.SYSTEMD,
        InitFormat.CLOUD_INIT,
        InitFormat.CLOUD_INIT_RPI,
    )
    val accountValid = username.isBlank() || password.isNotEmpty() ||
        (sshEnabled && sshPublicKey.isNotBlank())

    fun saveDefaults() = onDefaultsChanged(
        RaspberryPiCustomizationDefaults(
            hostname.trim(), username.trim(), wifiSsid, wifiCountry.trim(),
            sshEnabled, sshPasswordAuthentication, sshPublicKey, wifiHidden,
            timezone.trim(), keyboardLayout.trim(), locale.trim(), passwordlessSudo,
            enableUsbGadget, enableI2c, enableSpi, enableOneWire,
            enableSerialConsole, enableSerialHardware,
        )
    )

    ModalBottomSheet(onDismissRequest = { saveDefaults(); onDismiss() }) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(24.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text(image.name, style = MaterialTheme.typography.titleLarge)
            if (!supported) {
                Text(stringResource(R.string.customization_not_supported))
                Button(onClick = { onContinue(null) }, modifier = Modifier.fillMaxWidth()) {
                    Text(stringResource(R.string.continue_without_customization))
                }
                return@Column
            }

            OutlinedTextField(hostname, { hostname = it }, label = { Text(stringResource(R.string.hostname)) }, singleLine = true, modifier = Modifier.fillMaxWidth())
            OutlinedTextField(
                username,
                { username = it },
                label = { Text(stringResource(R.string.username)) },
                supportingText = if (!accountValid) {
                    { Text(stringResource(R.string.account_credentials_required)) }
                } else null,
                isError = !accountValid,
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
            )
            OutlinedTextField(
                password,
                { password = it },
                label = { Text(stringResource(R.string.password)) },
                visualTransformation = if (passwordVisible) VisualTransformation.None else PasswordVisualTransformation(),
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                trailingIcon = {
                    PasswordVisibilityButton(passwordVisible) { passwordVisible = !passwordVisible }
                },
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
            )
            OutlinedTextField(wifiSsid, { wifiSsid = it }, label = { Text(stringResource(R.string.wifi_ssid)) }, singleLine = true, modifier = Modifier.fillMaxWidth())
            OutlinedTextField(
                wifiPassword,
                { wifiPassword = it },
                label = { Text(stringResource(R.string.wifi_password)) },
                visualTransformation = if (wifiPasswordVisible) VisualTransformation.None else PasswordVisualTransformation(),
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                trailingIcon = {
                    PasswordVisibilityButton(wifiPasswordVisible) { wifiPasswordVisible = !wifiPasswordVisible }
                },
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
            )
            OutlinedTextField(wifiCountry, { wifiCountry = it.uppercase().take(2) }, label = { Text(stringResource(R.string.wifi_country)) }, singleLine = true, modifier = Modifier.fillMaxWidth())
            CheckboxRow(stringResource(R.string.hidden_wifi), wifiHidden) { wifiHidden = it }
            OutlinedTextField(timezone, { timezone = it }, label = { Text(stringResource(R.string.timezone)) }, singleLine = true, modifier = Modifier.fillMaxWidth())
            OutlinedTextField(keyboardLayout, { keyboardLayout = it }, label = { Text(stringResource(R.string.keyboard_layout)) }, singleLine = true, modifier = Modifier.fillMaxWidth())
            OutlinedTextField(locale, { locale = it }, label = { Text(stringResource(R.string.locale)) }, singleLine = true, modifier = Modifier.fillMaxWidth())
            CheckboxRow(stringResource(R.string.enable_ssh), sshEnabled) {
                sshEnabled = it
            }
            if (sshEnabled) {
                CheckboxRow(stringResource(R.string.ssh_password_authentication), sshPasswordAuthentication) { sshPasswordAuthentication = it }
                OutlinedTextField(
                    sshPublicKey,
                    { sshPublicKey = it },
                    label = { Text(stringResource(R.string.ssh_public_key)) },
                    minLines = 2,
                    modifier = Modifier.fillMaxWidth(),
                )
            }
            CheckboxRow(stringResource(R.string.passwordless_sudo), passwordlessSudo) { passwordlessSudo = it }
            if (image.initFormat == InitFormat.CLOUD_INIT_RPI) {
                Text(stringResource(R.string.hardware_interfaces), style = MaterialTheme.typography.titleMedium)
                CheckboxRow(stringResource(R.string.usb_gadget_mode), enableUsbGadget) { enableUsbGadget = it }
                CheckboxRow(stringResource(R.string.enable_i2c), enableI2c) { enableI2c = it }
                CheckboxRow(stringResource(R.string.enable_spi), enableSpi) { enableSpi = it }
                CheckboxRow(stringResource(R.string.enable_onewire), enableOneWire) { enableOneWire = it }
                CheckboxRow(stringResource(R.string.serial_console), enableSerialConsole) { enableSerialConsole = it }
                CheckboxRow(stringResource(R.string.serial_hardware), enableSerialHardware) { enableSerialHardware = it }
            }
            Button(
                enabled = accountValid,
                onClick = {
                    saveDefaults()
                    onContinue(
                        RaspberryPiCustomizationInput(
                            hostname.trim(), username.trim(), password.toCharArray(),
                            wifiSsid, wifiPassword, wifiCountry.trim(),
                            sshEnabled, sshPasswordAuthentication, sshPublicKey,
                            wifiHidden, timezone.trim(), keyboardLayout.trim(), locale.trim(), passwordlessSudo,
                            enableUsbGadget, enableI2c, enableSpi, enableOneWire,
                            enableSerialConsole, enableSerialHardware,
                        )
                    )
                },
                modifier = Modifier.fillMaxWidth(),
            ) {
                Text(stringResource(R.string.download_and_write))
            }
            OutlinedButton(onClick = { saveDefaults(); onContinue(null) }, modifier = Modifier.fillMaxWidth()) {
                Text(stringResource(R.string.continue_without_customization))
            }
        }
    }
}

@Composable
private fun PasswordVisibilityButton(visible: Boolean, onClick: () -> Unit) {
    IconButton(onClick = onClick) {
        Icon(
            imageVector = if (visible) Icons.Outlined.VisibilityOff else Icons.Outlined.Visibility,
            contentDescription = stringResource(if (visible) R.string.hide_password else R.string.show_password),
        )
    }
}

@Composable
private fun CheckboxRow(label: String, checked: Boolean, onCheckedChange: (Boolean) -> Unit) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Checkbox(checked, onCheckedChange)
        Text(label)
    }
}
