package com.huskydg.serverless.ui.settings

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.huskydg.serverless.R
import com.huskydg.serverless.ServerlessViewModel
import com.huskydg.serverless.net.HopUriBuilder

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SettingsScreen(viewModel: ServerlessViewModel, onBack: () -> Unit, onLogout: () -> Unit) {
    val store = viewModel.store()
    val cloudflareAccount by viewModel.cloudflareAccount.collectAsState()

    var address by remember { mutableStateOf(store.hop1Address ?: store.workerDomain ?: "") }
    var spoofEnabled by remember { mutableStateOf(store.spoofEnabled) }
    var spoofDomain by remember { mutableStateOf(store.spoofDomain ?: "") }
    var spoofMethod by remember { mutableStateOf(store.spoofMethod) }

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
                value = address,
                onValueChange = {
                    address = it
                    store.hop1Address = it
                },
                label = { Text("Address") },
                singleLine = true,
                supportingText = {
                    Text(if (isIp) stringResource(R.string.detected_ip) else stringResource(R.string.detected_domain))
                },
                modifier = Modifier.fillMaxWidth()
            )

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
                            store.spoofEnabled = it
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
                                store.spoofDomain = it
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
                                store.spoofMethod = it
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
            Text(stringResource(R.string.worker_info), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
            Spacer(Modifier.height(8.dp))
            Text("Domain: ${store.workerDomain ?: stringResource(R.string.not_deployed)}", style = MaterialTheme.typography.bodyMedium)
            Text("UUID: ${store.hop1Uuid}", style = MaterialTheme.typography.bodyMedium)

            Spacer(Modifier.height(24.dp))
            HorizontalDivider()
            Spacer(Modifier.height(20.dp))
            Text(stringResource(R.string.cf_account), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
            Spacer(Modifier.height(8.dp))
            if (cloudflareAccount != null) {
                Text(cloudflareAccount!!.name, style = MaterialTheme.typography.bodyMedium)
                Spacer(Modifier.height(8.dp))
                OutlinedButton(onClick = {
                    viewModel.logoutCloudflare()
                    onLogout()
                }) { Text(stringResource(R.string.log_out)) }
            } else {
                Text(
                    stringResource(R.string.not_logged_in),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.outline
                )
            }
        }
    }
}
