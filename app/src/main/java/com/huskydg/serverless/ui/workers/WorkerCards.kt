package com.huskydg.serverless.ui.workers

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.huskydg.serverless.R
import com.huskydg.serverless.UsageState
import com.huskydg.serverless.data.Worker
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.temporal.ChronoUnit

/** Daily request limit of the free plan, for Workers and for Durable Objects each. */
private const val FREE_DAILY_LIMIT = 100_000L

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun WorkerCard(worker: Worker, selected: Boolean, usage: UsageState?, onClick: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    Card(
        onClick = onClick,
        modifier = Modifier.fillMaxWidth(),
        border = if (selected) BorderStroke(2.dp, colors.primary) else null
    ) {
        Column(Modifier.padding(16.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                RadioButton(selected = selected, onClick = onClick)
                Column {
                    Text(worker.name, fontWeight = FontWeight.Bold)
                    Text(
                        worker.domain ?: stringResource(R.string.not_ready, worker.scriptName),
                        style = MaterialTheme.typography.bodySmall,
                        color = if (worker.domain == null) colors.error else colors.onSurfaceVariant
                    )
                }
            }
            UsageInfo(worker.scriptName, usage)
        }
    }
}

@Composable
private fun UsageInfo(scriptName: String, state: UsageState?) {
    val small = MaterialTheme.typography.bodySmall
    when (state) {
        null -> {}
        UsageState.Loading -> LinearProgressIndicator(Modifier.fillMaxWidth().padding(top = 8.dp))
        is UsageState.Error -> Text(
            stringResource(R.string.usage_error, state.message),
            style = small,
            color = MaterialTheme.colorScheme.error
        )
        is UsageState.Ready -> {
            val usage = state.usage
            val account = usage.requests.values.sum()
            val reset = Instant.now().truncatedTo(ChronoUnit.DAYS).plus(1, ChronoUnit.DAYS)
                .atZone(ZoneId.systemDefault()).format(DateTimeFormatter.ofPattern("HH:mm"))
            Spacer(Modifier.height(8.dp))
            Text(
                stringResource(R.string.usage_worker, usage.requests[scriptName] ?: 0L, usage.errors[scriptName] ?: 0L),
                style = small
            )
            Text(stringResource(R.string.usage_account, account, FREE_DAILY_LIMIT), style = small)
            LinearProgressIndicator(
                progress = { (account.toFloat() / FREE_DAILY_LIMIT).coerceIn(0f, 1f) },
                modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp),
                color = if (account >= FREE_DAILY_LIMIT * 8 / 10) MaterialTheme.colorScheme.error
                    else MaterialTheme.colorScheme.primary
            )
            usage.objectRequests?.let {
                Text(stringResource(R.string.usage_objects, it.values.sum(), FREE_DAILY_LIMIT), style = small)
            }
            Text(stringResource(R.string.usage_reset, reset), style = small)
        }
    }
}
