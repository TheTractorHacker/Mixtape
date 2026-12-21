package com.opentune.ui.welcome

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import com.opentune.data.Welcome
import com.opentune.data.ma.MusicAssistant
import com.opentune.ui.theme.Text
import kotlinx.coroutines.launch

/**
 * The first screen: connect Music Assistant, which is where all the music is.
 * [onDone] runs once connected or skipped (it can be done later in Settings).
 */
@Composable
fun WelcomeScreen(onDone: () -> Unit) {
    val scope = rememberCoroutineScope()
    var address by rememberSaveable { mutableStateOf(MusicAssistant.server.value?.url.orEmpty()) }
    var token by rememberSaveable { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }

    fun finish() {
        Welcome.finish()
        MusicAssistantSession.skippedThisRun = true
        onDone()
    }

    Column(
        Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background).statusBarsPadding().navigationBarsPadding().imePadding()
            .verticalScroll(rememberScrollState()).padding(horizontal = 24.dp, vertical = 32.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        Spacer(Modifier.height(24.dp))
        Text("Mixtape", style = MaterialTheme.typography.displaySmall)
        Text(
            "All your music comes from your own Music Assistant server. Connect it to begin: its address, and a long-lived token from your profile in Music Assistant.",
            style = MaterialTheme.typography.bodyLarge,
        )
        Spacer(Modifier.height(8.dp))
        OutlinedTextField(
            address, { address = it },
            label = { Text("Server address") },
            placeholder = { Text("http://192.168.1.10:8095") },
            singleLine = true,
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri),
            modifier = Modifier.fillMaxWidth(),
        )
        OutlinedTextField(
            token, { token = it },
            label = { Text("Long-lived token") },
            singleLine = true,
            visualTransformation = PasswordVisualTransformation(),
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
            modifier = Modifier.fillMaxWidth(),
        )
        Text(
            "The token is kept encrypted on this phone. Without http:// the address uses https; type http:// for a server on a VPN or home network you trust.",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        error?.let { Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodyMedium) }
        Button(
            onClick = {
                busy = true
                error = null
                scope.launch {
                    MusicAssistant.connect(address, token)
                        .onSuccess { finish() }
                        .onFailure { error = it.message ?: "Couldn't connect" }
                    busy = false
                }
            },
            enabled = !busy && address.isNotBlank() && token.isNotBlank(),
            modifier = Modifier.fillMaxWidth().height(56.dp),
        ) { Text(if (busy) "Connecting…" else "Connect", style = MaterialTheme.typography.titleMedium) }
        TextButton(onClick = ::finish, modifier = Modifier.fillMaxWidth()) { Text("Not now") }
    }
}

/** Whether the connect screen was already dismissed during this run of the app. */
object MusicAssistantSession {
    var skippedThisRun by mutableStateOf(false)
}
