package com.huskydg.serverless.ui.home

import com.huskydg.serverless.ui.isWideScreen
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
import com.huskydg.serverless.ServerlessViewModel
import com.huskydg.serverless.data.RR_MIN_NODES
import com.huskydg.serverless.net.HopUriBuilder

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun HomeScreen(viewModel: ServerlessViewModel, onOpenWorkers: () -> Unit) {
    val connection by viewModel.connection.collectAsState()
    val context = LocalContext.current
    val activity = context as? Activity
    val clipboard = LocalClipboardManager.current
    val data by viewModel.data.collectAsState()
    val selected = data.selected
    val settings = selected?.linkSettings()
    val vless = settings?.let { HopUriBuilder.buildHop1Uri(it) }
    val wide = isWideScreen()
    // Short screens (large display size) get a smaller dial and tighter gaps.
    val compact = LocalConfiguration.current.screenHeightDp < 760
    var showUuid by remember { mutableStateOf(false) }

    LaunchedEffect(Unit) { viewModel.startListeningMagicState() }
    DisposableEffect(Unit) { onDispose { viewModel.stopListeningMagicState() } }
    fun copy(value: String) {
        clipboard.setText(AnnotatedString(value))
        Toast.makeText(context, context.getString(R.string.copied), Toast.LENGTH_SHORT).show()
    }

    val roundRobin = data.roundRobin && selected != null
    val ready = connection.magicInstalled && connection.magicApiLevel >= 2
    val canConnect = if (roundRobin) connection.magicPolicyGroup && data.rrWorkers.size >= RR_MIN_NODES
        else vless != null

    Scaffold(
        contentWindowInsets = WindowInsets(0, 0, 0, 0),
        topBar = {
            CenterAlignedTopAppBar(
                title = { Text("VLESS Serverless", fontWeight = FontWeight.SemiBold) }
            )
        }
    ) { padding ->
        val status: @Composable ColumnScope.() -> Unit = {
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
                enabled = ready && (connection.connected || canConnect),
                onClick = {
                    activity?.let {
                        if (connection.connected) viewModel.disconnect(it)
                        else if (roundRobin) viewModel.connectRoundRobin(it)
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
        }
        val details: @Composable ColumnScope.() -> Unit = {
            if (selected == null) {
                Text(stringResource(R.string.no_workers), textAlign = TextAlign.Center)
                Button(onClick = onOpenWorkers) { Text(stringResource(R.string.nav_workers)) }
            }

            if (selected != null) {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    FilterChip(
                        selected = !roundRobin,
                        onClick = { viewModel.setRoundRobin(false) },
                        label = { Text(stringResource(R.string.mode_single)) }
                    )
                    FilterChip(
                        selected = roundRobin,
                        onClick = { viewModel.setRoundRobin(true) },
                        label = { Text("Round robin") }
                    )
                }
            }

            if (roundRobin) {
                Spacer(Modifier.height(8.dp))
                RoundRobinCard(
                    data = data,
                    supported = !connection.magicInstalled || connection.magicPolicyGroup,
                    onTransport = viewModel::setRrTransport,
                    onToggle = viewModel::toggleRrWorker,
                    onSelectAll = viewModel::selectAllRrWorkers
                )
            }

            if (selected != null && !roundRobin) {
                Spacer(Modifier.height(16.dp))
                Card(
                    Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(20.dp),
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant)
                ) {
                    Column(Modifier.padding(vertical = 8.dp)) {
                        val worker = selected.domain
                        InfoRow(stringResource(R.string.current_worker), selected.name, onOpenWorkers)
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

            // A group only exists for the session, so there is no single link to add or copy.
            if (!roundRobin) {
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
            }
        }

        if (wide) {
            Row(
                Modifier.fillMaxSize().padding(padding).padding(horizontal = 24.dp),
                horizontalArrangement = Arrangement.spacedBy(24.dp)
            ) {
                Column(
                    Modifier.weight(1f).fillMaxHeight().verticalScroll(rememberScrollState())
                        .padding(vertical = 8.dp),
                    verticalArrangement = Arrangement.Center,
                    horizontalAlignment = Alignment.CenterHorizontally,
                    content = status
                )
                Column(
                    Modifier.weight(1.2f).fillMaxHeight().verticalScroll(rememberScrollState())
                        .padding(vertical = 8.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    content = details
                )
            }
        } else {
            Column(
                Modifier.fillMaxSize().padding(padding).verticalScroll(rememberScrollState())
                    .padding(horizontal = 24.dp, vertical = 16.dp),
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                status()
                details()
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
