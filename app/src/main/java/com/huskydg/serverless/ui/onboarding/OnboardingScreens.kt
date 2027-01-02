package com.huskydg.serverless.ui.onboarding

import com.huskydg.serverless.ui.readableWidth
import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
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
import java.util.UUID

@Composable
fun IntroScreen(onNext: () -> Unit) {
    Scaffold(contentWindowInsets = WindowInsets.statusBars, bottomBar = {
        Box(Modifier.fillMaxWidth().readableWidth().padding(24.dp)) {
            Button(onClick = onNext, modifier = Modifier.fillMaxWidth()) { Text(stringResource(R.string.next)) }
        }
    }) { padding ->
        Column(
            Modifier.fillMaxSize().padding(padding).verticalScroll(rememberScrollState()).readableWidth().padding(24.dp),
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
    Scaffold(contentWindowInsets = WindowInsets.statusBars, bottomBar = {
        Box(Modifier.fillMaxWidth().readableWidth().padding(24.dp)) {
            Button(onClick = onNext, modifier = Modifier.fillMaxWidth()) { Text(stringResource(R.string.next)) }
        }
    }) { padding ->
        Column(Modifier.fillMaxSize().padding(padding).verticalScroll(rememberScrollState()).readableWidth().padding(24.dp)) {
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

/** Adds a relay Worker, or with [isSub] the subscription Worker. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AddWorkerScreen(viewModel: ServerlessViewModel, isSub: Boolean, onDone: () -> Unit, onBack: (() -> Unit)?) {
    val context = LocalContext.current
    val data by viewModel.data.collectAsState()
    val nodeState by viewModel.deployState.collectAsState()
    val subState by viewModel.subState.collectAsState()
    val state = if (isSub) subState else nodeState

    // Stays the same across retries, so a half-finished deploy is not added twice.
    val draftId = rememberSaveable { UUID.randomUUID().toString() }
    // Once the script is on the dashboard, its name and account must not change.
    val uploadedNode = data.workers.find { it.id == draftId }
    val uploadedSub = data.sub.takeIf { isSub }
    val locked = uploadedNode != null || uploadedSub != null

    // Accounts already in use can be picked without pasting the token again.
    val saved = remember(data) {
        (data.workers.map { CloudflareClient.Account(it.accountId, it.accountName) to it.apiToken } +
            listOfNotNull(data.sub?.let { CloudflareClient.Account(it.accountId, it.accountName) to it.apiToken }))
            .filter { it.second.isNotEmpty() }
            .distinctBy { it.first.id }
    }
    var token by remember { mutableStateOf(saved.firstOrNull()?.second ?: "") }
    var selectedAccount by remember { mutableStateOf(saved.firstOrNull()?.first) }
    var accounts by remember { mutableStateOf<List<CloudflareClient.Account>>(emptyList()) }
    var displayName by rememberSaveable { mutableStateOf("") }
    var scriptName by rememberSaveable {
        mutableStateOf((if (isSub) "sub-" else "web-app-") + UUID.randomUUID().toString().take(6))
    }
    var subdomainPrefix by rememberSaveable { mutableStateOf("") }
    var loadingAccounts by remember { mutableStateOf(false) }
    var accountError by remember { mutableStateOf<String?>(null) }
    var started by rememberSaveable { mutableStateOf(false) }

    // A workers.dev host label: a-z, 0-9 and inner hyphens, at most 63 characters.
    val nameValid = scriptName.matches(Regex("[a-z0-9]([a-z0-9-]{0,61}[a-z0-9])?"))
    val nameTaken = !locked && selectedAccount?.let { data.isNameTaken(it.id, scriptName) } == true

    LaunchedEffect(Unit) { if (!state.busy) viewModel.clearResults() }
    LaunchedEffect(state) { if (started && state is DeployState.Done) onDone() }

    Scaffold(contentWindowInsets = WindowInsets(0, 0, 0, 0), topBar = {
        TopAppBar(
            title = { Text(stringResource(if (isSub) R.string.add_sub else R.string.add_worker)) },
            navigationIcon = {
                if (onBack != null) {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, stringResource(R.string.back))
                    }
                }
            }
        )
    }) { padding ->
        Column(
            Modifier.fillMaxSize().padding(padding).consumeWindowInsets(padding).imePadding()
                .verticalScroll(rememberScrollState()).readableWidth().padding(24.dp),
        ) {
            if (isSub) {
                Text(stringResource(R.string.sub_help), style = MaterialTheme.typography.bodyMedium)
                Spacer(Modifier.height(12.dp))
            }
            Text(stringResource(R.string.token_help), style = MaterialTheme.typography.bodyMedium)
            Spacer(Modifier.height(8.dp))
            var showGuide by rememberSaveable { mutableStateOf(false) }
            TextButton(onClick = { showGuide = true }) { Text(stringResource(R.string.token_guide)) }
            if (showGuide) TokenGuideDialog(onDismiss = { showGuide = false })
            TextButton(onClick = {
                context.startActivity(
                    Intent(Intent.ACTION_VIEW, Uri.parse("https://dash.cloudflare.com/profile/api-tokens"))
                )
            }) { Text(stringResource(R.string.open_token_page)) }

            saved.forEach { (account, savedToken) ->
                FilterChip(
                    selected = selectedAccount?.id == account.id,
                    enabled = !locked && !state.busy,
                    onClick = {
                        token = savedToken
                        selectedAccount = account
                        accounts = emptyList()
                    },
                    label = { Text(account.name) }
                )
            }

            Spacer(Modifier.height(8.dp))
            OutlinedTextField(
                value = token,
                onValueChange = { token = it; accounts = emptyList(); selectedAccount = null },
                label = { Text("Cloudflare API Token") },
                visualTransformation = androidx.compose.ui.text.input.PasswordVisualTransformation(),
                enabled = !locked && !state.busy,
                modifier = Modifier.fillMaxWidth(),
                singleLine = true
            )
            Spacer(Modifier.height(12.dp))
            Button(
                onClick = {
                    loadingAccounts = true
                    accountError = null
                    viewModel.listCloudflareAccounts(token.trim()) { result ->
                        loadingAccounts = false
                        result.onSuccess { list ->
                            accounts = list
                            if (list.size == 1) selectedAccount = list[0]
                        }
                        result.onFailure { accountError = it.message }
                    }
                },
                enabled = token.isNotBlank() && !loadingAccounts && !locked && !state.busy,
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
                        Modifier.fillMaxWidth().clickable(enabled = !locked) { selectedAccount = acc },
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        RadioButton(
                            selected = selectedAccount?.id == acc.id,
                            enabled = !locked,
                            onClick = { selectedAccount = acc }
                        )
                        Text(acc.name)
                    }
                }
            }

            if (selectedAccount != null) {
                Spacer(Modifier.height(12.dp))
                if (!isSub) {
                    OutlinedTextField(
                        value = displayName,
                        onValueChange = { displayName = it.take(40) },
                        label = { Text(stringResource(R.string.display_name)) },
                        supportingText = { Text(stringResource(R.string.display_name_help)) },
                        enabled = !locked && !state.busy,
                        modifier = Modifier.fillMaxWidth(),
                        singleLine = true
                    )
                    Spacer(Modifier.height(12.dp))
                }
                OutlinedTextField(
                    value = uploadedSub?.scriptName ?: scriptName,
                    onValueChange = { input ->
                        scriptName = input.lowercase().filter { it in 'a'..'z' || it in '0'..'9' || it == '-' }.take(63)
                    },
                    label = { Text(stringResource(R.string.worker_name_label)) },
                    supportingText = {
                        Text(stringResource(if (nameTaken) R.string.worker_name_taken else R.string.worker_name_help))
                    },
                    isError = !nameValid || nameTaken,
                    enabled = !locked && !state.busy,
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

            Spacer(Modifier.height(16.dp))
            when (state) {
                is DeployState.Deploying, is DeployState.Verifying -> {
                    LinearProgressIndicator(Modifier.fillMaxWidth())
                    Text(stringResource(if (state is DeployState.Deploying) R.string.deploying else R.string.verifying_worker))
                }
                is DeployState.Error -> Text(state.message, color = MaterialTheme.colorScheme.error)
                else -> {}
            }

            Spacer(Modifier.height(12.dp))
            Button(
                onClick = {
                    val account = selectedAccount ?: return@Button
                    val prefix = subdomainPrefix.ifBlank { null }
                    started = true
                    if (isSub) {
                        viewModel.createSub(uploadedSub?.scriptName ?: scriptName, account, token, prefix)
                    } else {
                        val target = uploadedNode
                            ?: viewModel.newWorker(displayName, scriptName, account, token).copy(id = draftId)
                        viewModel.deploy(target, prefix)
                    }
                },
                enabled = selectedAccount != null && nameValid && !nameTaken && !state.busy,
                modifier = Modifier.fillMaxWidth()
            ) { Text(stringResource(R.string.deploy)) }
        }
    }
}
