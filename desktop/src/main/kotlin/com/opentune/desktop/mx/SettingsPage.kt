package com.opentune.desktop.mx

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.opentune.data.ma.MusicAssistant

private enum class Tab(val label: String) { LOOK("Look"), PLAYBACK("Playback"), TUNE("Tune"), SERVER("Your server"), ABOUT("About") }

@Composable
internal fun SettingsPage() {
    var tab by rememberSaveable { mutableStateOf(Tab.LOOK) }
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 24.dp, vertical = 8.dp)) {
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) { Tab.entries.forEach { Pill(it.label, tab == it) { tab = it } } }
        Text("Settings", fontSize = 38.sp, fontWeight = FontWeight.Bold, modifier = Modifier.padding(top = 18.dp, bottom = 14.dp))
        Column(Modifier.widthIn(max = 900.dp).fillMaxWidth().clip(RoundedCornerShape(22.dp)).background(MaterialTheme.colorScheme.surface).padding(24.dp), verticalArrangement = Arrangement.spacedBy(20.dp)) {
            when (tab) {
                Tab.LOOK -> Look()
                Tab.PLAYBACK -> Playback()
                Tab.TUNE -> TunePage()
                Tab.SERVER -> Server()
                Tab.ABOUT -> About()
            }
        }
        Spacer(Modifier.height(24.dp))
    }
}

@Composable
private fun Heading(text: String) = Text(text, fontSize = 22.sp, fontWeight = FontWeight.Bold)

@Composable
private fun Label(text: String) = Text(text, fontSize = 16.sp, fontWeight = FontWeight.SemiBold)

@Composable
private fun <T> Choices(options: List<T>, selected: T, label: (T) -> String, onPick: (T) -> Unit) {
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        options.forEach { o ->
            val on = o == selected
            Box(
                Modifier.height(36.dp).clip(RoundedCornerShape(10.dp))
                    .background(if (on) MaterialTheme.colorScheme.surfaceVariant else Color.Transparent)
                    .border(BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant), RoundedCornerShape(10.dp))
                    .clickable { onPick(o) }.padding(horizontal = 16.dp),
                contentAlignment = Alignment.Center,
            ) { Text(label(o), fontSize = 14.sp, fontWeight = if (on) FontWeight.Bold else FontWeight.Medium, color = if (on) MaterialTheme.colorScheme.onSurface else dim) }
        }
    }
}

@Composable
private fun Look() {
    val mode by UiSettings.mode.collectAsState()
    val accent by UiSettings.accent.collectAsState()
    val font by UiSettings.font.collectAsState()
    val weight by UiSettings.weight.collectAsState()
    val blur by UiSettings.blur.collectAsState()
    Heading("Look")
    Label("Theme"); Choices(ThemeMode.entries, mode, { it.label }, UiSettings::setMode)
    Label("Accent")
    Row(horizontalArrangement = Arrangement.spacedBy(14.dp)) {
        Accents.forEachIndexed { i, c ->
            Box(
                Modifier.size(30.dp).clip(CircleShape).background(c)
                    .then(if (i == accent) Modifier.border(BorderStroke(2.5.dp, MaterialTheme.colorScheme.onSurface), CircleShape) else Modifier)
                    .clickable { UiSettings.setAccent(i) },
                contentAlignment = Alignment.Center,
            ) { if (i == accent) Icon(Icons.Rounded.Check, null, tint = Color.White, modifier = Modifier.size(16.dp)) }
        }
    }
    Label("Font"); Choices(UiFont.entries, font, { it.label }, UiSettings::setFont)
    Label("Text weight"); Choices(UiWeight.entries, weight, { it.label }, UiSettings::setWeight)
    Row(verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Label("Cover colours")
            Text("The page takes its colour from the cover of the song that's playing", fontSize = 13.sp, color = dim)
        }
        Switch(
            blur, UiSettings::setBlur,
            colors = SwitchDefaults.colors(
                checkedTrackColor = MaterialTheme.colorScheme.onSurface, checkedThumbColor = MaterialTheme.colorScheme.background,
                uncheckedTrackColor = MaterialTheme.colorScheme.surfaceVariant, uncheckedThumbColor = dim, uncheckedBorderColor = MaterialTheme.colorScheme.outline,
            ),
        )
    }
}

@Composable
private fun Playback() {
    val st by player.state.collectAsState()
    Heading("Playback")
    Label("Volume")
    ThinSlider(st.volume, { player.setVolume(it) }, modifier = Modifier.widthIn(max = 420.dp))
    Label("Sleep timer")
    Text("Pause by itself after a while, or at the end of the song, from the moon button on the player page.", fontSize = 14.sp, color = dim)
    Label("How it plays")
    Text(
        "Music Assistant sends each song to this computer as CD-quality audio (44.1 kHz, 16-bit, stereo), whatever it is stored as. " +
            "Seeking asks the server to restart the song from that point. There is no gapless playback between songs yet.",
        fontSize = 14.sp, color = dim,
    )
}

@Composable
private fun Server() {
    val server by MusicAssistant.server.collectAsState()
    Heading("Your server")
    Label("Connected to"); Text(server?.name?.takeIf { it.isNotBlank() } ?: "Music Assistant", fontSize = 15.sp)
    Text(server?.url.orEmpty(), fontSize = 14.sp, color = dim)
    Text("Mixtape contacts only this server. Nothing else is reached, and the token is stored encrypted with your Windows account.", fontSize = 14.sp, color = dim)
    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        OutlinedButton({ player.stop(); MusicAssistant.disconnect() }, shape = CircleShape) { Text("Disconnect and change server", color = MaterialTheme.colorScheme.onSurface) }
    }
}

@Composable
private fun About() {
    Heading("About")
    Label("Mixtape ${com.opentune.core.BuildConfig.VERSION_NAME}")
    var copied by remember { mutableStateOf(false) }
    Text("Heard a skip? Copy the log right after, and paste it where you report it.", fontSize = 14.sp, color = dim)
    Pill(if (copied) "Log copied" else "Copy log", copied) {
        java.awt.Toolkit.getDefaultToolkit().systemClipboard.setContents(
            java.awt.datatransfer.StringSelection("Mixtape ${com.opentune.core.BuildConfig.VERSION_NAME} (Windows)\n" + com.opentune.data.AppLog.snapshot().joinToString("\n")), null)
        copied = true
    }
    Text("A music player for your own Music Assistant server, on Windows and Android. Same version on both.", fontSize = 14.sp, color = dim)
    Label("Credits")
    Text("Built on OpenTune by justshivv and its contributors, with Music Assistant and its Sendspin protocol doing the playing. Licensed under the GNU GPL v3.", fontSize = 14.sp, color = dim)
    val open = { url: String -> runCatching { java.awt.Desktop.getDesktop().browse(java.net.URI(url)) } }
    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        Button({ open("https://github.com/TheTractorHacker/Mixtape") }, shape = CircleShape) { Text("Mixtape on GitHub") }
        OutlinedButton({ open("https://github.com/justshivv/Opentune") }, shape = CircleShape) { Text("OpenTune", color = MaterialTheme.colorScheme.onSurface) }
    }
}
