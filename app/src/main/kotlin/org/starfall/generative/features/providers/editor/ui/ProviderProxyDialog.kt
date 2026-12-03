package org.starfall.generative.features.providers.editor.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import org.starfall.generative.R
import org.starfall.generative.shared.ui.dialogs.Dialog
import org.starfall.generative.shared.ui.inputs.LiteralKeyboardOptions
import org.starfall.generative.shared.ui.inputs.OutlinedTextField
import org.starfall.generative.shared.ui.inputs.SelectionDropdown
import java.net.URI

private enum class ProxyMode { OFF, HTTP, SOCKS5 }

private data class ProxyFields(
    val host: String,
    val port: String,
    val username: String,
    val password: String
) {
    val hostValid: Boolean get() = host.trim().isNotEmpty() &&
        runCatching { URI(null, null, host.trim(), -1, null, null, null).host != null }.getOrDefault(false)
    val portValid: Boolean get() = port.toIntOrNull()?.let { it in 1..65535 } == true
    val valid: Boolean get() = hostValid && portValid && (password.isEmpty() || username.isNotBlank())

    fun toConfig(original: Map<String, String>, initial: ProxyFields): Map<String, String> =
        if (original.isNotEmpty() && this == initial) original
        else (original - setOf("url", "host", "port", "username", "password")) + buildMap {
            put("host", host.trim())
            put("port", port.toInt().toString())
            if (username.isNotEmpty()) put("username", username)
            if (password.isNotEmpty()) put("password", password)
        }
}

private fun proxyFields(config: Map<String, String>, defaultPort: Int): ProxyFields {
    val uri = config["url"]?.let { runCatching { URI(it) }.getOrNull() }
    return ProxyFields(
        host = uri?.host ?: config["host"].orEmpty(),
        port = uri?.port?.takeIf { it >= 0 }?.toString() ?: config["port"] ?: defaultPort.toString(),
        username = config["username"] ?: uri?.userInfo?.substringBefore(':').orEmpty(),
        password = config["password"] ?: uri?.userInfo?.substringAfter(':', "").orEmpty()
    )
}

@Composable
internal fun ProviderProxyDialog(
    httpProxy: Map<String, String>,
    socksProxy: Map<String, String>,
    onDismiss: () -> Unit,
    onSave: (Map<String, String>, Map<String, String>) -> Unit
) {
    val initialHttp = remember(httpProxy) { proxyFields(httpProxy, 80) }
    val initialSocks = remember(socksProxy) { proxyFields(socksProxy, 1080) }
    var mode by remember {
        mutableStateOf(when {
            httpProxy.isNotEmpty() -> ProxyMode.HTTP
            socksProxy.isNotEmpty() -> ProxyMode.SOCKS5
            else -> ProxyMode.OFF
        })
    }
    var http by remember { mutableStateOf(initialHttp) }
    var socks by remember { mutableStateOf(initialSocks) }
    val fields = if (mode == ProxyMode.HTTP) http else socks
    fun update(value: ProxyFields) {
        if (mode == ProxyMode.HTTP) http = value else socks = value
    }
    Dialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.provider_proxy_configuration)) },
        scrollableContent = true,
        content = {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                SelectionDropdown(
                    label = stringResource(R.string.provider_proxy_type),
                    options = listOf(ProxyMode.OFF to stringResource(R.string.common_off),
                        ProxyMode.HTTP to "HTTP", ProxyMode.SOCKS5 to "SOCKS5"),
                    selected = mode,
                    onSelect = { mode = it },
                    modifier = Modifier.fillMaxWidth(),
                    fieldModifier = Modifier.testTag("provider-proxy-type")
                )
                if (mode != ProxyMode.OFF) {
                    Text(
                        stringResource(if (mode == ProxyMode.SOCKS5) R.string.provider_proxy_socks_support
                            else R.string.provider_proxy_http_support),
                        style = androidx.compose.material3.MaterialTheme.typography.bodySmall
                    )
                    OutlinedTextField(fields.host, { update(fields.copy(host = it)) },
                        label = { Text(stringResource(R.string.provider_proxy_host)) },
                        modifier = Modifier.fillMaxWidth().testTag("provider-proxy-host"),
                        singleLine = true, isError = fields.host.isNotBlank() && !fields.hostValid,
                        keyboardOptions = LiteralKeyboardOptions)
                    OutlinedTextField(fields.port, { update(fields.copy(port = it)) },
                        label = { Text(stringResource(R.string.provider_proxy_port)) },
                        modifier = Modifier.fillMaxWidth().testTag("provider-proxy-port"),
                        singleLine = true, isError = !fields.portValid,
                        keyboardOptions = LiteralKeyboardOptions.copy(keyboardType = KeyboardType.Number))
                    OutlinedTextField(fields.username, { update(fields.copy(username = it)) },
                        label = { Text(stringResource(R.string.provider_proxy_username)) },
                        modifier = Modifier.fillMaxWidth().testTag("provider-proxy-username"),
                        singleLine = true, keyboardOptions = LiteralKeyboardOptions, privateImeInput = true)
                    OutlinedTextField(fields.password, { update(fields.copy(password = it)) },
                        label = { Text(stringResource(R.string.provider_proxy_password)) },
                        modifier = Modifier.fillMaxWidth().testTag("provider-proxy-password"),
                        singleLine = true, visualTransformation = PasswordVisualTransformation(),
                        keyboardOptions = LiteralKeyboardOptions,
                        privateImeInput = true)
                }
            }
        },
        buttons = {
            TextButton(onClick = onDismiss) { Text(stringResource(R.string.common_cancel)) }
            TextButton(
                enabled = mode == ProxyMode.OFF || fields.valid,
                onClick = {
                    onSave(
                        if (mode == ProxyMode.HTTP) http.toConfig(httpProxy, initialHttp) else emptyMap(),
                        if (mode == ProxyMode.SOCKS5) socks.toConfig(socksProxy, initialSocks) else emptyMap()
                    )
                },
                modifier = Modifier.testTag("provider-proxy-save")
            ) { Text(stringResource(R.string.common_save)) }
        }
    )
}
