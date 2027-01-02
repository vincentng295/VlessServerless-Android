package com.huskydg.serverless.ui.home

import android.app.Activity
import android.widget.Toast
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.huskydg.serverless.R
import com.huskydg.serverless.DeployState
import com.huskydg.serverless.net.MagicV2Ray
import com.huskydg.serverless.ServerlessViewModel
import com.huskydg.serverless.net.HopUriBuilder
import com.huskydg.serverless.net.SubScript
import com.huskydg.serverless.ui.DeleteDialog

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun HomeScreen(
    viewModel: ServerlessViewModel,
    onOpenSettings: () -> Unit,
    onAddWorker: () -> Unit,
    onAddSub: () -> Unit
) {
    val connection by viewModel.connection.collectAsState()
    val context = LocalContext.current
    val activity = context as? Activity
    val clipboard = LocalClipboardManager.current
    val data by viewModel.data.collectAsState()
    val usage by viewModel.usage.collectAsState()
    val deployState by viewModel.deployState.collectAsState()
    val subState by viewModel.subState.collectAsState()
    val deleting by viewModel.deleting.collectAsState()
    val deleteError by viewModel.deleteError.collectAsState()
    val selected = data.selected
    val settings = selected?.linkSettings()
    val vless = settings?.let { HopUriBuilder.buildHop1Uri(it) }
    var confirmDelete by remember { mutableStateOf(false) }
    var confirmDeleteSub by remember { mutableStateOf(false) }
    // Short screens (large display size) get a smaller dial and tighter gaps.
    val compact = LocalConfiguration.current.screenHeightDp < 760
    var showUuid by remember { mutableStateOf(false) }

    LaunchedEffect(Unit) { viewModel.startListeningMagicState() }
    DisposableEffect(Unit) { onDispose { viewModel.stopListeningMagicState() } }
    // Asks again when a Worker is added or a token changes accounts.
    LaunchedEffect(data.workers.map { it.accountId }.toSet()) { viewModel.refreshUsage() }
    // Closes a delete dialog once its entry is gone.
    LaunchedEffect(selected?.id) { confirmDelete = false }
    LaunchedEffect(data.sub == null) { confirmDeleteSub = false }

    fun copy(value: String) {
        clipboard.setText(AnnotatedString(value))
        Toast.makeText(context, context.getString(R.string.copied), Toast.LENGTH_SHORT).show()
    }

    val ready = connection.magicInstalled && connection.magicApiLevel >= 2

    Scaffold(
        topBar = {
            CenterAlignedTopAppBar(
                title = { Text("VLESS Serverless", fontWeight = FontWeight.SemiBold) },
                actions = {
                    IconButton(onClick = { viewModel.refreshUsage() }) {
                        Icon(Icons.Filled.Refresh, stringResource(R.string.refresh_usage))
                    }
                    IconButton(onClick = onOpenSettings, enabled = selected != null) { Icon(Icons.Filled.Settings, stringResource(R.string.settings)) }
                }
            )
        }
    ) { padding ->
        Column(
            Modifier.fillMaxSize().padding(padding).verticalScroll(rememberScrollState())
                .padding(horizontal = 24.dp, vertical = 16.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            if (!ready) {
                Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.errorContainer)) {
                    Text(
                        if (!connection.magicInstalled) stringResource(R.string.magic_missing)
                        else stringResource(R.string.magic_old),
                        Modifier.fillMaxWidth().padding(16.dp),
                        textAlign = TextAlign.Center
                    )
                }
            }

            Spacer(Modifier.height(if (compact) 8.dp else 24.dp))
            PowerDial(
                compact = compact,
                connected = connection.connected,
                enabled = ready && (connection.connected || vless != null),
                onClick = {
                    activity?.let {
                        if (connection.connected) viewModel.disconnect(it)
                        else selected?.let { worker -> viewModel.connect(it, worker) }
                    }
                }
            )
            Spacer(Modifier.height(20.dp))
            Text(
                if (connection.connected) stringResource(R.string.connected) else stringResource(R.string.disconnected),
                style = MaterialTheme.typography.headlineSmall,
                fontWeight = FontWeight.Bold,
                color = if (connection.connected) MaterialTheme.colorScheme.tertiary
                    else MaterialTheme.colorScheme.onSurface
            )
            Text(
                if (connection.connected && connection.sessionName.isNotEmpty()) connection.sessionName
                    else stringResource(R.string.tap_hint),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center
            )
            Spacer(Modifier.height(if (compact) 16.dp else 32.dp))

            Text(
                stringResource(R.string.workers_title),
                Modifier.fillMaxWidth(),
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.Bold
            )
            Spacer(Modifier.height(8.dp))
            if (data.workers.isEmpty()) Text(stringResource(R.string.no_workers))
            data.workers.forEach { worker ->
                WorkerCard(worker, worker.id == selected?.id, usage[worker.accountId]) { viewModel.select(worker.id) }
                Spacer(Modifier.height(8.dp))
            }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(onClick = onAddWorker, enabled = !deployState.busy, modifier = Modifier.weight(1f)) {
                    Icon(Icons.Filled.Add, null)
                    Text(stringResource(R.string.add_worker))
                }
                OutlinedButton(
                    onClick = {
                        viewModel.clearResults()
                        confirmDelete = true
                    },
                    enabled = selected != null && !deployState.busy,
                    modifier = Modifier.weight(1f)
                ) {
                    Icon(Icons.Filled.Remove, null)
                    Text(stringResource(R.string.delete_worker))
                }
            }
            if (deployState.busy) LinearProgressIndicator(Modifier.fillMaxWidth().padding(top = 8.dp))

            if (selected != null) {
                Spacer(Modifier.height(16.dp))
                Card(
                    Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(20.dp),
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant)
                ) {
                    Column(Modifier.padding(vertical = 8.dp)) {
                        val worker = selected.domain
                        InfoRow("Worker", worker ?: stringResource(R.string.not_deployed), worker?.let { { copy(it) } })
                        InfoRow(
                            stringResource(R.string.address),
                            selected.address.ifBlank { worker ?: stringResource(R.string.not_set) }
                        )
                        InfoRow(
                            "Spoof SNI",
                            settings?.let { HopUriBuilder.effectiveSpoof(it) } ?: stringResource(R.string.not_used)
                        )
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Box(Modifier.weight(1f)) {
                                InfoRow(
                                    "UUID",
                                    if (showUuid) selected.uuid else "•••••••• " + selected.uuid.takeLast(4),
                                    { copy(selected.uuid) }
                                )
                            }
                            IconButton(onClick = { showUuid = !showUuid }) {
                                Icon(
                                    if (showUuid) Icons.Filled.VisibilityOff else Icons.Filled.Visibility,
                                    if (showUuid) stringResource(R.string.hide_uuid) else stringResource(R.string.show_uuid)
                                )
                            }
                        }
                    }
                }
            }

            Spacer(Modifier.height(20.dp))
            Button(
                onClick = {
                    if (activity != null && selected != null && !viewModel.importToMagic(activity, selected)) {
                        Toast.makeText(context, context.getString(R.string.open_failed), Toast.LENGTH_LONG).show()
                    }
                },
                enabled = connection.magicInstalled && settings != null,
                modifier = Modifier.fillMaxWidth().height(52.dp)
            ) {
                Icon(Icons.Filled.AddLink, null)
                Spacer(Modifier.width(8.dp))
                Text(stringResource(R.string.add_to_magic))
            }
            Spacer(Modifier.height(8.dp))
            OutlinedButton(
                onClick = { vless?.let { copy(it) } },
                enabled = vless != null,
                modifier = Modifier.fillMaxWidth().height(52.dp)
            ) {
                Icon(Icons.Filled.ContentCopy, null)
                Spacer(Modifier.width(8.dp))
                Text(stringResource(R.string.copy_link))
            }

            HorizontalDivider(Modifier.padding(vertical = 24.dp))
            Text(
                stringResource(R.string.sub_title),
                Modifier.fillMaxWidth(),
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.Bold
            )
            Spacer(Modifier.height(8.dp))
            val sub = data.sub
            if (sub == null) {
                Text(stringResource(R.string.sub_help), style = MaterialTheme.typography.bodySmall)
                OutlinedButton(onClick = onAddSub, modifier = Modifier.fillMaxWidth()) {
                    Icon(Icons.Filled.Add, null)
                    Text(stringResource(R.string.add_sub))
                }
            } else {
                val url = sub.url
                val stale = remember(data) { sub.published != SubScript.links(data.workers) }
                Text(url ?: stringResource(R.string.not_ready, sub.scriptName), style = MaterialTheme.typography.bodyMedium)
                Text(
                    stringResource(if (stale) R.string.sub_stale else R.string.sub_current),
                    style = MaterialTheme.typography.bodySmall,
                    color = if (stale) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant
                )
                (subState as? DeployState.Error)?.let { Text(it.message, color = MaterialTheme.colorScheme.error) }
                if (subState.busy) LinearProgressIndicator(Modifier.fillMaxWidth())
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceEvenly) {
                    TextButton(onClick = { url?.let { copy(it) } }, enabled = url != null) {
                        Text(stringResource(R.string.copy))
                    }
                    TextButton(
                        onClick = { activity?.let { a -> url?.let { MagicV2Ray.importSubscription(a, it) } } },
                        enabled = url != null && connection.magicInstalled
                    ) { Text(stringResource(R.string.add_to_magic_short)) }
                    TextButton(onClick = { viewModel.syncSub() }, enabled = stale && !subState.busy) {
                        Text(stringResource(R.string.sync))
                    }
                    TextButton(
                        onClick = {
                            viewModel.clearResults()
                            confirmDeleteSub = true
                        },
                        enabled = !subState.busy
                    ) { Text(stringResource(R.string.delete)) }
                }
            }

            if (confirmDelete && selected != null) {
                DeleteDialog(
                    selected.scriptName, deleting, deleteError,
                    onDelete = { viewModel.deleteWorker(selected.id, it) },
                    onDismiss = { confirmDelete = false }
                )
            }
            data.sub?.let {
                if (confirmDeleteSub) {
                    DeleteDialog(
                        it.scriptName, deleting, deleteError,
                        onDelete = { localOnly -> viewModel.deleteSub(localOnly) },
                        onDismiss = { confirmDeleteSub = false }
                    )
                }
            }
        }
    }
}

/** Two rings around the power button; they turn green once traffic goes through the Worker. */
@Composable
private fun PowerDial(compact: Boolean, connected: Boolean, enabled: Boolean, onClick: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    val accent = if (connected) colors.tertiary else colors.primary
    Box(
        Modifier.size(if (compact) 168.dp else 232.dp).alpha(if (enabled) 1f else 0.4f)
            .border(BorderStroke(1.dp, accent.copy(alpha = 0.25f)), CircleShape)
            .padding(if (compact) 14.dp else 20.dp)
            .border(BorderStroke(2.dp, accent.copy(alpha = 0.55f)), CircleShape)
            .padding(if (compact) 14.dp else 20.dp)
            .clip(CircleShape)
            .background(if (connected) colors.tertiaryContainer else colors.primaryContainer)
            .clickable(enabled = enabled, onClick = onClick),
        contentAlignment = Alignment.Center
    ) {
        Icon(
            Icons.Filled.PowerSettingsNew,
            if (connected) stringResource(R.string.disconnect) else stringResource(R.string.connect),
            Modifier.size(if (compact) 48.dp else 64.dp),
            tint = if (connected) colors.onTertiaryContainer else colors.onPrimaryContainer
        )
    }
}

@Composable
private fun InfoRow(label: String, value: String, onClick: (() -> Unit)? = null) {
    Column(
        Modifier.fillMaxWidth()
            .clickable(enabled = onClick != null) { onClick?.invoke() }
            .padding(horizontal = 20.dp, vertical = 10.dp)
    ) {
        Text(label, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Text(value, style = MaterialTheme.typography.bodyLarge, maxLines = 2, overflow = TextOverflow.Ellipsis)
    }
}
