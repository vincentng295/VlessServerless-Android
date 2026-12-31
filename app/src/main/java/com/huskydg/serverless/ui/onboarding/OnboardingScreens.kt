package com.huskydg.serverless.ui.onboarding

import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.huskydg.serverless.R
import com.huskydg.serverless.DeployState
import com.huskydg.serverless.ServerlessViewModel
import com.huskydg.serverless.net.CloudflareClient
import com.huskydg.serverless.ui.NewUuidOption

@Composable
fun IntroScreen(onNext: () -> Unit) {
    Scaffold(bottomBar = {
        Box(Modifier.fillMaxWidth().padding(24.dp)) {
            Button(onClick = onNext, modifier = Modifier.fillMaxWidth()) { Text(stringResource(R.string.next)) }
        }
    }) { padding ->
        Column(
            Modifier.fillMaxSize().padding(padding).verticalScroll(rememberScrollState()).padding(24.dp),
            verticalArrangement = Arrangement.Center,
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Icon(Icons.Filled.Public, null, Modifier.size(96.dp), tint = MaterialTheme.colorScheme.primary)
            Spacer(Modifier.height(24.dp))
            Text("VLESS Serverless", style = MaterialTheme.typography.headlineMedium, fontWeight = FontWeight.Bold)
            Spacer(Modifier.height(12.dp))
            Text(
                stringResource(R.string.intro),
                style = MaterialTheme.typography.bodyLarge,
                textAlign = androidx.compose.ui.text.style.TextAlign.Center
            )
        }
    }
}

@Composable
fun ChainExplainScreen(onNext: () -> Unit) {
    Scaffold(bottomBar = {
        Box(Modifier.fillMaxWidth().padding(24.dp)) {
            Button(onClick = onNext, modifier = Modifier.fillMaxWidth()) { Text(stringResource(R.string.next)) }
        }
    }) { padding ->
        Column(Modifier.fillMaxSize().padding(padding).verticalScroll(rememberScrollState()).padding(24.dp)) {
            Text(stringResource(R.string.how_it_works), style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold)
            Spacer(Modifier.height(16.dp))
            ChainStep(1, stringResource(R.string.phone), stringResource(R.string.phone_desc))
            ChainArrow()
            ChainStep(2, "Cloudflare Workers", stringResource(R.string.worker_desc))
            Spacer(Modifier.height(16.dp))
            Text(
                stringResource(R.string.limits),
                style = MaterialTheme.typography.bodyMedium
            )
        }
    }
}

@Composable
private fun ChainStep(n: Int, title: String, desc: String) {
    Card(Modifier.fillMaxWidth()) {
        Row(Modifier.padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
            Surface(shape = CircleShape, color = MaterialTheme.colorScheme.primaryContainer) {
                Box(Modifier.size(36.dp), contentAlignment = Alignment.Center) { Text("$n") }
            }
            Spacer(Modifier.width(16.dp))
            Column {
                Text(title, fontWeight = FontWeight.SemiBold)
                Text(desc, style = MaterialTheme.typography.bodySmall)
            }
        }
    }
}

@Composable
private fun ChainArrow() {
    Box(Modifier.fillMaxWidth().padding(vertical = 4.dp), contentAlignment = Alignment.Center) {
        Icon(Icons.Filled.ArrowDownward, null, tint = MaterialTheme.colorScheme.outline)
    }
}

@Composable
fun CloudflareTokenScreen(viewModel: ServerlessViewModel, onDeployed: () -> Unit) {
    val context = LocalContext.current
    val store = viewModel.store()
    val loggedInAccount by viewModel.cloudflareAccount.collectAsState()
    var token by remember { mutableStateOf(store.cloudflareToken ?: "") }
    var accounts by remember { mutableStateOf<List<CloudflareClient.Account>>(emptyList()) }
    var selectedAccount by remember {
        mutableStateOf(loggedInAccount?.let { CloudflareClient.Account(it.id, it.name) })
    }
    var subdomainPrefix by remember { mutableStateOf("") }
    var workerName by rememberSaveable { mutableStateOf(store.workerName) }
    // A workers.dev host label: a-z, 0-9 and inner hyphens, at most 63 characters.
    val workerNameValid = workerName.matches(Regex("[a-z0-9]([a-z0-9-]{0,61}[a-z0-9])?"))
    var newUuid by rememberSaveable { mutableStateOf(false) }
    // Only a set-up that already deployed a Worker has a UUID worth keeping.
    val deployedBefore = remember { store.workerPath != null || store.workerDomain != null }
    var loadingAccounts by remember { mutableStateOf(false) }
    var accountError by remember { mutableStateOf<String?>(null) }
    val deployState by viewModel.deployState.collectAsState()

    LaunchedEffect(deployState) {
        if (deployState is DeployState.Done) onDeployed()
    }

    Scaffold { padding ->
        Column(
            Modifier.fillMaxSize().padding(padding).consumeWindowInsets(padding).imePadding()
                .verticalScroll(rememberScrollState()).padding(24.dp),
        ) {
            Text(stringResource(R.string.connect_cf), style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold)
            Spacer(Modifier.height(8.dp))
            Text(
                stringResource(R.string.token_help),
                style = MaterialTheme.typography.bodyMedium
            )
            Spacer(Modifier.height(8.dp))
            var showGuide by rememberSaveable { mutableStateOf(false) }
            TextButton(onClick = { showGuide = true }) { Text(stringResource(R.string.token_guide)) }
            if (showGuide) TokenGuideDialog(onDismiss = { showGuide = false })
            TextButton(onClick = {
                context.startActivity(
                    Intent(Intent.ACTION_VIEW, Uri.parse("https://dash.cloudflare.com/profile/api-tokens"))
                )
            }) { Text(stringResource(R.string.open_token_page)) }

            if (loggedInAccount != null) {
                Spacer(Modifier.height(16.dp))
                Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.secondaryContainer)) {
                    Row(
                        Modifier.fillMaxWidth().padding(16.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Column {
                            Text(stringResource(R.string.logged_in), style = MaterialTheme.typography.bodySmall)
                            Text(loggedInAccount!!.name, fontWeight = FontWeight.SemiBold)
                        }
                        TextButton(onClick = {
                            viewModel.logoutCloudflare()
                            token = ""
                            accounts = emptyList()
                            selectedAccount = null
                        }) { Text(stringResource(R.string.log_out)) }
                    }
                }
            }

            Spacer(Modifier.height(16.dp))
            OutlinedTextField(
                value = token,
                onValueChange = { token = it; accounts = emptyList(); selectedAccount = null },
                label = { Text("Cloudflare API Token") },
                visualTransformation = androidx.compose.ui.text.input.PasswordVisualTransformation(),
                modifier = Modifier.fillMaxWidth(),
                singleLine = true
            )
            Spacer(Modifier.height(12.dp))
            Button(
                onClick = {
                    loadingAccounts = true
                    accountError = null
                    viewModel.listCloudflareAccounts(token) { result ->
                        loadingAccounts = false
                        result.onSuccess { list ->
                            accounts = list
                            if (list.size == 1) {
                                selectedAccount = list[0]
                                viewModel.saveCloudflareLogin(token, list[0])
                            }
                        }
                        result.onFailure { accountError = it.message }
                    }
                },
                enabled = token.isNotBlank() && !loadingAccounts,
                modifier = Modifier.fillMaxWidth()
            ) {
                if (loadingAccounts) CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp)
                else Text(stringResource(R.string.check_token))
            }
            accountError?.let {
                Spacer(Modifier.height(8.dp))
                Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
            }

            if (accounts.isNotEmpty()) {
                Spacer(Modifier.height(16.dp))
                Text(stringResource(R.string.choose_account), fontWeight = FontWeight.SemiBold)
                accounts.forEach { acc ->
                    Row(
                        Modifier.fillMaxWidth().clickable {
                            selectedAccount = acc
                            viewModel.saveCloudflareLogin(token, acc)
                        },
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        RadioButton(
                            selected = selectedAccount?.id == acc.id,
                            onClick = {
                                selectedAccount = acc
                                viewModel.saveCloudflareLogin(token, acc)
                            }
                        )
                        Text(acc.name)
                    }
                }
            }

            if (selectedAccount != null) {
                Spacer(Modifier.height(12.dp))
                OutlinedTextField(
                    value = workerName,
                    onValueChange = { input ->
                        workerName = input.lowercase().filter { it in 'a'..'z' || it in '0'..'9' || it == '-' }.take(63)
                    },
                    label = { Text(stringResource(R.string.worker_name_label)) },
                    supportingText = { Text(stringResource(R.string.worker_name_help)) },
                    isError = !workerNameValid,
                    modifier = Modifier.fillMaxWidth(),
                    singleLine = true
                )
                Spacer(Modifier.height(12.dp))
                OutlinedTextField(
                    value = subdomainPrefix,
                    onValueChange = { subdomainPrefix = it.filter { c -> c.isLetterOrDigit() || c == '-' }.lowercase() },
                    label = { Text(stringResource(R.string.subdomain_label)) },
                    placeholder = { Text(stringResource(R.string.subdomain_hint)) },
                    modifier = Modifier.fillMaxWidth(),
                    singleLine = true
                )
            }

            if (selectedAccount != null && deployedBefore) {
                Spacer(Modifier.height(8.dp))
                NewUuidOption(
                    checked = newUuid,
                    enabled = deployState !is DeployState.Deploying && deployState !is DeployState.Verifying,
                    onCheckedChange = { newUuid = it }
                )
            }

            Spacer(Modifier.height(16.dp))
            when (val ds = deployState) {
                is DeployState.Deploying -> {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp)
                        Spacer(Modifier.width(12.dp))
                        Text(stringResource(R.string.deploying))
                    }
                }
                is DeployState.Verifying -> {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp)
                        Spacer(Modifier.width(12.dp))
                        Text(stringResource(R.string.verifying_worker))
                    }
                }
                is DeployState.Error -> Text(ds.message, color = MaterialTheme.colorScheme.error)
                else -> {}
            }

            Spacer(Modifier.height(12.dp))
            Button(
                onClick = {
                    val acc = selectedAccount ?: return@Button
                    viewModel.saveCloudflareLogin(token, acc)
                    viewModel.deployHop1(token, acc.id, workerName, subdomainPrefix.ifBlank { null }, newUuid = newUuid)
                },
                enabled = selectedAccount != null && workerNameValid && deployState !is DeployState.Deploying &&
                    deployState !is DeployState.Verifying,
                modifier = Modifier.fillMaxWidth()
            ) { Text(stringResource(R.string.deploy)) }
        }
    }
}
