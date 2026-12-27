package com.huskydg.serverless.ui.home

import android.app.Activity
import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.PowerSettingsNew
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.huskydg.serverless.ServerlessViewModel

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun HomeScreen(viewModel: ServerlessViewModel, onOpenSettings: () -> Unit) {
    val connection by viewModel.connection.collectAsState()
    val context = LocalContext.current
    val activity = context as? Activity

    LaunchedEffect(Unit) {
        viewModel.startListeningMagicState()
    }
    DisposableEffect(Unit) {
        onDispose { viewModel.stopListeningMagicState() }
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("VLESS Serverless") },
                actions = {
                    IconButton(onClick = onOpenSettings) { Icon(Icons.Filled.Settings, "Cài đặt") }
                }
            )
        }
    ) { padding ->
        Column(Modifier.fillMaxSize().padding(padding).padding(20.dp)) {

            if (!connection.magicInstalled) {
                Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.errorContainer)) {
                    Text(
                        "Chưa tìm thấy Magic V2Ray. Vui lòng cài đặt app Magic V2Ray trước khi kết nối.",
                        Modifier.padding(16.dp)
                    )
                }
                Spacer(Modifier.height(16.dp))
            } else if (connection.magicApiLevel < 2) {
                Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.errorContainer)) {
                    Text(
                        "Magic V2Ray hiện tại quá cũ (API level ${connection.magicApiLevel}), " +
                            "cần tối thiểu level 2 để kết nối. Hãy cập nhật Magic V2Ray.",
                        Modifier.padding(16.dp)
                    )
                }
                Spacer(Modifier.height(16.dp))
            }

            Card(Modifier.fillMaxWidth()) {
                Column(Modifier.padding(20.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                    val statusColor = if (connection.connected) MaterialTheme.colorScheme.primary
                        else MaterialTheme.colorScheme.outline
                    Text(
                        if (connection.connected) "Đang kết nối" else "Chưa kết nối",
                        style = MaterialTheme.typography.titleMedium,
                        color = statusColor
                    )
                    if (connection.connected && connection.sessionName.isNotEmpty()) {
                        Text(connection.sessionName, style = MaterialTheme.typography.bodySmall)
                    }
                    Spacer(Modifier.height(20.dp))
                    FilledTonalIconButton(
                        onClick = {
                            val a = activity ?: return@FilledTonalIconButton
                            if (connection.connected) viewModel.disconnect(a) else viewModel.connect(a)
                        },
                        enabled = connection.magicInstalled && connection.magicApiLevel >= 2 &&
                            (connection.connected || !(viewModel.store().hop1Address ?: viewModel.store().workerDomain).isNullOrBlank()),
                        modifier = Modifier.size(96.dp)
                    ) {
                        Icon(Icons.Filled.PowerSettingsNew, null, Modifier.size(48.dp))
                    }
                }
            }
        }
    }
}
