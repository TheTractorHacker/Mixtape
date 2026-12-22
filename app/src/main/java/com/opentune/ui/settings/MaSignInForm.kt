package com.opentune.ui.settings

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.ErrorOutline
import androidx.compose.material.icons.rounded.ExpandLess
import androidx.compose.material.icons.rounded.ExpandMore
import androidx.compose.material.icons.rounded.Visibility
import androidx.compose.material.icons.rounded.VisibilityOff
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.Saver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.autofill.ContentType
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.contentType
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import com.opentune.data.ma.MusicAssistant
import com.opentune.data.ma.SignInMethod
import com.opentune.data.ma.SignInProblem
import com.opentune.ui.theme.Text
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch

/**
 * What the Music Assistant sign-in form holds, shared by the welcome screen and the connect dialog.
 * The password, code and token are never put in saved instance state: they're only kept in memory.
 */
@Stable
class MaSignInState(
    address: String = "",
    alternate: String = "",
    method: SignInMethod = SignInMethod.Password,
    username: String = "",
    showAlternate: Boolean = alternate.isNotBlank(),
    /** The token already saved, if any: in token mode an empty box keeps it. */
    private val savedToken: String? = null,
) {
    var method by mutableStateOf(method)
    var address by mutableStateOf(address)
    var alternate by mutableStateOf(alternate)
    var showAlternate by mutableStateOf(showAlternate)
    var username by mutableStateOf(username)
    var password by mutableStateOf("")
    var code by mutableStateOf("")
    var token by mutableStateOf("")

    var busy by mutableStateOf(false)
        private set
    var error by mutableStateOf<String?>(null)
        private set

    val hasSavedToken get() = savedToken != null
    private val effectiveToken get() = token.ifBlank { savedToken.orEmpty() }

    /** Everything needed is filled in and no sign-in is under way. */
    val canSubmit: Boolean
        get() = !busy && address.isNotBlank() && when (method) {
            SignInMethod.Password -> username.isNotBlank() && password.isNotEmpty()
            SignInMethod.Code -> code.isNotBlank()
            SignInMethod.Token -> effectiveToken.isNotBlank()
        }

    fun choose(next: SignInMethod) {
        if (busy || next == method) return
        method = next
        error = null
    }

    /**
     * Signs in once: a second tap while one is under way does nothing. [onSuccess] runs on success; a failure leaves a
     * plain explanation in [error]. The sign-in rules (where the password goes, which server gets a token) live in
     * [MusicAssistant] and aren't touched here.
     */
    fun submit(scope: CoroutineScope, onSuccess: () -> Unit) {
        if (!canSubmit) return
        busy = true
        error = null
        val how = method
        val address = address
        val alternate = if (showAlternate) alternate else ""
        scope.launch {
            val result = try { runSignIn(how, address, alternate) } finally { busy = false }
            result.onSuccess { password = ""; code = ""; token = ""; onSuccess() }
                .onFailure { error = SignInProblem.explain(it, how) }
        }
    }

    private suspend fun runSignIn(how: SignInMethod, address: String, alternate: String) = when (how) {
        SignInMethod.Password -> MusicAssistant.signIn(address, username, password, alternate)
        SignInMethod.Code -> MusicAssistant.signInWithCode(address, code, alternate)
        SignInMethod.Token -> MusicAssistant.connect(address, effectiveToken, alternate)
    }

    companion object {
        /** Keeps only what isn't secret, so a recreated screen still has the address and user name. */
        fun saver(savedToken: String?) = Saver<MaSignInState, List<Any>>(
            save = { listOf(it.method.name, it.address, it.alternate, it.username, it.showAlternate) },
            restore = {
                MaSignInState(
                    address = it[1] as String, alternate = it[2] as String, method = SignInMethod.valueOf(it[0] as String),
                    username = it[3] as String, showAlternate = it[4] as Boolean, savedToken = savedToken,
                )
            },
        )
    }
}

/** A sign-in form prefilled with the last address used, starting with [method]. */
@Composable
fun rememberMaSignInState(method: SignInMethod = SignInMethod.Password): MaSignInState {
    val saved = MusicAssistant.server.value?.token
    return rememberSaveable(saver = MaSignInState.saver(saved)) {
        MaSignInState(
            address = MusicAssistant.lastAddress().orEmpty(),
            alternate = MusicAssistant.lastAlternate().orEmpty(),
            method = method,
            savedToken = saved,
        )
    }
}

/**
 * The fields: server address, then the user name and password (or a join code, or a token), then the optional
 * second address behind an expander. [onDone] is the keyboard's Done on the last field.
 */
@Composable
fun MaSignInFields(state: MaSignInState, onDone: () -> Unit, modifier: Modifier = Modifier) {
    val enabled = !state.busy
    val done = KeyboardActions(onDone = { onDone() })
    Column(modifier, verticalArrangement = Arrangement.spacedBy(12.dp)) {
        OutlinedTextField(
            state.address, { state.address = it },
            label = { Text("Server address") },
            placeholder = { Text("http://192.168.1.10:8095") },
            singleLine = true,
            enabled = enabled,
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri, autoCorrectEnabled = false, imeAction = ImeAction.Next),
            modifier = Modifier.fillMaxWidth(),
        )
        when (state.method) {
            SignInMethod.Password -> {
                OutlinedTextField(
                    state.username, { state.username = it },
                    label = { Text("User name") },
                    singleLine = true,
                    enabled = enabled,
                    keyboardOptions = KeyboardOptions(
                        capitalization = KeyboardCapitalization.None, autoCorrectEnabled = false,
                        keyboardType = KeyboardType.Text, imeAction = ImeAction.Next,
                    ),
                    modifier = Modifier.fillMaxWidth().semantics { contentType = ContentType.Username },
                )
                SecretField(state.password, { state.password = it }, "Password", "password", enabled, done, ContentType.Password)
            }
            SignInMethod.Code -> OutlinedTextField(
                state.code, { state.code = it },
                label = { Text("Join code") },
                singleLine = true,
                enabled = enabled,
                keyboardOptions = KeyboardOptions(
                    capitalization = KeyboardCapitalization.Characters, autoCorrectEnabled = false, imeAction = ImeAction.Done,
                ),
                keyboardActions = done,
                modifier = Modifier.fillMaxWidth(),
            )
            SignInMethod.Token -> SecretField(
                state.token, { state.token = it },
                if (state.hasSavedToken) "Long-lived token (empty keeps the saved one)" else "Long-lived token",
                "token", enabled, done, null,
            )
        }
        Hint(
            when (state.method) {
                SignInMethod.Password -> "Your password goes only to the address above, once, to sign in. It isn't stored on this device. If you sign in to Music Assistant through Home Assistant, use a token instead."
                SignInMethod.Code -> "Music Assistant only makes join codes for guest access, so a code signs you in as a guest. A code works once and expires."
                SignInMethod.Token -> "Make a long-lived token in Music Assistant under your profile. It's kept encrypted on this device."
            },
        )
        if (state.address.trim().startsWith("http://", ignoreCase = true)) {
            Hint("This address uses http, so what you type travels unencrypted. Only use it at home or over your VPN.")
        }
        AlternateAddress(state, done)
    }
}

/** The second, "away from home" address, folded away until asked for. Its Done signs in, like the other fields'. */
@Composable
private fun AlternateAddress(state: MaSignInState, done: KeyboardActions) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        TextButton(onClick = { state.showAlternate = !state.showAlternate }, enabled = !state.busy) {
            Icon(if (state.showAlternate) Icons.Rounded.ExpandLess else Icons.Rounded.ExpandMore, contentDescription = null)
            Text(if (state.showAlternate) "Hide the second address" else "Away from home? Add a second address", Modifier.padding(start = 8.dp))
        }
        AnimatedVisibility(state.showAlternate) {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(
                    state.alternate, { state.alternate = it },
                    label = { Text("Second address (optional)") },
                    placeholder = { Text("http://100.64.0.5:8095") },
                    singleLine = true,
                    enabled = !state.busy,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri, autoCorrectEnabled = false, imeAction = ImeAction.Done),
                    keyboardActions = done,
                    modifier = Modifier.fillMaxWidth(),
                )
                Hint("For a server you reach differently away from home, such as a VPN address. Mixtape uses whichever one answers.")
            }
        }
    }
}

/** The other ways in: a join code, or a token for those who know what one is. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun MaSignInOtherWays(state: MaSignInState, modifier: Modifier = Modifier) {
    FlowRow(modifier, horizontalArrangement = Arrangement.Center, verticalArrangement = Arrangement.Center) {
        val enabled = !state.busy
        if (state.method != SignInMethod.Password) {
            TextButton({ state.choose(SignInMethod.Password) }, enabled = enabled) { Text("Use user name and password") }
        }
        if (state.method != SignInMethod.Code) {
            TextButton({ state.choose(SignInMethod.Code) }, enabled = enabled) { Text("Use a join code") }
        }
        if (state.method != SignInMethod.Token) {
            TextButton({ state.choose(SignInMethod.Token) }, enabled = enabled) { Text("Use a token (advanced)") }
        }
    }
}

/** The last error, in plain words; announced to screen readers when it appears. */
@Composable
fun MaSignInError(state: MaSignInState, modifier: Modifier = Modifier) {
    val error = state.error ?: return
    androidx.compose.foundation.layout.Row(
        modifier.semantics { liveRegion = LiveRegionMode.Polite },
        verticalAlignment = Alignment.Top,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Icon(Icons.Rounded.ErrorOutline, contentDescription = null, tint = MaterialTheme.colorScheme.error)
        Text(error, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodyMedium)
    }
}

/** The label for the main button. */
fun MaSignInState.actionLabel(): String = when {
    busy -> "Signing in…"
    method == SignInMethod.Token -> "Connect"
    else -> "Sign in"
}

@Composable
private fun SecretField(
    value: String,
    onChange: (String) -> Unit,
    label: String,
    what: String,
    enabled: Boolean,
    actions: KeyboardActions,
    autofill: ContentType?,
) {
    var shown by rememberSaveable { mutableStateOf(false) }
    OutlinedTextField(
        value, onChange,
        label = { Text(label) },
        singleLine = true,
        enabled = enabled,
        visualTransformation = if (shown) VisualTransformation.None else PasswordVisualTransformation(),
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password, autoCorrectEnabled = false, imeAction = ImeAction.Done),
        keyboardActions = actions,
        trailingIcon = {
            IconButton({ shown = !shown }) {
                Icon(
                    if (shown) Icons.Rounded.VisibilityOff else Icons.Rounded.Visibility,
                    contentDescription = if (shown) "Hide $what" else "Show $what",
                )
            }
        },
        modifier = Modifier.fillMaxWidth().then(if (autofill != null) Modifier.semantics { contentType = autofill } else Modifier),
    )
}

@Composable
private fun Hint(text: String) {
    Text(text, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
}
