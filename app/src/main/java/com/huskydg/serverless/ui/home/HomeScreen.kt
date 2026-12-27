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
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.huskydg.serverless.ServerlessViewModel

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun HomeScreen(viewModel: ServerlessViewModel, onOpenSettings: () -> Unit) {
    val connection by viewModel.connection.collectAsState()
    val context = LocalContext.current
    val activity = context as? Activity
    val clipboard = LocalClipboardManager.current
    val store = viewModel.store()
    val vless = viewModel.vlessUri()
    var showUuid by remember { mutableStateOf(false) }

    LaunchedEffect(Unit) { viewModel.startListeningMagicState() }
    DisposableEffect(Unit) { onDispose { viewModel.stopListeningMagicState() } }

    fun copy(value: String) {
        clipboard.setText(AnnotatedString(value))
        Toast.makeText(context, "Đã sao chép", Toast.LENGTH_SHORT).show()
    }

    val ready = connection.magicInstalled && connection.magicApiLevel >= 2

    Scaffold(
        topBar = {
            CenterAlignedTopAppBar(
                title = { Text("VLESS Serverless", fontWeight = FontWeight.SemiBold) },
                actions = {
                    IconButton(onClick = onOpenSettings) { Icon(Icons.Filled.Settings, "Cài đặt") }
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
                        if (!connection.magicInstalled) "Hãy cài Magic V2Ray để kết nối."
                        else "Hãy cập nhật Magic V2Ray (cần API level 2 trở lên).",
                        Modifier.fillMaxWidth().padding(16.dp),
                        textAlign = TextAlign.Center
                    )
                }
            }

            Spacer(Modifier.height(24.dp))
            PowerDial(
                connected = connection.connected,
                enabled = ready && (connection.connected || vless != null),
                onClick = {
                    activity?.let { if (connection.connected) viewModel.disconnect(it) else viewModel.connect(it) }
                }
            )
            Spacer(Modifier.height(20.dp))
            Text(
                if (connection.connected) "Đang kết nối" else "Chưa kết nối",
                style = MaterialTheme.typography.headlineSmall,
                fontWeight = FontWeight.Bold,
                color = if (connection.connected) MaterialTheme.colorScheme.tertiary
                    else MaterialTheme.colorScheme.onSurface
            )
            Text(
                if (connection.connected && connection.sessionName.isNotEmpty()) connection.sessionName
                    else "Chạm nút để kết nối qua Worker của bạn",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center
            )
            Spacer(Modifier.height(32.dp))

            Card(
                Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(20.dp),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant)
            ) {
                Column(Modifier.padding(vertical = 8.dp)) {
                    val worker = store.workerDomain
                    InfoRow("Worker", worker ?: "Chưa deploy", worker?.let { { copy(it) } })
                    InfoRow("Địa chỉ", store.hop1Address ?: worker ?: "Chưa đặt")
                    InfoRow(
                        "Spoof SNI",
                        if (vless?.contains("&spoof=") == true) store.spoofDomain.orEmpty() else "Không dùng"
                    )
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Box(Modifier.weight(1f)) {
                            InfoRow(
                                "UUID",
                                if (showUuid) store.hop1Uuid else "•••••••• " + store.hop1Uuid.takeLast(4),
                                { copy(store.hop1Uuid) }
                            )
                        }
                        IconButton(onClick = { showUuid = !showUuid }) {
                            Icon(
                                if (showUuid) Icons.Filled.VisibilityOff else Icons.Filled.Visibility,
                                if (showUuid) "Ẩn UUID" else "Hiện UUID"
                            )
                        }
                    }
                }
            }

            Spacer(Modifier.height(20.dp))
            Button(
                onClick = {
                    if (activity != null && !viewModel.importToMagic(activity)) {
                        Toast.makeText(context, "Không mở được Magic V2Ray", Toast.LENGTH_LONG).show()
                    }
                },
                enabled = connection.magicInstalled && store.workerDomain != null,
                modifier = Modifier.fillMaxWidth().height(52.dp)
            ) {
                Icon(Icons.Filled.AddLink, null)
                Spacer(Modifier.width(8.dp))
                Text("Thêm vào Magic V2Ray")
            }
            Spacer(Modifier.height(8.dp))
            OutlinedButton(
                onClick = { vless?.let { copy(it) } },
                enabled = vless != null,
                modifier = Modifier.fillMaxWidth().height(52.dp)
            ) {
                Icon(Icons.Filled.ContentCopy, null)
                Spacer(Modifier.width(8.dp))
                Text("Sao chép link vless")
            }
        }
    }
}

/** Two rings around the power button; they turn green once traffic goes through the Worker. */
@Composable
private fun PowerDial(connected: Boolean, enabled: Boolean, onClick: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    val accent = if (connected) colors.tertiary else colors.primary
    Box(
        Modifier.size(232.dp).alpha(if (enabled) 1f else 0.4f)
            .border(BorderStroke(1.dp, accent.copy(alpha = 0.25f)), CircleShape)
            .padding(20.dp)
            .border(BorderStroke(2.dp, accent.copy(alpha = 0.55f)), CircleShape)
            .padding(20.dp)
            .clip(CircleShape)
            .background(if (connected) colors.tertiaryContainer else colors.primaryContainer)
            .clickable(enabled = enabled, onClick = onClick),
        contentAlignment = Alignment.Center
    ) {
        Icon(
            Icons.Filled.PowerSettingsNew,
            if (connected) "Ngắt kết nối" else "Kết nối",
            Modifier.size(64.dp),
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
