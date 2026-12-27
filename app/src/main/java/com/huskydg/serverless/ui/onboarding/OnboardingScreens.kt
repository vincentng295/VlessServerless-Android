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
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.huskydg.serverless.DeployState
import com.huskydg.serverless.ServerlessViewModel
import com.huskydg.serverless.net.CloudflareClient

@Composable
fun IntroScreen(onNext: () -> Unit) {
    Scaffold(bottomBar = {
        Box(Modifier.fillMaxWidth().padding(24.dp)) {
            Button(onClick = onNext, modifier = Modifier.fillMaxWidth()) { Text("Tiếp tục") }
        }
    }) { padding ->
        Column(
            Modifier.fillMaxSize().padding(padding).padding(24.dp),
            verticalArrangement = Arrangement.Center,
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Icon(Icons.Filled.Public, null, Modifier.size(96.dp), tint = MaterialTheme.colorScheme.primary)
            Spacer(Modifier.height(24.dp))
            Text("VLESS Serverless", style = MaterialTheme.typography.headlineMedium, fontWeight = FontWeight.Bold)
            Spacer(Modifier.height(12.dp))
            Text(
                "Tự dựng relay trên Cloudflare Workers của chính bạn rồi kết nối qua Magic V2Ray. " +
                    "App này không chạy VPN.",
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
            Button(onClick = onNext, modifier = Modifier.fillMaxWidth()) { Text("Tiếp tục") }
        }
    }) { padding ->
        Column(Modifier.fillMaxSize().padding(padding).padding(24.dp)) {
            Text("Cách hoạt động", style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold)
            Spacer(Modifier.height(16.dp))
            ChainStep(1, "Điện thoại", "Magic V2Ray chạy VPN")
            ChainArrow()
            ChainStep(2, "Cloudflare Workers", "VLESS WS TLS, miễn phí (100k req/ngày)")
            Spacer(Modifier.height(16.dp))
            Text(
                "Worker không chuyển tiếp UDP (trừ DNS). Trang đích nằm sau Cloudflare được đi qua " +
                    "PROXYIP của bên thứ ba.",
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
    var loadingAccounts by remember { mutableStateOf(false) }
    var accountError by remember { mutableStateOf<String?>(null) }
    val deployState by viewModel.deployState.collectAsState()

    LaunchedEffect(deployState) {
        if (deployState is DeployState.Done) onDeployed()
    }

    Scaffold { padding ->
        Column(
            Modifier.fillMaxSize().padding(padding).padding(24.dp).verticalScroll(rememberScrollState()),
        ) {
            Text("Kết nối Cloudflare", style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold)
            Spacer(Modifier.height(8.dp))
            Text(
                "Tạo API Token tại Cloudflare Dashboard với quyền tối thiểu " +
                    "\"Account → Workers Scripts: Edit\", rồi dán vào đây. Token chỉ lưu trên " +
                    "máy bạn (Keystore), app tự deploy Worker thẳng vào tài khoản của bạn.",
                style = MaterialTheme.typography.bodyMedium
            )
            Spacer(Modifier.height(8.dp))
            TextButton(onClick = {
                context.startActivity(
                    Intent(Intent.ACTION_VIEW, Uri.parse("https://dash.cloudflare.com/profile/api-tokens"))
                )
            }) { Text("Mở trang tạo API Token") }

            if (loggedInAccount != null) {
                Spacer(Modifier.height(16.dp))
                Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.secondaryContainer)) {
                    Row(
                        Modifier.fillMaxWidth().padding(16.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Column {
                            Text("Đã đăng nhập", style = MaterialTheme.typography.bodySmall)
                            Text(loggedInAccount!!.name, fontWeight = FontWeight.SemiBold)
                        }
                        TextButton(onClick = {
                            viewModel.logoutCloudflare()
                            token = ""
                            accounts = emptyList()
                            selectedAccount = null
                        }) { Text("Đăng xuất") }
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
                else Text("Kiểm tra token & lấy tài khoản")
            }
            accountError?.let {
                Spacer(Modifier.height(8.dp))
                Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
            }

            if (accounts.isNotEmpty()) {
                Spacer(Modifier.height(16.dp))
                Text("Chọn tài khoản Cloudflare", fontWeight = FontWeight.SemiBold)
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
                    value = subdomainPrefix,
                    onValueChange = { subdomainPrefix = it.filter { c -> c.isLetterOrDigit() || c == '-' }.lowercase() },
                    label = { Text("Tiền tố workers.dev (chỉ cần nếu tài khoản chưa có)") },
                    placeholder = { Text("vd: huskydg-relay") },
                    modifier = Modifier.fillMaxWidth(),
                    singleLine = true
                )
            }

            Spacer(Modifier.height(16.dp))
            when (val ds = deployState) {
                is DeployState.Deploying -> {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp)
                        Spacer(Modifier.width(12.dp))
                        Text("Đang deploy Worker...")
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
                    viewModel.deployHop1(token, acc.id, subdomainPrefix.ifBlank { null })
                },
                enabled = selectedAccount != null && deployState !is DeployState.Deploying,
                modifier = Modifier.fillMaxWidth()
            ) { Text("Dựng Worker & tiếp tục") }
        }
    }
}
