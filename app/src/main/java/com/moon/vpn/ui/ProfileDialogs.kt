package com.moon.vpn.ui

import android.content.ClipDescription
import android.content.ClipboardManager
import android.content.Context
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.ContentPaste
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material.icons.rounded.LockOpen
import androidx.compose.material.icons.rounded.Save
import androidx.compose.material.icons.rounded.UploadFile
import androidx.compose.material.icons.rounded.Visibility
import androidx.compose.material.icons.rounded.VisibilityOff
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextDirection
import androidx.compose.ui.unit.dp
import com.moon.vpn.ConfigParser
import com.moon.vpn.InjectConfig
import com.moon.vpn.InjectMode
import com.moon.vpn.R
import com.moon.vpn.TunnelProfile
import com.moon.vpn.TunnelProtocol
import com.moon.vpn.V2rayConfig
import com.moon.vpn.ui.theme.AmberNotice
import com.moon.vpn.ui.theme.AmberNoticeContainer
import com.moon.vpn.ui.theme.ErrorCoral
import java.util.UUID

@Composable
fun ImportConfigDialog(
    onDismiss: () -> Unit,
    onImportText: (String) -> Unit,
    onPickFileClick: () -> Unit,
    onManualAddClick: () -> Unit
) {
    val context = LocalContext.current
    var rawInput by remember { mutableStateOf("") }
    var clipboardNotice by remember { mutableStateOf<String?>(null) }

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = MaterialTheme.colorScheme.surface,
        titleContentColor = MaterialTheme.colorScheme.onSurface,
        textContentColor = MaterialTheme.colorScheme.onSurface,
        title = {
            Column {
                Text(
                    text = stringResource(R.string.import_dialog_title),
                    style = MaterialTheme.typography.titleMedium
                )
                Spacer(modifier = Modifier.height(4.dp))
                Text(
                    text = stringResource(R.string.import_dialog_subtitle),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        },
        text = {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    OutlinedButton(
                        onClick = {
                            val clipText = readClipboardText(context)
                            if (clipText.isNullOrBlank()) {
                                clipboardNotice = context.getString(R.string.import_clipboard_empty)
                            } else {
                                rawInput = clipText
                                clipboardNotice = null
                            }
                        },
                        modifier = Modifier
                            .weight(1f)
                            .minimumInteractiveComponentSize()
                            .testTag("import_clipboard_button"),
                        shape = MaterialTheme.shapes.small,
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.6f))
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.ContentPaste,
                            contentDescription = null,
                            modifier = Modifier.size(16.dp)
                        )
                        Spacer(modifier = Modifier.width(6.dp))
                        Text(
                            text = stringResource(R.string.import_paste_clipboard),
                            style = MaterialTheme.typography.labelSmall
                        )
                    }

                    OutlinedButton(
                        onClick = {
                            onDismiss()
                            onPickFileClick()
                        },
                        modifier = Modifier
                            .weight(1f)
                            .minimumInteractiveComponentSize()
                            .testTag("import_file_button"),
                        shape = MaterialTheme.shapes.small,
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline)
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.UploadFile,
                            contentDescription = null,
                            modifier = Modifier.size(16.dp)
                        )
                        Spacer(modifier = Modifier.width(6.dp))
                        Text(
                            text = stringResource(R.string.import_upload_file),
                            style = MaterialTheme.typography.labelSmall
                        )
                    }
                }

                if (clipboardNotice != null) {
                    Text(
                        text = clipboardNotice.orEmpty(),
                        style = MaterialTheme.typography.labelSmall,
                        color = ErrorCoral
                    )
                }

                OutlinedTextField(
                    value = rawInput,
                    onValueChange = {
                        rawInput = it
                        clipboardNotice = null
                    },
                    label = { Text(stringResource(R.string.import_text_label)) },
                    placeholder = {
                        Text(
                            text = stringResource(R.string.import_text_placeholder),
                            style = MaterialTheme.typography.labelSmall.copy(textDirection = TextDirection.Ltr)
                        )
                    },
                    textStyle = MaterialTheme.typography.bodyMedium.copy(textDirection = TextDirection.Ltr),
                    minLines = 3,
                    maxLines = 6,
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("import_text_field")
                )

                HorizontalDivider(color = MaterialTheme.colorScheme.outline.copy(alpha = 0.5f))

                Surface(
                    onClick = {
                        onDismiss()
                        onManualAddClick()
                    },
                    shape = MaterialTheme.shapes.small,
                    color = MaterialTheme.colorScheme.surfaceVariant,
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.7f)),
                    modifier = Modifier
                        .fillMaxWidth()
                        .minimumInteractiveComponentSize()
                        .testTag("import_manual_button")
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 12.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.Center
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Add,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.size(18.dp)
                        )
                        Spacer(modifier = Modifier.width(8.dp))
                        Text(
                            text = stringResource(R.string.import_manual_add),
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurface
                        )
                    }
                }
            }
        },
        confirmButton = {
            Button(
                onClick = {
                    if (rawInput.isNotBlank()) {
                        onImportText(rawInput)
                        onDismiss()
                    }
                },
                enabled = rawInput.isNotBlank(),
                modifier = Modifier.testTag("import_submit_button")
            ) {
                Text(stringResource(R.string.import_confirm_text))
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text(stringResource(R.string.action_cancel))
            }
        }
    )
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun EditTunnelProfileDialog(
    initialProfile: TunnelProfile?,
    onDismiss: () -> Unit,
    onSave: (TunnelProfile) -> Unit
) {
    val isNew = initialProfile == null
    val baseConfig = initialProfile?.v2rayConfig ?: V2rayConfig(
        host = "",
        port = 443,
        uuid = "",
        transportNetwork = "WebSocket",
        serverNameIndication = "",
        wsPath = "/",
        wsHeaderHost = "",
        security = "tls",
        encryption = "none"
    )

    val baseInject = initialProfile?.injectConfig ?: InjectConfig()

    var displayName by remember(initialProfile) {
        mutableStateOf(initialProfile?.displayName ?: "")
    }
    var selectedProtocol by remember(initialProfile) {
        mutableStateOf(initialProfile?.protocol ?: TunnelProtocol.VLESS)
    }
    var selectedTransport by remember(initialProfile) {
        mutableStateOf(
            if (baseConfig.transportNetwork.equals("TCP", ignoreCase = true)) "TCP" else "WebSocket"
        )
    }
    var selectedSecurity by remember(initialProfile) {
        mutableStateOf(
            if (baseConfig.security.equals("none", ignoreCase = true)) "none" else "tls"
        )
    }
    var host by remember(initialProfile) { mutableStateOf(baseConfig.host) }
    var portText by remember(initialProfile) { mutableStateOf(baseConfig.port.toString()) }
    var uuid by remember(initialProfile) { mutableStateOf(baseConfig.uuid) }
    var sni by remember(initialProfile) { mutableStateOf(baseConfig.serverNameIndication) }
    var wsPath by remember(initialProfile) { mutableStateOf(baseConfig.wsPath) }
    var wsHost by remember(initialProfile) { mutableStateOf(baseConfig.wsHeaderHost) }
    var injectEnabled by remember(initialProfile) { mutableStateOf(baseInject.enabled) }
    var injectMode by remember(initialProfile) { mutableStateOf(baseInject.injectMode) }
    var proxyHost by remember(initialProfile) { mutableStateOf(baseInject.proxyHost) }
    var proxyPortText by remember(initialProfile) { mutableStateOf(baseInject.proxyPort.toString()) }
    var injectSni by remember(initialProfile) { mutableStateOf(baseInject.serverNameIndication) }
    var payloadText by remember(initialProfile) { mutableStateOf(baseInject.payload) }

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = MaterialTheme.colorScheme.surface,
        titleContentColor = MaterialTheme.colorScheme.onSurface,
        textContentColor = MaterialTheme.colorScheme.onSurface,
        title = {
            Text(
                text = stringResource(
                    if (isNew) R.string.dialog_add_profile_title else R.string.dialog_edit_profile_title
                ),
                style = MaterialTheme.typography.titleMedium
            )
        },
        text = {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Text(
                    text = stringResource(R.string.label_tunnel_type),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    TunnelProtocol.entries.forEach { proto ->
                        FilterChip(
                            selected = selectedProtocol == proto,
                            onClick = { selectedProtocol = proto },
                            label = { Text(proto.label, style = MaterialTheme.typography.labelSmall) },
                            colors = FilterChipDefaults.filterChipColors(
                                selectedContainerColor = MaterialTheme.colorScheme.primaryContainer,
                                selectedLabelColor = MaterialTheme.colorScheme.primary
                            )
                        )
                    }
                }

                Text(
                    text = "${stringResource(R.string.label_transport)} & ${stringResource(R.string.label_security)}",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    listOf("WebSocket", "TCP").forEach { net ->
                        FilterChip(
                            selected = selectedTransport == net,
                            onClick = { selectedTransport = net },
                            label = { Text(net, style = MaterialTheme.typography.labelSmall) }
                        )
                    }
                    listOf("tls" to "TLS", "none" to "None").forEach { (secKey, secLabel) ->
                        FilterChip(
                            selected = selectedSecurity == secKey,
                            onClick = { selectedSecurity = secKey },
                            label = { Text(secLabel, style = MaterialTheme.typography.labelSmall) }
                        )
                    }
                }

                OutlinedTextField(
                    value = displayName,
                    onValueChange = { displayName = it },
                    label = { Text(stringResource(R.string.label_profile_name)) },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                OutlinedTextField(
                    value = host,
                    onValueChange = { host = it },
                    label = { Text(stringResource(R.string.label_host)) },
                    singleLine = true,
                    textStyle = MaterialTheme.typography.bodyMedium.copy(textDirection = TextDirection.Ltr),
                    modifier = Modifier.fillMaxWidth()
                )
                OutlinedTextField(
                    value = portText,
                    onValueChange = { portText = it.filter { ch -> ch.isDigit() } },
                    label = { Text(stringResource(R.string.label_port)) },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                    textStyle = MaterialTheme.typography.bodyMedium.copy(textDirection = TextDirection.Ltr),
                    modifier = Modifier.fillMaxWidth()
                )
                OutlinedTextField(
                    value = uuid,
                    onValueChange = { uuid = it },
                    label = { Text(stringResource(R.string.label_uuid)) },
                    singleLine = true,
                    textStyle = MaterialTheme.typography.bodyMedium.copy(textDirection = TextDirection.Ltr),
                    modifier = Modifier.fillMaxWidth()
                )
                if (selectedSecurity == "tls") {
                    OutlinedTextField(
                        value = sni,
                        onValueChange = { sni = it },
                        label = { Text(stringResource(R.string.label_sni)) },
                        singleLine = true,
                        textStyle = MaterialTheme.typography.bodyMedium.copy(textDirection = TextDirection.Ltr),
                        modifier = Modifier.fillMaxWidth()
                    )
                }
                if (selectedTransport == "WebSocket") {
                    OutlinedTextField(
                        value = wsPath,
                        onValueChange = { wsPath = it },
                        label = { Text(stringResource(R.string.label_ws_path)) },
                        singleLine = true,
                        textStyle = MaterialTheme.typography.bodyMedium.copy(textDirection = TextDirection.Ltr),
                        modifier = Modifier.fillMaxWidth()
                    )
                    OutlinedTextField(
                        value = wsHost,
                        onValueChange = { wsHost = it },
                        label = { Text(stringResource(R.string.label_ws_host)) },
                        singleLine = true,
                        textStyle = MaterialTheme.typography.bodyMedium.copy(textDirection = TextDirection.Ltr),
                        modifier = Modifier.fillMaxWidth()
                    )
                }

                HorizontalDivider(color = MaterialTheme.colorScheme.outline.copy(alpha = 0.45f))

                InjectConfigEditorSection(
                    enabled = injectEnabled,
                    onEnabledChange = { injectEnabled = it },
                    mode = injectMode,
                    onModeChange = { injectMode = it },
                    proxyHost = proxyHost,
                    onProxyHostChange = { proxyHost = it },
                    proxyPortText = proxyPortText,
                    onProxyPortChange = { proxyPortText = it },
                    injectSni = injectSni,
                    onInjectSniChange = { injectSni = it },
                    payloadText = payloadText,
                    onPayloadChange = { payloadText = it }
                )
            }
        },
        confirmButton = {
            Button(
                onClick = {
                    val cleanHost = host.trim()
                    val parsedPort = portText.toIntOrNull()?.coerceIn(1, 65535) ?: 443
                    val cleanName = displayName.trim().ifEmpty { "${selectedProtocol.label} • $cleanHost:$parsedPort" }
                    val newConfig = V2rayConfig(
                        host = cleanHost,
                        port = parsedPort,
                        uuid = uuid.trim(),
                        transportNetwork = selectedTransport,
                        serverNameIndication = if (selectedSecurity == "tls") sni.trim().ifEmpty { cleanHost } else "",
                        wsPath = if (selectedTransport == "WebSocket") wsPath.trim().ifEmpty { "/" } else "/",
                        wsHeaderHost = if (selectedTransport == "WebSocket") wsHost.trim() else "",
                        security = selectedSecurity,
                        encryption = if (selectedProtocol == TunnelProtocol.VMESS) "auto" else "none"
                    )
                    val (cleanProxyHost, parsedProxyPortFromHost) = ConfigParser.parseHostPort(proxyHost, defaultPort = 80)
                    val cleanProxyPort = proxyPortText.toIntOrNull()?.takeIf { it in 1..65535 } ?: parsedProxyPortFromHost
                    val newInject = InjectConfig(
                        enabled = injectEnabled,
                        mode = injectMode.key,
                        proxyHost = cleanProxyHost,
                        proxyPort = cleanProxyPort,
                        payload = payloadText,
                        serverNameIndication = injectSni.trim()
                    )
                    val savedProfile = (initialProfile ?: TunnelProfile(
                        id = UUID.randomUUID().toString(),
                        displayName = cleanName,
                        rawClientName = "${selectedProtocol.label} • $cleanHost:$parsedPort",
                        tunnelType = selectedProtocol.label,
                        v2rayConfig = newConfig,
                        injectConfig = newInject,
                        isCustomOverride = true,
                        isBuiltIn = false
                    )).copy(
                        displayName = cleanName,
                        rawClientName = "${selectedProtocol.label} • $cleanHost:$parsedPort",
                        tunnelType = selectedProtocol.label,
                        v2rayConfig = newConfig,
                        injectConfig = newInject,
                        isCustomOverride = true
                    )
                    onSave(savedProfile)
                },
                enabled = host.isNotBlank() && uuid.isNotBlank(),
                modifier = Modifier.testTag("save_profile_button")
            ) {
                Text(stringResource(R.string.action_save))
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text(stringResource(R.string.action_cancel))
            }
        }
    )
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun ProxyPayloadDialog(
    profile: TunnelProfile,
    onDismiss: () -> Unit,
    onSave: (TunnelProfile) -> Unit
) {
    val baseInject = profile.injectConfig
    var injectEnabled by remember(profile) { mutableStateOf(baseInject.enabled) }
    var injectMode by remember(profile) { mutableStateOf(baseInject.injectMode) }
    var proxyHost by remember(profile) { mutableStateOf(baseInject.proxyHost) }
    var proxyPortText by remember(profile) { mutableStateOf(baseInject.proxyPort.toString()) }
    var injectSni by remember(profile) {
        mutableStateOf(baseInject.serverNameIndication.ifBlank { profile.v2rayConfig.serverNameIndication })
    }
    var payloadText by remember(profile) { mutableStateOf(baseInject.payload) }

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = MaterialTheme.colorScheme.surface,
        titleContentColor = MaterialTheme.colorScheme.onSurface,
        textContentColor = MaterialTheme.colorScheme.onSurface,
        title = {
            Column {
                Text(
                    text = stringResource(R.string.dialog_proxy_payload_title),
                    style = MaterialTheme.typography.titleMedium
                )
                Spacer(modifier = Modifier.height(2.dp))
                Text(
                    text = profile.displayName,
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        },
        text = {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                InjectConfigEditorSection(
                    enabled = injectEnabled,
                    onEnabledChange = { injectEnabled = it },
                    mode = injectMode,
                    onModeChange = { injectMode = it },
                    proxyHost = proxyHost,
                    onProxyHostChange = { proxyHost = it },
                    proxyPortText = proxyPortText,
                    onProxyPortChange = { proxyPortText = it },
                    injectSni = injectSni,
                    onInjectSniChange = { injectSni = it },
                    payloadText = payloadText,
                    onPayloadChange = { payloadText = it }
                )
            }
        },
        confirmButton = {
            Button(
                onClick = {
                    val (cleanProxyHost, parsedProxyPortFromHost) = ConfigParser.parseHostPort(proxyHost, defaultPort = 80)
                    val cleanProxyPort = proxyPortText.toIntOrNull()?.takeIf { it in 1..65535 } ?: parsedProxyPortFromHost
                    val updatedInject = InjectConfig(
                        enabled = injectEnabled,
                        mode = injectMode.key,
                        proxyHost = cleanProxyHost,
                        proxyPort = cleanProxyPort,
                        payload = payloadText,
                        serverNameIndication = injectSni.trim()
                    )
                    onSave(profile.copy(injectConfig = updatedInject))
                },
                modifier = Modifier.testTag("save_proxy_payload_button")
            ) {
                Text(stringResource(R.string.action_save))
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text(stringResource(R.string.action_cancel))
            }
        }
    )
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun InjectConfigEditorSection(
    enabled: Boolean,
    onEnabledChange: (Boolean) -> Unit,
    mode: InjectMode,
    onModeChange: (InjectMode) -> Unit,
    proxyHost: String,
    onProxyHostChange: (String) -> Unit,
    proxyPortText: String,
    onProxyPortChange: (String) -> Unit,
    injectSni: String,
    onInjectSniChange: (String) -> Unit,
    payloadText: String,
    onPayloadChange: (String) -> Unit
) {
    Column(
        modifier = Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        Surface(
            shape = MaterialTheme.shapes.small,
            color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.6f),
            border = BorderStroke(
                1.dp,
                if (enabled) MaterialTheme.colorScheme.primary.copy(alpha = 0.6f)
                else MaterialTheme.colorScheme.outline.copy(alpha = 0.5f)
            ),
            modifier = Modifier.fillMaxWidth()
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 12.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = stringResource(R.string.inject_section_title),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                    Text(
                        text = stringResource(R.string.inject_enable_label),
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                Switch(
                    checked = enabled,
                    onCheckedChange = onEnabledChange,
                    modifier = Modifier.testTag("inject_enable_switch")
                )
            }
        }

        AnimatedVisibility(visible = enabled) {
            Column(
                modifier = Modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Text(
                    text = stringResource(R.string.inject_mode_label),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )

                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    val modes = listOf(
                        InjectMode.PROXY_PAYLOAD to stringResource(R.string.inject_mode_proxy_payload),
                        InjectMode.DIRECT_SNI to stringResource(R.string.inject_mode_direct_sni),
                        InjectMode.DIRECT_PAYLOAD to stringResource(R.string.inject_mode_direct_payload)
                    )
                    modes.forEach { (itemMode, label) ->
                        FilterChip(
                            selected = mode == itemMode,
                            onClick = { onModeChange(itemMode) },
                            label = { Text(label, style = MaterialTheme.typography.labelSmall) },
                            colors = FilterChipDefaults.filterChipColors(
                                selectedContainerColor = MaterialTheme.colorScheme.primaryContainer,
                                selectedLabelColor = MaterialTheme.colorScheme.primary
                            ),
                            modifier = Modifier.testTag("inject_mode_${itemMode.key}")
                        )
                    }
                }

                if (mode == InjectMode.PROXY_PAYLOAD) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        OutlinedTextField(
                            value = proxyHost,
                            onValueChange = onProxyHostChange,
                            label = { Text(stringResource(R.string.label_proxy_host)) },
                            singleLine = true,
                            textStyle = MaterialTheme.typography.bodyMedium.copy(textDirection = TextDirection.Ltr),
                            modifier = Modifier
                                .weight(2f)
                                .testTag("proxy_host_input")
                        )
                        OutlinedTextField(
                            value = proxyPortText,
                            onValueChange = { onProxyPortChange(it.filter { ch -> ch.isDigit() }) },
                            label = { Text(stringResource(R.string.label_proxy_port)) },
                            singleLine = true,
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                            textStyle = MaterialTheme.typography.bodyMedium.copy(textDirection = TextDirection.Ltr),
                            modifier = Modifier
                                .weight(1f)
                                .testTag("proxy_port_input")
                        )
                    }
                }

                if (mode == InjectMode.DIRECT_SNI || mode == InjectMode.PROXY_PAYLOAD) {
                    OutlinedTextField(
                        value = injectSni,
                        onValueChange = onInjectSniChange,
                        label = { Text(stringResource(R.string.label_inject_sni)) },
                        singleLine = true,
                        textStyle = MaterialTheme.typography.bodyMedium.copy(textDirection = TextDirection.Ltr),
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("inject_sni_input")
                    )
                }

                if (mode == InjectMode.PROXY_PAYLOAD || mode == InjectMode.DIRECT_PAYLOAD) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = stringResource(R.string.label_payload),
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        TextButton(
                            onClick = {
                                onPayloadChange(
                                    "CONNECT [host_port] HTTP/1.1[crlf]Host: [sni][crlf]Connection: keep-alive[crlf][crlf]"
                                )
                            }
                        ) {
                            Text(
                                text = stringResource(R.string.payload_insert_template),
                                style = MaterialTheme.typography.labelSmall
                            )
                        }
                    }

                    OutlinedTextField(
                        value = payloadText,
                        onValueChange = onPayloadChange,
                        placeholder = {
                            Text(
                                text = stringResource(R.string.label_payload_hint),
                                style = MaterialTheme.typography.labelSmall.copy(textDirection = TextDirection.Ltr)
                            )
                        },
                        textStyle = MaterialTheme.typography.bodyMedium.copy(textDirection = TextDirection.Ltr),
                        minLines = 3,
                        maxLines = 6,
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("payload_input")
                    )

                    Text(
                        text = stringResource(R.string.payload_quick_tags),
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        listOf("[crlf]", "[host_port]", "[sni]", "[split]", "[ua]").forEach { tag ->
                            AssistChip(
                                onClick = { onPayloadChange(payloadText + tag) },
                                label = {
                                    Text(
                                        text = tag,
                                        style = MaterialTheme.typography.labelSmall.copy(textDirection = TextDirection.Ltr)
                                    )
                                }
                            )
                        }
                    }
                }
            }
        }
    }
}

private fun readClipboardText(context: Context): String? {
    val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager ?: return null
    val clip = cm.primaryClip ?: return null
    if (clip.itemCount == 0) return null
    val desc = cm.primaryClipDescription
    if (desc != null && !desc.hasMimeType(ClipDescription.MIMETYPE_TEXT_PLAIN) &&
        !desc.hasMimeType(ClipDescription.MIMETYPE_TEXT_HTML)
    ) {
        return clip.getItemAt(0).coerceToText(context)?.toString()
    }
    return clip.getItemAt(0).coerceToText(context)?.toString()
}

private fun writeClipboardText(context: Context, label: String, text: String) {
    val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager ?: return
    cm.setPrimaryClip(android.content.ClipData.newPlainText(label, text))
}

@Composable
fun ExportConfigDialog(
    profiles: List<TunnelProfile>,
    onDismiss: () -> Unit,
    onSaveMoonFile: (suggestedFileName: String, moonContent: String) -> Unit,
    onCopied: (String) -> Unit
) {
    val context = LocalContext.current
    val isSingle = profiles.size == 1
    val hasLockedSource = profiles.any { it.isLocked }
    var isLockedMode by remember(profiles) { mutableStateOf(true) }
    var optionalPassword by remember(profiles) { mutableStateOf("") }
    var passwordVisible by remember { mutableStateOf(false) }

    val subtitle = if (isSingle) {
        stringResource(R.string.export_single_subtitle, profiles.first().displayName)
    } else {
        stringResource(R.string.export_multi_subtitle, profiles.size)
    }
    val moonFileName = if (isSingle) {
        val target = profiles.first()
        val sanitized = target.displayName
            .replace(Regex("[^A-Za-z0-9_\\-]"), "_")
            .trim('_')
            .lowercase()
        val base = if (sanitized.isNotBlank()) sanitized else target.protocol.label.lowercase()
        "$base.moon"
    } else {
        "by_moon_configs.moon"
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = MaterialTheme.colorScheme.surface,
        titleContentColor = MaterialTheme.colorScheme.onSurface,
        textContentColor = MaterialTheme.colorScheme.onSurface,
        title = {
            Column {
                Text(
                    text = stringResource(R.string.export_dialog_title),
                    style = MaterialTheme.typography.titleMedium
                )
                Spacer(modifier = Modifier.height(4.dp))
                Text(
                    text = subtitle,
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        },
        text = {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Text(
                    text = stringResource(R.string.export_protection_label),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )

                ExportModeOptionCard(
                    title = stringResource(R.string.export_option_locked_title),
                    description = stringResource(R.string.export_option_locked_desc),
                    icon = Icons.Rounded.Lock,
                    selected = isLockedMode,
                    enabled = true,
                    onClick = { isLockedMode = true },
                    modifier = Modifier.testTag("export_mode_locked")
                )

                ExportModeOptionCard(
                    title = stringResource(R.string.export_option_unlocked_title),
                    description = stringResource(R.string.export_option_unlocked_desc),
                    icon = Icons.Rounded.LockOpen,
                    selected = !isLockedMode,
                    enabled = !hasLockedSource,
                    onClick = { if (!hasLockedSource) isLockedMode = false },
                    modifier = Modifier.testTag("export_mode_unlocked")
                )

                if (hasLockedSource) {
                    Surface(
                        shape = MaterialTheme.shapes.small,
                        color = AmberNoticeContainer,
                        border = BorderStroke(1.dp, AmberNotice.copy(alpha = 0.4f)),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text(
                            text = stringResource(R.string.export_already_locked_notice),
                            style = MaterialTheme.typography.labelSmall,
                            color = AmberNotice,
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp)
                        )
                    }
                }

                AnimatedVisibility(visible = isLockedMode) {
                    OutlinedTextField(
                        value = optionalPassword,
                        onValueChange = { optionalPassword = it },
                        label = { Text(stringResource(R.string.export_optional_password_label)) },
                        placeholder = {
                            Text(
                                text = stringResource(R.string.export_optional_password_hint),
                                style = MaterialTheme.typography.labelSmall
                            )
                        },
                        singleLine = true,
                        visualTransformation = if (passwordVisible) {
                            VisualTransformation.None
                        } else {
                            PasswordVisualTransformation()
                        },
                        trailingIcon = {
                            IconButton(
                                onClick = { passwordVisible = !passwordVisible },
                                modifier = Modifier.minimumInteractiveComponentSize()
                            ) {
                                Icon(
                                    imageVector = if (passwordVisible) {
                                        Icons.Rounded.VisibilityOff
                                    } else {
                                        Icons.Rounded.Visibility
                                    },
                                    contentDescription = null
                                )
                            }
                        },
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                        textStyle = MaterialTheme.typography.bodyMedium.copy(textDirection = TextDirection.Ltr),
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("export_optional_password_input")
                    )
                }

                HorizontalDivider(color = MaterialTheme.colorScheme.outline.copy(alpha = 0.45f))

                Button(
                    onClick = {
                        val moonData = ConfigParser.exportProfilesAsMoonLink(
                            profiles = profiles,
                            locked = isLockedMode,
                            password = if (isLockedMode) optionalPassword else null
                        )
                        onDismiss()
                        onSaveMoonFile(moonFileName, moonData)
                    },
                    modifier = Modifier
                        .fillMaxWidth()
                        .minimumInteractiveComponentSize()
                        .testTag("export_save_moon_button"),
                    shape = MaterialTheme.shapes.small
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Save,
                        contentDescription = null,
                        modifier = Modifier.size(16.dp)
                    )
                    Spacer(modifier = Modifier.width(6.dp))
                    Text(
                        text = stringResource(R.string.export_save_moon_file, moonFileName),
                        style = MaterialTheme.typography.labelSmall
                    )
                }

                OutlinedButton(
                    onClick = {
                        val moonLink = ConfigParser.exportProfilesAsMoonLink(
                            profiles = profiles,
                            locked = isLockedMode,
                            password = if (isLockedMode) optionalPassword else null
                        )
                        writeClipboardText(context, "MoonVpnLink", moonLink)
                        val msgRes = if (isLockedMode) {
                            R.string.export_copied_moon_locked
                        } else {
                            R.string.export_copied_moon_unlocked
                        }
                        onCopied(context.getString(msgRes))
                        onDismiss()
                    },
                    modifier = Modifier
                        .fillMaxWidth()
                        .minimumInteractiveComponentSize()
                        .testTag("export_copy_moon_button"),
                    shape = MaterialTheme.shapes.small,
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.7f))
                ) {
                    Icon(
                        imageVector = if (isLockedMode) Icons.Rounded.Lock else Icons.Rounded.ContentCopy,
                        contentDescription = null,
                        modifier = Modifier.size(16.dp)
                    )
                    Spacer(modifier = Modifier.width(6.dp))
                    Text(
                        text = stringResource(
                            if (isLockedMode) {
                                R.string.export_copy_moon_locked
                            } else {
                                R.string.export_copy_moon_unlocked
                            }
                        ),
                        style = MaterialTheme.typography.labelSmall
                    )
                }

                if (!isLockedMode && !hasLockedSource) {
                    OutlinedButton(
                        onClick = {
                            val links = ConfigParser.exportProfilesAsShareLinks(profiles)
                            writeClipboardText(context, "MoonVpnShareLink", links)
                            onCopied(context.getString(R.string.export_copied_link))
                            onDismiss()
                        },
                        modifier = Modifier
                            .fillMaxWidth()
                            .minimumInteractiveComponentSize()
                            .testTag("export_copy_link_button"),
                        shape = MaterialTheme.shapes.small,
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline)
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.ContentCopy,
                            contentDescription = null,
                            modifier = Modifier.size(16.dp)
                        )
                        Spacer(modifier = Modifier.width(6.dp))
                        Text(
                            text = stringResource(
                                if (isSingle) R.string.export_copy_link else R.string.export_copy_links
                            ),
                            style = MaterialTheme.typography.labelSmall
                        )
                    }
                }
            }
        },
        confirmButton = {},
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text(stringResource(R.string.action_cancel))
            }
        }
    )
}

@Composable
private fun ExportModeOptionCard(
    title: String,
    description: String,
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    selected: Boolean,
    enabled: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val borderColor = when {
        !enabled -> MaterialTheme.colorScheme.outline.copy(alpha = 0.35f)
        selected -> MaterialTheme.colorScheme.primary
        else -> MaterialTheme.colorScheme.outline
    }
    val containerColor = when {
        !enabled -> MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.4f)
        selected -> MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.72f)
        else -> MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.65f)
    }

    Surface(
        onClick = onClick,
        enabled = enabled,
        shape = MaterialTheme.shapes.small,
        color = containerColor,
        border = BorderStroke(if (selected) 1.5.dp else 1.dp, borderColor),
        modifier = modifier
            .fillMaxWidth()
            .minimumInteractiveComponentSize()
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = when {
                    !enabled -> MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.45f)
                    selected -> MaterialTheme.colorScheme.primary
                    else -> MaterialTheme.colorScheme.onSurfaceVariant
                },
                modifier = Modifier.size(20.dp)
            )
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = title,
                    style = MaterialTheme.typography.bodyMedium,
                    color = if (enabled) {
                        MaterialTheme.colorScheme.onSurface
                    } else {
                        MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.55f)
                    }
                )
                Text(
                    text = description,
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant.copy(
                        alpha = if (enabled) 0.9f else 0.5f
                    )
                )
            }
            if (selected) {
                Icon(
                    imageVector = Icons.Rounded.CheckCircle,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.size(18.dp)
                )
            }
        }
    }
}

@Composable
fun UnlockConfigPasswordDialog(
    wrongPassword: Boolean,
    onDismiss: () -> Unit,
    onSubmitPassword: (String) -> Unit
) {
    var password by remember { mutableStateOf("") }
    var passwordVisible by remember { mutableStateOf(false) }

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = MaterialTheme.colorScheme.surface,
        titleContentColor = MaterialTheme.colorScheme.onSurface,
        textContentColor = MaterialTheme.colorScheme.onSurface,
        title = {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Icon(
                    imageVector = Icons.Rounded.Lock,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.size(20.dp)
                )
                Text(
                    text = stringResource(R.string.unlock_dialog_title),
                    style = MaterialTheme.typography.titleMedium
                )
            }
        },
        text = {
            Column(
                modifier = Modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Text(
                    text = stringResource(R.string.unlock_dialog_subtitle),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )

                OutlinedTextField(
                    value = password,
                    onValueChange = { password = it },
                    label = { Text(stringResource(R.string.unlock_password_label)) },
                    singleLine = true,
                    isError = wrongPassword,
                    visualTransformation = if (passwordVisible) {
                        VisualTransformation.None
                    } else {
                        PasswordVisualTransformation()
                    },
                    trailingIcon = {
                        IconButton(
                            onClick = { passwordVisible = !passwordVisible },
                            modifier = Modifier.minimumInteractiveComponentSize()
                        ) {
                            Icon(
                                imageVector = if (passwordVisible) {
                                    Icons.Rounded.VisibilityOff
                                } else {
                                    Icons.Rounded.Visibility
                                },
                                contentDescription = null
                            )
                        }
                    },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                    textStyle = MaterialTheme.typography.bodyMedium.copy(textDirection = TextDirection.Ltr),
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("unlock_password_input")
                )

                if (wrongPassword) {
                    Text(
                        text = stringResource(R.string.unlock_wrong_password),
                        style = MaterialTheme.typography.labelSmall,
                        color = ErrorCoral
                    )
                }
            }
        },
        confirmButton = {
            Button(
                onClick = { onSubmitPassword(password) },
                enabled = password.isNotBlank(),
                modifier = Modifier.testTag("unlock_password_submit")
            ) {
                Text(stringResource(R.string.unlock_confirm_action))
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text(stringResource(R.string.action_cancel))
            }
        }
    )
}
