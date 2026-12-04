package com.opentune.desktop.mx

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontVariation
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.platform.Font
import com.opentune.data.Http
import com.opentune.data.ma.MusicAssistant
import java.io.ByteArrayInputStream
import java.util.concurrent.ConcurrentHashMap
import javax.imageio.ImageIO
import kotlinx.coroutines.flow.MutableStateFlow
import okhttp3.Request

enum class ThemeMode(val label: String) { SYSTEM("System"), LIGHT("Light"), DARK("Dark") }
enum class UiFont(val label: String) { SYSTEM("System sans"), OUTFIT("Outfit"), SERIF("Serif"), MONO("Monospace") }
enum class UiWeight(val label: String, val weight: FontWeight) { REGULAR("Regular", FontWeight.Normal), MEDIUM("Medium", FontWeight.Medium), BOLD("Bold", FontWeight.Bold) }

/** The accent colours on offer, in the order they are shown. */
val Accents = listOf(
    Color(0xFFE53935), Color(0xFFFF6D00), Color(0xFFFFD93B), Color(0xFF43A047), Color(0xFF00897B),
    Color(0xFF039BE5), Color(0xFF3949AB), Color(0xFF8E24AA), Color(0xFFD81B60), Color(0xFF6D4C41),
)

/** What the person chose under Settings → Look, kept in the user's profile folder. */
object UiSettings {
    private val prefs by lazy { appContext.getSharedPreferences("mixtape_ui", 0) }
    val mode = MutableStateFlow(ThemeMode.SYSTEM)
    val accent = MutableStateFlow(0)
    val font = MutableStateFlow(UiFont.SYSTEM)
    val weight = MutableStateFlow(UiWeight.MEDIUM)
    val blur = MutableStateFlow(true)

    fun load() {
        runCatching {
            mode.value = prefs.getString("mode", null)?.let { runCatching { ThemeMode.valueOf(it) }.getOrNull() } ?: ThemeMode.SYSTEM
            accent.value = (prefs.getString("accent", null)?.toIntOrNull() ?: 0).coerceIn(Accents.indices)
            font.value = prefs.getString("font", null)?.let { runCatching { UiFont.valueOf(it) }.getOrNull() } ?: UiFont.SYSTEM
            weight.value = prefs.getString("weight", null)?.let { runCatching { UiWeight.valueOf(it) }.getOrNull() } ?: UiWeight.MEDIUM
            blur.value = prefs.getString("blur", null)?.toBooleanStrictOrNull() ?: true
        }
    }

    private fun save(key: String, value: String) { runCatching { prefs.edit().putString(key, value).apply() } }
    fun setMode(v: ThemeMode) { mode.value = v; save("mode", v.name) }
    fun setAccent(v: Int) { accent.value = v; save("accent", v.toString()) }
    fun setFont(v: UiFont) { font.value = v; save("font", v.name) }
    fun setWeight(v: UiWeight) { weight.value = v; save("weight", v.name) }
    fun setBlur(v: Boolean) { blur.value = v; save("blur", v.toString()) }
}

/** The colour taken from the playing song's cover, tinting the page behind it; null with nothing playing. */
internal val LocalTint = staticCompositionLocalOf<Color?> { null }

private val outfit by lazy {
    FontFamily(Font(resource = "font/outfit_variable.ttf", weight = FontWeight.Normal, variationSettings = FontVariation.Settings(FontVariation.weight(400))),
        Font(resource = "font/outfit_variable.ttf", weight = FontWeight.Medium, variationSettings = FontVariation.Settings(FontVariation.weight(500))),
        Font(resource = "font/outfit_variable.ttf", weight = FontWeight.Bold, variationSettings = FontVariation.Settings(FontVariation.weight(700))))
}

private fun scheme(dark: Boolean, accent: Color): ColorScheme = if (dark) darkColorScheme(
    primary = accent, onPrimary = Color.White, secondary = accent,
    background = Color(0xFF1E1E20), onBackground = Color.White,
    surface = Color(0xFF232325), onSurface = Color(0xFFF5F5F7),
    surfaceVariant = Color(0xFF2A2A2D), onSurfaceVariant = Color(0xFF8E8E93),
    outlineVariant = Color(0xFF38383B), outline = Color(0xFF55555A),
) else lightColorScheme(
    primary = accent, onPrimary = Color.White, secondary = accent,
    background = Color(0xFFF4F4F6), onBackground = Color(0xFF111113),
    surface = Color(0xFFFFFFFF), onSurface = Color(0xFF111113),
    surfaceVariant = Color(0xFFE9E9ED), onSurfaceVariant = Color(0xFF6C6C72),
    outlineVariant = Color(0xFFD8D8DD), outline = Color(0xFFB4B4BA),
)

@Composable
fun MixtapeTheme(tint: Color?, content: @Composable () -> Unit) {
    val mode by UiSettings.mode.collectAsState()
    val accentIndex by UiSettings.accent.collectAsState()
    val font by UiSettings.font.collectAsState()
    val weight by UiSettings.weight.collectAsState()
    val dark = when (mode) { ThemeMode.DARK -> true; ThemeMode.LIGHT -> false; ThemeMode.SYSTEM -> isSystemInDarkTheme() }
    val family = when (font) { UiFont.SYSTEM -> FontFamily.Default; UiFont.OUTFIT -> outfit; UiFont.SERIF -> FontFamily.Serif; UiFont.MONO -> FontFamily.Monospace }
    val type = remember(family, weight) {
        val base = TextStyle(fontFamily = family, fontWeight = weight.weight)
        Typography().let { t ->
            t.copy(
                displayLarge = t.displayLarge.merge(base), displayMedium = t.displayMedium.merge(base), displaySmall = t.displaySmall.merge(base),
                headlineLarge = t.headlineLarge.merge(base), headlineMedium = t.headlineMedium.merge(base), headlineSmall = t.headlineSmall.merge(base),
                titleLarge = t.titleLarge.merge(base), titleMedium = t.titleMedium.merge(base), titleSmall = t.titleSmall.merge(base),
                bodyLarge = t.bodyLarge.merge(base), bodyMedium = t.bodyMedium.merge(base), bodySmall = t.bodySmall.merge(base),
                labelLarge = t.labelLarge.merge(base), labelMedium = t.labelMedium.merge(base), labelSmall = t.labelSmall.merge(base),
            )
        }
    }
    MaterialTheme(colorScheme = scheme(dark, Accents[accentIndex]), typography = type) {
        CompositionLocalProvider(LocalTint provides tint, content = content)
    }
}

/** A song's cover, reduced to one colour: the most vivid of the picture, kept dark enough to sit behind text. */
internal object CoverTint {
    private val cache = ConcurrentHashMap<String, Int>()

    /** Pictures in tests: a fixed colour instead of reading a cover. */
    @Volatile internal var forced: Color? = null

    fun of(coverUrl: String?): Color? {
        forced?.let { return it }
        val resolved = MusicAssistant.resolveCover(coverUrl, 160) ?: return null
        cache[resolved]?.let { return Color(it) }
        val color = runCatching {
            val bytes = Http.client.newCall(Request.Builder().url(resolved).build()).execute().use { r -> if (r.isSuccessful) r.body?.bytes() else null } ?: return null
            tintOf(ImageIO.read(ByteArrayInputStream(bytes)) ?: return null)
        }.getOrNull() ?: return null
        cache[resolved] = colorToArgb(color)
        return color
    }

    private fun colorToArgb(c: Color): Int = c.toArgb()

    internal fun tintOf(image: java.awt.image.BufferedImage): Color {
        var r = 0.0; var g = 0.0; var b = 0.0; var weight = 0.0
        val stepX = maxOf(1, image.width / 40); val stepY = maxOf(1, image.height / 40)
        var y = 0
        while (y < image.height) {
            var x = 0
            while (x < image.width) {
                val p = image.getRGB(x, y)
                val pr = (p shr 16 and 0xFF) / 255.0; val pg = (p shr 8 and 0xFF) / 255.0; val pb = (p and 0xFF) / 255.0
                val mx = maxOf(pr, pg, pb); val mn = minOf(pr, pg, pb)
                val saturation = if (mx == 0.0) 0.0 else (mx - mn) / mx
                // Vivid, mid-bright pixels count most; near-black and near-white ones barely.
                val w = 0.05 + saturation * saturation * (1.0 - kotlin.math.abs(mx - 0.6))
                r += pr * w; g += pg * w; b += pb * w; weight += w
                x += stepX
            }
            y += stepY
        }
        val avg = Color((r / weight).toFloat(), (g / weight).toFloat(), (b / weight).toFloat())
        // Dark enough for white text, whatever the cover.
        return lerp(avg, Color.Black, 0.38f)
    }
}
