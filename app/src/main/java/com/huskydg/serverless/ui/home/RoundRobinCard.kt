package com.huskydg.serverless.ui.home

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import com.huskydg.serverless.R
import com.huskydg.serverless.data.AppData
import com.huskydg.serverless.data.RR_MIN_NODES

/** Picks the members of the round robin group. Changes apply on the next connect. */
@Composable
fun RoundRobinCard(
    data: AppData,
    supported: Boolean,
    onToggle: (String) -> Unit,
    onSelectAll: (Boolean) -> Unit
) {
    val candidates = data.rrCandidates
    val chosen = data.rrNodes.map { it.key }.toSet()

    Card(
        Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(20.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant)
    ) {
        Column(Modifier.padding(vertical = 8.dp)) {
            if (!supported) Note(stringResource(R.string.rr_unsupported), error = true)
            if (candidates.isEmpty()) {
                Note(stringResource(R.string.rr_no_nodes), error = true)
            } else {
                CheckRow(
                    stringResource(R.string.rr_select_all, chosen.size, candidates.size),
                    data.rrAll
                ) { onSelectAll(!data.rrAll) }
                HorizontalDivider()
                candidates.forEach { node ->
                    CheckRow(node.label, node.key in chosen) { onToggle(node.key) }
                }
                if (chosen.size < RR_MIN_NODES) Note(stringResource(R.string.rr_need_two), error = true)
                Note(stringResource(R.string.rr_help))
            }
        }
    }
}

@Composable
private fun CheckRow(label: String, checked: Boolean, onClick: () -> Unit) {
    Row(
        Modifier.fillMaxWidth()
            .toggleable(value = checked, role = Role.Checkbox, onValueChange = { onClick() })
            .padding(horizontal = 16.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Checkbox(checked = checked, onCheckedChange = null)
        Spacer(Modifier.width(12.dp))
        Text(label, style = MaterialTheme.typography.bodyLarge)
    }
}

@Composable
private fun Note(text: String, error: Boolean = false) {
    Text(
        text,
        Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp),
        style = MaterialTheme.typography.bodySmall,
        color = if (error) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant
    )
}
