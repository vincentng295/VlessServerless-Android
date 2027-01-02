package com.huskydg.serverless.ui.settings

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.huskydg.serverless.DeployState
import com.huskydg.serverless.data.Worker
import com.huskydg.serverless.R
import com.huskydg.serverless.ServerlessViewModel
import com.huskydg.serverless.net.HopUriBuilder
import com.huskydg.serverless.ui.NewUuidOption

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SettingsScreen(viewModel: ServerlessViewModel, onBack: () -> Unit) {
    val data by viewModel.data.collectAsState()
    // Nothing to edit once the last Worker is gone.
    val worker = data.selected ?: return
    fun update(change: (Worker) -> Worker) = viewModel.updateWorker(worker.id, change)

    var name by remember(worker.id) { mutableStateOf(worker.name) }
    var address by remember(worker.id) { mutableStateOf(worker.address) }
    var path by remember(worker.id) { mutableStateOf(worker.path) }
    var masquerade by remember(worker.id) { mutableStateOf(worker.masquerade) }
    var transport by remember(worker.id) { mutableStateOf(worker.transport) }
    var spoofEnabled by remember(worker.id) { mutableStateOf(worker.spoofEnabled) }
    var spoofDomain by remember(worker.id) { mutableStateOf(worker.spoofDomain) }
    var spoofMethod by remember(worker.id) { mutableStateOf(worker.spoofMethod) }
    var newToken by remember(worker.id) { mutableStateOf("") }

    val deployState by viewModel.deployState.collectAsState()
    val deploying = deployState.busy
    var confirmRedeploy by rememberSaveable { mutableStateOf(false) }
    var newUuid by rememberSaveable { mutableStateOf(false) }
    DisposableEffect(Unit) {
        onDispose {
            viewModel.clearResults()
            // Names and addresses are part of the links, so the subscription follows on the way out.
            viewModel.syncSub()
        }
    }

    val isIp = remember(address) { HopUriBuilder.isIpLiteral(address) }

    Scaffold(topBar = {
        TopAppBar(
            title = { Text(stringResource(R.string.settings)) },
            navigationIcon = {
                IconButton(onClick = onBack) {
                    Icon(Icons.AutoMirrored.Filled.ArrowBack, stringResource(R.string.back))
                }
            }
        )
    }) { padding ->
        Column(
            Modifier.fillMaxSize().padding(padding).consumeWindowInsets(padding).imePadding()
                .verticalScroll(rememberScrollState()).padding(20.dp)
        ) {

            Text(stringResource(R.string.server_address_title), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
            Spacer(Modifier.height(4.dp))
            Text(
                stringResource(R.string.server_address_help),
                style = MaterialTheme.typography.bodySmall
            )
            Spacer(Modifier.height(12.dp))
            OutlinedTextField(
                value = name,
                onValueChange = {
                    name = it.take(40)
                    update { w -> w.copy(name = name.ifBlank { w.scriptName }) }
                },
                label = { Text(stringResource(R.string.display_name)) },
                supportingText = { Text(stringResource(R.string.display_name_help)) },
                singleLine = true,
                modifier = Modifier.fillMaxWidth()
            )
            Spacer(Modifier.height(12.dp))
            OutlinedTextField(
                value = address,
                onValueChange = {
                    address = it
                    update { w -> w.copy(address = it) }
                },
                label = { Text("Address") },
                placeholder = { Text(worker.domain.orEmpty()) },
                singleLine = true,
                supportingText = {
                    Text(if (isIp) stringResource(R.string.detected_ip) else stringResource(R.string.detected_domain))
                },
                modifier = Modifier.fillMaxWidth()
            )
            Spacer(Modifier.height(12.dp))
            OutlinedTextField(
                value = path,
                onValueChange = {
                    path = it
                    update { w -> w.copy(path = it) }
                },
                label = { Text("Path") },
                placeholder = { Text(HopUriBuilder.DEFAULT_PATH) },
                supportingText = { Text(stringResource(R.string.path_help)) },
                singleLine = true,
                modifier = Modifier.fillMaxWidth()
            )
            Spacer(Modifier.height(12.dp))
            OutlinedTextField(
                value = masquerade,
                onValueChange = {
                    masquerade = it
                    update { w -> w.copy(masquerade = it) }
                },
                label = { Text(stringResource(R.string.masquerade_label)) },
                placeholder = { Text(HopUriBuilder.DEFAULT_MASQUERADE) },
                supportingText = { Text(stringResource(R.string.masquerade_help)) },
                singleLine = true,
                modifier = Modifier.fillMaxWidth()
            )

            Spacer(Modifier.height(20.dp))
            HorizontalDivider()
            Spacer(Modifier.height(20.dp))

            Text(stringResource(R.string.transport_title), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
            Spacer(Modifier.height(8.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                listOf(
                    HopUriBuilder.TRANSPORT_WS to "WebSocket",
                    HopUriBuilder.TRANSPORT_XHTTP to "XHTTP"
                ).forEach { (value, label) ->
                    FilterChip(
                        selected = transport == value,
                        onClick = {
                            transport = value
                            update { w -> w.copy(transport = value) }
                        },
                        label = { Text(label) }
                    )
                }
            }
            Text(stringResource(R.string.transport_help), style = MaterialTheme.typography.bodySmall)

            Spacer(Modifier.height(20.dp))
            HorizontalDivider()
            Spacer(Modifier.height(20.dp))

            Column {
                Row(
                    Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text("Spoof SNI", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                    Switch(
                        checked = spoofEnabled,
                        onCheckedChange = {
                            spoofEnabled = it
                            update { w -> w.copy(spoofEnabled = it) }
                        }
                    )
                }
                Spacer(Modifier.height(8.dp))
                AnimatedVisibility(visible = spoofEnabled) {
                    Column {
                        OutlinedTextField(
                            value = spoofDomain,
                            onValueChange = {
                                spoofDomain = it
                                update { w -> w.copy(spoofDomain = it) }
                            },
                            label = { Text(stringResource(if (isIp) R.string.spoof_label_ip else R.string.spoof_label)) },
                            isError = isIp && spoofDomain.isBlank(),
                            placeholder = { Text("www.speedtest.net") },
                            supportingText = {
                                Text(
                                    stringResource(
                                        when {
                                            !isIp -> R.string.spoof_help
                                            spoofDomain.isBlank() -> R.string.spoof_required
                                            else -> R.string.spoof_help_ip
                                        }
                                    )
                                )
                            },
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth()
                        )
                        Spacer(Modifier.height(12.dp))
                        OutlinedTextField(
                            value = spoofMethod,
                            onValueChange = {
                                spoofMethod = it
                                update { w -> w.copy(spoofMethod = it) }
                            },
                            label = { Text("Spoof method") },
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth()
                        )
                    }
                }
            }

            Spacer(Modifier.height(24.dp))
            HorizontalDivider()
            Spacer(Modifier.height(20.dp))
            // Always offered: it also updates the Worker script, rotates the keys and retries a failed deploy.
            Button(
                onClick = {
                    newUuid = false
                    confirmRedeploy = true
                },
                enabled = !deploying && worker.apiToken.isNotEmpty(),
                modifier = Modifier.fillMaxWidth()
            ) { Text(stringResource(R.string.redeploy)) }
            when (val ds = deployState) {
                is DeployState.Deploying, is DeployState.Verifying -> {
                    Spacer(Modifier.height(8.dp))
                    LinearProgressIndicator(Modifier.fillMaxWidth())
                    Text(stringResource(if (ds is DeployState.Deploying) R.string.deploying else R.string.verifying_worker))
                }
                is DeployState.Done -> {
                    Spacer(Modifier.height(8.dp))
                    Text(stringResource(R.string.redeploy_done), color = MaterialTheme.colorScheme.primary)
                }
                is DeployState.Error -> {
                    Spacer(Modifier.height(8.dp))
                    Text(ds.message, color = MaterialTheme.colorScheme.error)
                }
                DeployState.Idle -> {}
            }
            if (confirmRedeploy) {
                AlertDialog(
                    onDismissRequest = { confirmRedeploy = false },
                    title = { Text(stringResource(R.string.redeploy)) },
                    text = {
                        Column {
                            Text(stringResource(R.string.redeploy_warning))
                            Spacer(Modifier.height(8.dp))
                            NewUuidOption(checked = newUuid, enabled = true, onCheckedChange = { newUuid = it })
                        }
                    },
                    confirmButton = {
                        TextButton(onClick = {
                            confirmRedeploy = false
                            viewModel.deploy(worker, null, newUuid)
                        }) { Text(stringResource(R.string.redeploy)) }
                    },
                    dismissButton = {
                        TextButton(onClick = { confirmRedeploy = false }) { Text(stringResource(R.string.close)) }
                    }
                )
            }

            Spacer(Modifier.height(24.dp))
            HorizontalDivider()
            Spacer(Modifier.height(20.dp))
            Text(stringResource(R.string.worker_info), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
            Spacer(Modifier.height(8.dp))
            Text("Worker: ${worker.scriptName}", style = MaterialTheme.typography.bodyMedium)
            Text("Domain: ${worker.domain ?: stringResource(R.string.not_deployed)}", style = MaterialTheme.typography.bodyMedium)
            Text("UUID: ${worker.uuid}", style = MaterialTheme.typography.bodyMedium)

            Spacer(Modifier.height(24.dp))
            HorizontalDivider()
            Spacer(Modifier.height(20.dp))
            Text(stringResource(R.string.cf_account), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
            Spacer(Modifier.height(8.dp))
            Text(worker.accountName, style = MaterialTheme.typography.bodyMedium)
            OutlinedTextField(
                value = newToken,
                onValueChange = { newToken = it },
                label = { Text(stringResource(R.string.new_token)) },
                supportingText = { Text(stringResource(R.string.new_token_help)) },
                visualTransformation = androidx.compose.ui.text.input.PasswordVisualTransformation(),
                singleLine = true,
                modifier = Modifier.fillMaxWidth()
            )
            OutlinedButton(
                enabled = newToken.isNotBlank() && !deploying,
                onClick = {
                    viewModel.replaceToken(worker.accountId, newToken.trim())
                    newToken = ""
                }
            ) { Text(stringResource(R.string.save)) }
        }
    }
}
