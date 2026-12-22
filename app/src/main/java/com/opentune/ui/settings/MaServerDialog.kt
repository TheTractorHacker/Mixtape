package com.opentune.ui.settings

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.opentune.data.ma.MusicAssistant
import com.opentune.data.ma.SignInMethod
import com.opentune.ui.components.FloatingDialog
import com.opentune.ui.components.SheetButton
import com.opentune.ui.theme.Text

/**
 * Connects the Music Assistant server: the same form as the welcome screen. Already connected, it opens on the
 * token, where an empty box keeps the saved one so only the addresses change; otherwise on user name and password.
 */
@Composable
fun MaServerDialog(onDismiss: () -> Unit, onConnected: () -> Unit = {}) {
    val scope = rememberCoroutineScope()
    val state = rememberMaSignInState(if (MusicAssistant.server.value != null) SignInMethod.Token else SignInMethod.Password)
    fun submit() = state.submit(scope) { onConnected(); onDismiss() }

    FloatingDialog(
        onDismissRequest = { if (!state.busy) onDismiss() },
        title = { Text("Connect Music Assistant") },
        text = {
            Column {
                // The fields scroll, so all of them can be reached on a short screen or over the keyboard.
                Column(Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text("Mixtape plays from your Music Assistant server.", style = MaterialTheme.typography.bodyMedium)
                    MaSignInFields(state, onDone = ::submit, modifier = Modifier.fillMaxWidth())
                    MaSignInOtherWays(state, Modifier.fillMaxWidth())
                }
                // Outside the scroll, so it always shows right above the button.
                MaSignInError(state, Modifier.fillMaxWidth().padding(top = 8.dp))
            }
        },
        confirmButton = {
            SheetButton(text = state.actionLabel(), loading = state.busy, enabled = state.canSubmit, onClick = ::submit)
        },
        dismissButton = { SheetButton("Cancel", onClick = onDismiss, closes = true, enabled = !state.busy) },
    )
}
