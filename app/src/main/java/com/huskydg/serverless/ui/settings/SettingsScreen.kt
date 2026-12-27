package com.huskydg.serverless.ui.settings

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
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
            title = { Text("Cài đặt") },
            navigationIcon = {
                IconButton(onClick = onBack) {
                    Icon(Icons.AutoMirrored.Filled.ArrowBack, "Quay lại")
                }
            }
        )
    }) { padding ->
        Column(Modifier.fillMaxSize().padding(padding).padding(20.dp)) {

            Text("Hop 1 — Địa chỉ máy chủ", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
            Spacer(Modifier.height(4.dp))
            Text(
                "Nhập domain (vd: worker-domain.workers.dev) hoặc IP. Nếu nhập IP, Spoof SNI sẽ " +
                    "tự động tắt vì không có tên miền để giả mạo.",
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
                    Text(if (isIp) "Nhận diện: IP literal" else "Nhận diện: domain")
                },
                modifier = Modifier.fillMaxWidth()
            )

            Spacer(Modifier.height(20.dp))
            HorizontalDivider()
            Spacer(Modifier.height(20.dp))

            AnimatedVisibility(visible = !isIp) {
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
                                label = { Text("Spoof SNI domain (để trống = dùng Address)") },
                                placeholder = { Text("www.speedtest.net") },
                                supportingText = {
                                    Text(
                                        "Khi đặt, ứng dụng sẽ kết nối thẳng tới domain này thay vì Address " +
                                            "(SNI/Host gửi lên Worker vẫn luôn là Address)."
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
            }

            if (isIp) {
                Text(
                    "Spoof SNI bị ẩn vì Address hiện là một IP — không có domain nào để giả mạo SNI.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.outline
                )
            }

            Spacer(Modifier.height(24.dp))
            HorizontalDivider()
            Spacer(Modifier.height(20.dp))
            Text("Thông tin Worker", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
            Spacer(Modifier.height(8.dp))
            Text("Domain: ${store.workerDomain ?: "chưa deploy"}", style = MaterialTheme.typography.bodyMedium)
            Text("UUID: ${store.hop1Uuid}", style = MaterialTheme.typography.bodyMedium)

            Spacer(Modifier.height(24.dp))
            HorizontalDivider()
            Spacer(Modifier.height(20.dp))
            Text("Tài khoản Cloudflare", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
            Spacer(Modifier.height(8.dp))
            if (cloudflareAccount != null) {
                Text(cloudflareAccount!!.name, style = MaterialTheme.typography.bodyMedium)
                Spacer(Modifier.height(8.dp))
                OutlinedButton(onClick = {
                    viewModel.logoutCloudflare()
                    onLogout()
                }) { Text("Đăng xuất") }
            } else {
                Text(
                    "Chưa đăng nhập Cloudflare.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.outline
                )
            }
        }
    }
}
