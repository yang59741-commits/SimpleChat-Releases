package com.simplechat.app.mcp

import android.content.pm.PackageManager
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.ui.platform.LocalContext
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import com.simplechat.app.ui.common.AppSwitch
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.layout.heightIn
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.simplechat.app.R
import com.simplechat.app.ui.guide.GuideTarget
import com.simplechat.app.ui.guide.guideAnchor
import com.simplechat.app.data.Res
import com.simplechat.app.data.userMessage
import com.simplechat.app.ui.common.AppConfirmDialog
import com.simplechat.app.ui.common.AppIcons
import com.simplechat.app.ui.common.IconCircleButton
import com.simplechat.app.ui.common.JournalDialog
import com.simplechat.app.ui.common.JournalDialogAction
import com.simplechat.app.ui.common.PillShape
import com.simplechat.app.ui.common.SoftShape
import com.simplechat.app.ui.settings.RowDivider
import com.simplechat.app.ui.settings.SettingsActionRow
import com.simplechat.app.ui.settings.SettingsCard
import com.simplechat.app.ui.settings.SettingsSectionLabel
import com.simplechat.app.ui.theme.LocalChatColors
import kotlinx.coroutines.launch

/**
 * 设置 → Remote MCP 工具配置页。
 */
@Composable
internal fun McpSettingsPage(
    store: McpStore,
    client: McpClient,
) {
    val servers by store.servers.collectAsState()
    val scope = rememberCoroutineScope()
    val colors = LocalChatColors.current

    var editingServer by remember { mutableStateOf<McpServerConfig?>(null) }
    var creatingNew by remember { mutableStateOf(false) }
    var deletingServer by remember { mutableStateOf<McpServerConfig?>(null) }
    var syncing by remember { mutableStateOf<Map<String, String>>(emptyMap()) }
    var pendingPermission by remember { mutableStateOf<McpServerConfig?>(null) }
    val context = LocalContext.current
    val lanPermission = "android.permission.ACCESS_LOCAL_NETWORK"
    fun needsPermission() = Build.VERSION.SDK_INT >= 37 &&
        context.checkSelfPermission(lanPermission) != PackageManager.PERMISSION_GRANTED
    var failedSyncs by remember { mutableStateOf<Set<String>>(emptySet()) }
    var statusById by remember { mutableStateOf<Map<String, String>>(emptyMap()) }

    fun startSync(server: McpServerConfig) {
        if (syncing[server.id] == server.connectionVersion) return
        syncing = syncing + (server.id to server.connectionVersion)
        failedSyncs = failedSyncs - server.id
        statusById = statusById - server.id
        scope.launch {
            client.syncTools(server).fold(
                onSuccess = { tools ->
                    if (store.updateTools(server, tools)) {
                        statusById = statusById + (server.id to Res.get(R.string.mcp_sync_ok, tools.size))
                    }
                },
                onFailure = { error ->
                    if (store.servers.value.any { it.id == server.id && it.connectionVersion == server.connectionVersion }) {
                        failedSyncs = failedSyncs + server.id
                        statusById = statusById + (server.id to Res.get(R.string.mcp_sync_failed, when (error) {
                            is java.net.UnknownHostException -> Res.get(R.string.mcp_dns_error)
                            is java.net.SocketTimeoutException -> Res.get(R.string.mcp_timeout)
                            is java.net.ConnectException -> Res.get(R.string.mcp_connect_error)
                            else -> error.userMessage()
                        }))
                    }
                },
            )
            if (syncing[server.id] == server.connectionVersion) syncing = syncing - server.id
        }
    }

    val requestLan = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        val server = pendingPermission
        pendingPermission = null
        if (server != null && store.servers.value.any { it.id == server.id && it.connectionVersion == server.connectionVersion }) {
            if (granted) startSync(server)
            else {
                failedSyncs = failedSyncs + server.id
                statusById = statusById + (server.id to Res.get(R.string.mcp_lan_denied))
            }
        }
    }
    fun syncServer(server: McpServerConfig) {
        if (McpProtocol.isLanAddress(server.url) && needsPermission()) {
            if (pendingPermission == null) {
                failedSyncs = failedSyncs - server.id
                statusById = statusById - server.id
                pendingPermission = server
                requestLan.launch(lanPermission)
            }
        } else startSync(server)
    }

    SettingsSectionLabel(stringResource(R.string.mcp_section_title))

    Text(
        text = stringResource(R.string.mcp_intro_hint),
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.padding(start = 4.dp, bottom = 12.dp),
    )

    SettingsCard(modifier = Modifier.guideAnchor(GuideTarget.McpTools)) {
        SettingsActionRow(
            icon = AppIcons.Add,
            label = stringResource(R.string.mcp_add_server),
            hint = stringResource(R.string.mcp_add_server_hint),
            onClick = { creatingNew = true },
        )
    }

    if (servers.isEmpty()) Text(stringResource(R.string.mcp_transport_hint), style = MaterialTheme.typography.bodySmall)
    if (servers.isNotEmpty()) {
        Spacer(Modifier.size(16.dp))
        SettingsSectionLabel(stringResource(R.string.mcp_configured_servers))
        SettingsCard {
            servers.forEachIndexed { index, server ->
                if (index > 0) RowDivider(inset = 16.dp)
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 12.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = server.name,
                                style = MaterialTheme.typography.titleSmall,
                                color = MaterialTheme.colorScheme.onSurface,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                            Text(
                                text = server.url,
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                        AppSwitch(
                            checked = server.enabled,
                            onCheckedChange = { store.setEnabled(server.id, it) },
                        )
                    }

                    val syncingNow = syncing[server.id] == server.connectionVersion || pendingPermission?.id == server.id
                    val syncFailed = server.id in failedSyncs
                    val syncLabel = when {
                        syncingNow -> R.string.api_testing
                        syncFailed -> R.string.mcp_sync_retry
                        server.id in statusById -> R.string.mcp_sync_again
                        else -> R.string.mcp_test_and_sync
                    }
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(5.dp),
                            modifier = Modifier
                                .clip(PillShape)
                                .background(colors.fieldBackground)
                                .clickable(enabled = !syncingNow) { syncServer(server) }
                                .padding(horizontal = 10.dp, vertical = 5.dp),
                        ) {
                            if (syncingNow) {
                                CircularProgressIndicator(
                                    strokeWidth = 1.8.dp,
                                    color = MaterialTheme.colorScheme.primary,
                                    modifier = Modifier.size(13.dp),
                                )
                            } else {
                                Icon(
                                    imageVector = AppIcons.Refresh,
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.primary,
                                    modifier = Modifier.size(14.dp),
                                )
                            }
                            Text(
                                text = stringResource(syncLabel),
                                style = MaterialTheme.typography.labelMedium,
                                color = if (syncFailed) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurface,
                            )
                        }

                        Text(
                            text = stringResource(R.string.mcp_tools_count, server.tools.size),
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.weight(1f),
                        )

                        IconCircleButton(
                            icon = AppIcons.Edit,
                            contentDescription = stringResource(R.string.action_edit),
                            onClick = { editingServer = server },
                            size = 40.dp,
                            iconSize = 15.dp,
                            tint = colors.processText,
                        )
                        IconCircleButton(
                            icon = AppIcons.Trash,
                            contentDescription = stringResource(R.string.action_delete),
                            onClick = { deletingServer = server },
                            size = 40.dp,
                            iconSize = 15.dp,
                            tint = MaterialTheme.colorScheme.error,
                        )
                    }

                    if (server.tokenUnavailable) Text(stringResource(R.string.mcp_locked_secret), color = MaterialTheme.colorScheme.error)
                    statusById[server.id]?.let { note ->
                        Text(
                            text = note,
                            style = MaterialTheme.typography.bodySmall,
                            color = if (syncFailed) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }

                    if (syncFailed && !syncingNow && McpProtocol.isLanAddress(server.url) && needsPermission()) {
                        Text(
                            text = stringResource(R.string.mcp_lan_retry),
                            modifier = Modifier.clickable { syncServer(server) },
                            color = colors.sayText,
                        )
                    }
                    if (server.tools.isNotEmpty()) {
                        var expanded by remember(server.id) { mutableStateOf(false) }
                        androidx.compose.material3.TextButton(onClick = { expanded = !expanded }) {
                            Text(stringResource(if (expanded) R.string.mcp_hide_tools else R.string.mcp_show_tools))
                        }
                        if (expanded) server.tools.forEach { tool ->
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Column(Modifier.weight(1f)) {
                                    Text(tool.name, style = MaterialTheme.typography.titleSmall)
                                    if (tool.description.isNotBlank()) Text(tool.description, style = MaterialTheme.typography.bodySmall)
                                    Text(tool.inputSchemaJson, style = MaterialTheme.typography.bodySmall)
                                }
                                AppSwitch(tool.name !in server.disabledTools, { store.setToolEnabled(server.id, tool.name, it) })
                            }
                        }
                    }
                }
            }
        }
    }

    if (creatingNew || editingServer != null) {
        val target = editingServer
        McpServerEditorDialog(
            initial = target,
            onDismiss = {
                creatingNew = false
                editingServer = null
            },
            onSave = { name, url, token, lan, headers ->
                val saved = runCatching {
                    store.upsert(
                        id = target?.id,
                        name = name,
                        url = url,
                        apiToken = token,
                        headers = headers,
                        allowLanHttp = lan,
                        enabled = target?.enabled ?: true,
                    )
                }.getOrElse { return@McpServerEditorDialog Res.get(R.string.mcp_save_failed) }
                creatingNew = false
                editingServer = null
                syncServer(saved)
                null
            },
        )
    }

    deletingServer?.let { target ->
        AppConfirmDialog(
            title = stringResource(R.string.mcp_delete_title),
            message = stringResource(R.string.mcp_delete_body, target.name),
            confirmText = stringResource(R.string.action_delete),
            destructive = true,
            onDismiss = { deletingServer = null },
            onConfirm = {
                store.remove(target.id)
                deletingServer = null
            },
        )
    }
}

@Composable
private fun McpServerEditorDialog(
    initial: McpServerConfig?,
    onDismiss: () -> Unit,
    onSave: (name: String, url: String, token: String, lan: Boolean, headers: Map<String, String>) -> String?,
) {
    val colors = LocalChatColors.current
    var name by remember(initial) { mutableStateOf(initial?.name.orEmpty()) }
    var url by remember(initial) { mutableStateOf(initial?.url.orEmpty()) }
    var token by remember(initial) { mutableStateOf(initial?.apiToken.orEmpty()) }
    var tokenOrigin by remember(initial) { mutableStateOf(initial?.url.orEmpty()) }
    var visible by remember { mutableStateOf(false) }
    var allowLan by remember(initial) { mutableStateOf(initial?.allowLanHttp ?: false) }
    var headerOrigin by remember(initial) { mutableStateOf(initial?.url.orEmpty()) }
    var headerText by remember(initial) { mutableStateOf(initial?.headers.orEmpty().entries.joinToString("\n") { it.key + ": " + it.value }) }
    val sameHeaderOrigin = McpProtocol.sameOrigin(url, headerOrigin)
    val endpointToken = token.takeIf { McpProtocol.sameOrigin(url.trim(), tokenOrigin) }.orEmpty()
    var error by remember { mutableStateOf<String?>(null) }

    JournalDialog(onDismissRequest = onDismiss, properties = androidx.compose.ui.window.DialogProperties(decorFitsSystemWindows = false)) {
        Text(
            text = stringResource(if (initial == null) R.string.mcp_add_server else R.string.mcp_edit_server),
            style = MaterialTheme.typography.titleMedium,
            color = MaterialTheme.colorScheme.onSurface,
        )
        Spacer(Modifier.size(12.dp))
        Column(modifier = Modifier.heightIn(max = 400.dp).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            McpField(
                label = stringResource(R.string.mcp_field_name),
                value = name,
                placeholder = stringResource(R.string.mcp_field_name_placeholder),
                onChange = { name = it },
            )
            McpField(
                label = stringResource(R.string.mcp_field_url),
                value = url,
                placeholder = "https://mcp.example.com/mcp",
                onChange = {
                    url = it
                    error = null
                },
            )
            McpField(
                label = stringResource(R.string.mcp_field_token),
                value = endpointToken,
                placeholder = stringResource(R.string.mcp_field_token_placeholder),
                secret = !visible,
                onChange = { tokenOrigin = url.trim(); token = it },
            )
            androidx.compose.material3.TextButton(onClick = { visible = !visible }) {
                Text(stringResource(if (visible) R.string.mcp_hide_token else R.string.mcp_show_token))
            }
            if (initial != null && !McpProtocol.sameOrigin(initial.url, url)) Text(stringResource(R.string.mcp_origin_changed))
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(stringResource(R.string.mcp_allow_lan), modifier = Modifier.weight(1f))
                AppSwitch(allowLan, { allowLan = it })
            }
            if (allowLan) Text(stringResource(R.string.mcp_lan_warning), style = MaterialTheme.typography.bodySmall)
            McpField(stringResource(R.string.mcp_request_headers), if (sameHeaderOrigin) headerText else "", "X-Header: value",
                secret = !visible, multiline = true, onChange = { headerOrigin = url.trim(); headerText = it })
            error?.let { msg ->
                Text(
                    text = msg,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.error,
                )
            }
        }
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(top = 14.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End),
        ) {
            JournalDialogAction(text = stringResource(R.string.action_cancel), onClick = onDismiss)
            JournalDialogAction(
                text = stringResource(R.string.action_save),
                primary = true,
                onClick = {
                    val trimmedUrl = url.trim()
                    val headers = McpProtocol.parseHeaders(if (sameHeaderOrigin) headerText else "")
                    if (headers == null) error = Res.get(R.string.mcp_invalid_headers)
                    else if (!McpProtocol.isValidServerUrl(trimmedUrl, allowLan)) {
                        error = Res.get(R.string.mcp_invalid_url)
                    } else {
                        error = onSave(name.trim(), trimmedUrl, endpointToken.trim(), allowLan, headers)
                    }
                },
            )
        }
    }
}

@Composable
private fun McpField(
    label: String,
    value: String,
    placeholder: String,
    secret: Boolean = false,
    multiline: Boolean = false,
    onChange: (String) -> Unit,
) {
    val colors = LocalChatColors.current
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .clip(SoftShape)
                .background(colors.fieldBackground)
                .padding(horizontal = 12.dp, vertical = 10.dp),
        ) {
            if (value.isEmpty()) {
                Text(
                    text = placeholder,
                    style = MaterialTheme.typography.bodyMedium,
                    color = colors.placeholder,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            BasicTextField(
                value = value,
                onValueChange = onChange,
                singleLine = !multiline,
                visualTransformation = if (secret) PasswordVisualTransformation() else VisualTransformation.None,
                textStyle = MaterialTheme.typography.bodyMedium.copy(
                    color = MaterialTheme.colorScheme.onSurface,
                ),
                cursorBrush = SolidColor(MaterialTheme.colorScheme.primary),
                modifier = Modifier.fillMaxWidth(),
            )
        }
    }
}
