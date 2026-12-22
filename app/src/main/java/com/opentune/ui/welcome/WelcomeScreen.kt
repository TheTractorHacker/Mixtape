package com.opentune.ui.welcome

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.opentune.data.Welcome
import com.opentune.ui.settings.MaSignInError
import com.opentune.ui.settings.MaSignInFields
import com.opentune.ui.settings.MaSignInOtherWays
import com.opentune.ui.settings.actionLabel
import com.opentune.ui.settings.rememberMaSignInState
import com.opentune.ui.theme.Text

/**
 * The first screen, and the one after Disconnect: sign in to Music Assistant, which is where all the music is.
 * The server address comes first (filled in with the last one used), then a user name and password and one big
 * Sign in button; a join code or a token are the other ways in. [onDone] runs once connected or skipped (it can be
 * done later in Settings).
 */
@Composable
fun WelcomeScreen(onDone: () -> Unit) {
    val scope = rememberCoroutineScope()
    val state = rememberMaSignInState()
    val keyboard = LocalSoftwareKeyboardController.current
    val focus = LocalFocusManager.current
    // Kept in view (above the keyboard) whenever an error shows, so it's never scrolled out of sight.
    val errorView = remember { BringIntoViewRequester() }

    fun finish() {
        Welcome.finish()
        MusicAssistantSession.skippedThisRun = true
        onDone()
    }

    fun signIn() {
        if (!state.canSubmit) return
        keyboard?.hide()
        focus.clearFocus()
        state.submit(scope, onSuccess = ::finish)
    }

    LaunchedEffect(state.error) { if (state.error != null) errorView.bringIntoView() }

    // The whole width scrolls, not just the centred column, so a swipe in the side margins (landscape, tablets) works too.
    Box(
        Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background).statusBarsPadding().navigationBarsPadding().imePadding()
            .verticalScroll(rememberScrollState()),
        contentAlignment = Alignment.TopCenter,
    ) {
        Column(
            Modifier.widthIn(max = 520.dp).fillMaxWidth().padding(horizontal = 24.dp, vertical = 24.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            Spacer(Modifier.height(16.dp))
            Text("Mixtape", style = MaterialTheme.typography.displaySmall, modifier = Modifier.semantics { heading() })
            Text(
                "Sign in to your Music Assistant server, where all your music lives. Whoever set it up can tell you its address and your user name.",
                style = MaterialTheme.typography.bodyLarge,
            )
            Spacer(Modifier.height(4.dp))
            MaSignInFields(state, onDone = ::signIn, modifier = Modifier.fillMaxWidth())
            Column(Modifier.fillMaxWidth().bringIntoViewRequester(errorView), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                MaSignInError(state, Modifier.fillMaxWidth())
                // Stays in full colour while signing in, so the spinner reads as "working" rather than greyed out;
                // signIn() ignores a second tap.
                Button(
                    onClick = ::signIn,
                    enabled = state.canSubmit || state.busy,
                    modifier = Modifier.fillMaxWidth().heightIn(min = 56.dp),
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        if (state.busy) CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp, color = androidx.compose.material3.LocalContentColor.current)
                        Text(state.actionLabel(), style = MaterialTheme.typography.titleMedium)
                    }
                }
            }
            MaSignInOtherWays(state, Modifier.fillMaxWidth())
            TextButton(onClick = ::finish, enabled = !state.busy, modifier = Modifier.fillMaxWidth()) { Text("Not now") }
        }
    }
}

/** Whether the connect screen was already dismissed during this run of the app. */
object MusicAssistantSession {
    var skippedThisRun by mutableStateOf(false)
}
