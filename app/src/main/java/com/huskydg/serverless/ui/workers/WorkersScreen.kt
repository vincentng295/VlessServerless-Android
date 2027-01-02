package com.huskydg.serverless.ui.workers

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
import com.huskydg.serverless.DeployState
import com.huskydg.serverless.net.MagicV2Ray
import com.huskydg.serverless.ServerlessViewModel
import com.huskydg.serverless.net.HopUriBuilder
import com.huskydg.serverless.net.SubScript
import com.huskydg.serverless.ui.DeleteDialog

/** Adding, choosing and deleting Workers, their request counts and the subscription Worker. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun WorkersScreen(viewModel: ServerlessViewModel, onAddWorker: () -> Unit, onAddSub: () -> Unit) {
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
    var confirmDelete by remember { mutableStateOf(false) }
    var confirmDeleteSub by remember { mutableStateOf(false) }

    // Asks again when a Worker is added or a token changes accounts.
    LaunchedEffect(data.workers.map { it.accountId }.toSet()) { viewModel.refreshUsage() }
    // Closes a delete dialog once its entry is gone.
    LaunchedEffect(selected?.id) { confirmDelete = false }
    LaunchedEffect(data.sub == null) { confirmDeleteSub = false }

    fun copy(value: String) {
        clipboard.setText(AnnotatedString(value))
        Toast.makeText(context, context.getString(R.string.copied), Toast.LENGTH_SHORT).show()
    }

    val wide = isWideScreen()

    Scaffold(
        contentWindowInsets = WindowInsets(0, 0, 0, 0),
        topBar = {
            CenterAlignedTopAppBar(
                title = { Text(stringResource(R.string.nav_workers), fontWeight = FontWeight.SemiBold) },
                actions = {
                    IconButton(onClick = onAddWorker, enabled = !deployState.busy) {
                        Icon(Icons.Filled.Add, stringResource(R.string.add_worker))
                    }
                    IconButton(
                        onClick = {
                            viewModel.clearResults()
                            confirmDelete = true
                        },
                        enabled = selected != null && !deployState.busy
                    ) {
                        Icon(Icons.Filled.Delete, stringResource(R.string.delete_worker))
                    }
                    IconButton(onClick = { viewModel.refreshUsage() }) {
                        Icon(Icons.Filled.Refresh, stringResource(R.string.refresh_usage))
                    }
                }
            )
        }
    ) { padding ->
        val list: @Composable ColumnScope.() -> Unit = {
            if (data.workers.isEmpty()) Text(stringResource(R.string.no_workers))
            data.workers.forEach { worker ->
                WorkerCard(worker, worker.id == selected?.id, usage[worker.accountId]) { viewModel.select(worker.id) }
                Spacer(Modifier.height(8.dp))
            }
            if (deployState.busy) LinearProgressIndicator(Modifier.fillMaxWidth().padding(top = 8.dp))
        }
        val subscription: @Composable ColumnScope.() -> Unit = {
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
        }

        if (wide) {
            Row(
                Modifier.fillMaxSize().padding(padding).padding(horizontal = 24.dp),
                horizontalArrangement = Arrangement.spacedBy(24.dp)
            ) {
                listOf(list, subscription).forEach { pane ->
                    Column(
                        Modifier.weight(1f).fillMaxHeight().verticalScroll(rememberScrollState())
                            .padding(vertical = 8.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        content = pane
                    )
                }
            }
        } else {
            Column(
                Modifier.fillMaxSize().padding(padding).verticalScroll(rememberScrollState())
                    .padding(horizontal = 24.dp, vertical = 16.dp),
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                list()
                HorizontalDivider(Modifier.padding(vertical = 24.dp))
                subscription()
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
