package com.opentune.ui.settings

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.material3.FilterChip
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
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

/** Connects the Music Assistant server: its address, then a sign-in, a join code or a long-lived token. */
@Composable
fun MaServerDialog(onDismiss: () -> Unit, onConnected: () -> Unit = {}) {
    val scope = rememberCoroutineScope()
    var address by remember { mutableStateOf(MusicAssistant.server.value?.url.orEmpty()) }
    var alternate by remember { mutableStateOf(MusicAssistant.server.value?.alternate ?: MusicAssistant.savedAlternate().orEmpty()) }
    var token by remember { mutableStateOf("") }
    // How to sign in: with a user name and password, a join code, or a long-lived token.
    var mode by remember { mutableStateOf(if (MusicAssistant.server.value != null) 2 else 0) }
    var username by remember { mutableStateOf("") }
    var password by remember { mutableStateOf("") }
    var code by remember { mutableStateOf("") }
    // Already connected: leaving the token empty keeps the one saved, so only the addresses need changing.
    // connect() sends the saved one to that same server only, and never over a newly unencrypted address.
    val saved = MusicAssistant.server.value?.token
    val effectiveToken = token.ifBlank { saved.orEmpty() }
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }

    FloatingDialog(
        onDismissRequest = onDismiss,
        title = { Text("Connect Music Assistant") },
        text = {
            Column {
            // The fields scroll, so all of them can be reached on a short screen or over the keyboard.
            Column(Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(
                    "Mixtape plays from your Music Assistant server. Sign in with your Music Assistant account, or use a join code or a long-lived token.",
                    style = MaterialTheme.typography.bodyMedium,
                )
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    FilterChip(mode == 0, { mode = 0 }, label = { Text("Sign in") })
                    FilterChip(mode == 1, { mode = 1 }, label = { Text("Join code") })
                    FilterChip(mode == 2, { mode = 2 }, label = { Text("Token") })
                }
                OutlinedTextField(
                    address, { address = it },
                    label = { Text("Server address") },
                    placeholder = { Text("http://192.168.1.10:8095") },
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
                when (mode) {
                    0 -> {
                        OutlinedTextField(
                            username, { username = it },
                            label = { Text("User name") },
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth(),
                        )
                        OutlinedTextField(
                            password, { password = it },
                            label = { Text("Password") },
                            singleLine = true,
                            visualTransformation = PasswordVisualTransformation(),
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                            modifier = Modifier.fillMaxWidth(),
                        )
                        Text(
                            "Your password is only sent to the first address above, once, to get a token; it isn't kept. Use the address that works from where you are now. Over http:// it travels unencrypted. Signing in with Home Assistant isn't supported here yet: use a long-lived token from Music Assistant instead.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    1 -> {
                        OutlinedTextField(
                            code, { code = it },
                            label = { Text("Join code") },
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth(),
                        )
                        Text(
                            "Music Assistant only makes join codes for guest access, so a code signs you in as a guest. To use your own account, sign in or use a token. A code works once and expires.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    else -> OutlinedTextField(
                        token, { token = it },
                        label = { Text(if (saved != null) "Long-lived token (leave empty to keep the saved one)" else "Long-lived token") },
                        singleLine = true,
                        visualTransformation = PasswordVisualTransformation(),
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
                Text(
                    "The token is kept encrypted in the Android Keystore. Without a scheme the address uses https; type http:// for a server on a VPN or home network (the token is then sent unencrypted, so only do that on a network you trust).",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            // Outside the scroll, so it shows right above Connect.
            error?.let { Text(it, Modifier.padding(top = 8.dp), color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall) }
            }
        },
        confirmButton = {
            SheetButton(
                text = "Connect",
                loading = busy,
                enabled = !busy && address.isNotBlank() && when (mode) {
                    0 -> username.isNotBlank() && password.isNotEmpty()
                    1 -> code.isNotBlank()
                    else -> effectiveToken.isNotBlank()
                },
                onClick = {
                    busy = true
                    error = null
                    scope.launch {
                        when (mode) {
                            0 -> MusicAssistant.signIn(address, username, password, alternate)
                            1 -> MusicAssistant.signInWithCode(address, code, alternate)
                            else -> MusicAssistant.connect(address, effectiveToken, alternate)
                        }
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
