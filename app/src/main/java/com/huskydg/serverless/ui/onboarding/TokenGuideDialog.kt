package com.huskydg.serverless.ui.onboarding

import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.huskydg.serverless.R

private val tokenSteps = listOf(
    R.string.token_step_1 to R.drawable.token_step_1,
    R.string.token_step_2 to R.drawable.token_step_2,
    R.string.token_step_3 to R.drawable.token_step_3,
    R.string.token_step_4 to R.drawable.token_step_4,
    R.string.token_step_5 to R.drawable.token_step_5,
    R.string.token_step_6 to R.drawable.token_step_6,
    R.string.token_step_7 to R.drawable.token_step_7,
    R.string.token_step_8 to R.drawable.token_step_8,
)

/** Full-screen, step-by-step screenshots for creating the Cloudflare API token. */
@Composable
fun TokenGuideDialog(onDismiss: () -> Unit) {
    Dialog(onDismissRequest = onDismiss, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Surface(Modifier.fillMaxSize()) {
            Column(Modifier.fillMaxSize().padding(16.dp)) {
                Text(stringResource(R.string.token_guide), style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
                Column(Modifier.weight(1f).verticalScroll(rememberScrollState())) {
                    tokenSteps.forEach { (text, image) ->
                        Spacer(Modifier.height(20.dp))
                        Text(stringResource(text), style = MaterialTheme.typography.bodyLarge)
                        Spacer(Modifier.height(8.dp))
                        Image(
                            painter = painterResource(image),
                            contentDescription = null,
                            modifier = Modifier.fillMaxWidth(),
                            contentScale = ContentScale.FillWidth
                        )
                    }
                }
                Button(onClick = onDismiss, modifier = Modifier.fillMaxWidth()) {
                    Text(stringResource(R.string.close))
                }
            }
        }
    }
}
