package com.opentune.ui.settings

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import com.opentune.ui.theme.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import com.opentune.data.ma.MusicAssistant
import com.opentune.ui.components.FloatingDialog
import com.opentune.ui.components.SheetButton
import kotlinx.coroutines.launch

/** Connects the Music Assistant server: its address and a long-lived token from its user settings. */
@Composable
fun MaServerDialog(onDismiss: () -> Unit, onConnected: () -> Unit = {}) {
    val scope = rememberCoroutineScope()
    var address by remember { mutableStateOf(MusicAssistant.server.value?.url.orEmpty()) }
    var alternate by remember { mutableStateOf(MusicAssistant.server.value?.alternate ?: MusicAssistant.savedAlternate().orEmpty()) }
    var token by remember { mutableStateOf("") }
    // Already connected: leaving the token empty keeps the one saved, so only the addresses need changing.
    val saved = MusicAssistant.server.value?.token
    val effectiveToken = token.ifBlank { saved.orEmpty() }
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }

    FloatingDialog(
        onDismissRequest = onDismiss,
        title = { Text("Connect Music Assistant") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(
                    "Mixtape plays from your Music Assistant server. In Music Assistant open your user profile and create a long-lived access token.",
                    style = MaterialTheme.typography.bodyMedium,
                )
                OutlinedTextField(
                    address, { address = it },
                    label = { Text("Server address") },
                    placeholder = { Text("http://10.0.0.4:8095") },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri),
                    modifier = Modifier.fillMaxWidth(),
                )
                OutlinedTextField(
                    alternate, { alternate = it },
                    label = { Text("Second address (optional)") },
                    placeholder = { Text("http://100.64.0.5:8095") },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri),
                    modifier = Modifier.fillMaxWidth(),
                )
                Text(
                    "For a server you reach differently at home and away, such as a VPN address. Mixtape uses whichever answers and switches by itself.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                OutlinedTextField(
                    token, { token = it },
                    label = { Text(if (saved != null) "Long-lived token (leave empty to keep the saved one)" else "Long-lived token") },
                    singleLine = true,
                    visualTransformation = PasswordVisualTransformation(),
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                    modifier = Modifier.fillMaxWidth(),
                )
                Text(
                    "The token is kept encrypted in the Android Keystore. Without a scheme the address uses https; type http:// for a server on a VPN or home network (the token is then sent unencrypted, so only do that on a network you trust).",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                error?.let { Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall) }
            }
        },
        confirmButton = {
            SheetButton(
                text = "Connect",
                loading = busy,
                enabled = !busy && address.isNotBlank() && effectiveToken.isNotBlank(),
                onClick = {
                    busy = true
                    error = null
                    scope.launch {
                        MusicAssistant.connect(address, effectiveToken, alternate)
                            .onSuccess { onConnected(); onDismiss() }
                            .onFailure { error = it.message ?: "Couldn't connect" }
                        busy = false
                    }
                },
            )
        },
        dismissButton = { SheetButton("Cancel", onClick = onDismiss, closes = true) },
    )
}
