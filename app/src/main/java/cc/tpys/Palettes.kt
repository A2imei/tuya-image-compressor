package cc.tpys

import androidx.compose.material3.ColorScheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp

/**
 * Color palettes.
 *
 * Each palette only defines primary / primary container / secondary for the light
 * and dark schemes; neutral surfaces stay shared so switching a palette never
 * tints backgrounds. Display names live in the language tables, keyed by [id].
 */
data class TuyaPalette(
    val id: String,
    val lightPrimary: Color,
    val lightContainer: Color,
    val darkPrimary: Color,
    val darkContainer: Color,
    val lightSecondary: Color,
    val darkSecondary: Color,
    /** Grayscale palette: no accent mixed into surfaces. */
    val mono: Boolean = false,
    /** Marks the palette that is the product default. */
    val isDefault: Boolean = false,
)

/** Backdrop shown inside the palette preview strip, standing in for dark mode. */
val PalettePreviewBackdrop = Color(0xFF101418)

val TuyaPalettes = listOf(
    TuyaPalette(
        "classic",
        Color(0xFF2F6FEB), Color(0xFFE9F1FE), Color(0xFFA8C6FF), Color(0xFF0A2D5E),
        Color(0xFF5F6368), Color(0xFF9AA0A6),
        isDefault = true,
    ),
    TuyaPalette(
        "violet",
        Color(0xFF6750A4), Color(0xFFEADDFF), Color(0xFFD0BCFF), Color(0xFF4F378B),
        Color(0xFF625B71), Color(0xFFCCC2DC),
    ),
    TuyaPalette(
        "teal",
        Color(0xFF0F766E), Color(0xFFCFF3EE), Color(0xFF5EEAD4), Color(0xFF0B4F49),
        Color(0xFF115E88), Color(0xFF9FCBEF),
    ),
    TuyaPalette(
        "blue",
        Color(0xFF1A5FB4), Color(0xFFD6E4F7), Color(0xFFA8C7FA), Color(0xFF0E3A6E),
        Color(0xFF4A5C92), Color(0xFFC2D6FF),
    ),
    TuyaPalette(
        "emerald",
        Color(0xFF1B6E45), Color(0xFFC6F0D8), Color(0xFF7BE0A8), Color(0xFF0C4A2C),
        Color(0xFF3F6B52), Color(0xFFA9D9BC),
    ),
    TuyaPalette(
        "graphite",
        Color(0xFF4A5A6A), Color(0xFFDCE3EA), Color(0xFFBCC9D6), Color(0xFF2E3A46),
        Color(0xFF5A6673), Color(0xFFC2CBD4),
    ),
    // Grayscale: hierarchy comes from tone steps and weight; only destructive
    // actions keep a red accent so they stay recognizable.
    TuyaPalette(
        "mono",
        Color(0xFF111111), Color(0xFFEDEDED), Color(0xFFEDEDED), Color(0xFF1A1A1A),
        Color(0xFF6B6B6B), Color(0xFFB8B8B8),
        mono = true,
    ),
)

/** Stable ids of the two palette slots the user can color. */
const val CUSTOM_PALETTE_1 = "custom1"
const val CUSTOM_PALETTE_2 = "custom2"

/**
 * Builds a palette from a single accent color. Containers are the accent mixed
 * with white for the light scheme and with black for the dark one, and the
 * secondary tone keeps the hue while losing saturation toward gray, so one pick
 * still yields a coherent scheme instead of asking for six separate colors.
 */
fun customPalette(id: String, accent: Color): TuyaPalette = TuyaPalette(
    id = id,
    lightPrimary = accent,
    lightContainer = lerp(accent, Color.White, 0.86f),
    darkPrimary = lerp(accent, Color.White, 0.45f),
    darkContainer = lerp(accent, Color.Black, 0.68f),
    lightSecondary = lerp(accent, Color(0xFF4A5058), 0.45f),
    darkSecondary = lerp(accent, Color.White, 0.55f),
)

/**
 * Display order of all palettes: the seven built-in ones followed by the two user
 * colored slots, which keeps the three column grid full (nine cards, three rows).
 */
fun allPalettes(custom1: Int, custom2: Int): List<TuyaPalette> = TuyaPalettes + listOf(
    customPalette(CUSTOM_PALETTE_1, Color(custom1)),
    customPalette(CUSTOM_PALETTE_2, Color(custom2)),
)

fun paletteById(id: String?, palettes: List<TuyaPalette>): TuyaPalette =
    palettes.firstOrNull { it.id == id } ?: palettes.first()

// Neutrals are fixed per mode; a palette only swaps accents.
private val LightBg = Color(0xFFF7F9FC)
private val LightSurface = Color.White
private val LightSurfaceVariant = Color(0xFFEDF1F5)
private val LightOutlineVariant = Color(0xFFDDE4EB)
private val OnLight = Color(0xFF12181C)
private val OnLightVariant = Color(0xFF4A5560)

private val DarkBg = Color(0xFF101418)
private val DarkSurface = Color(0xFF171C21)
private val DarkSurfaceVariant = Color(0xFF232A31)
private val DarkOutlineVariant = Color(0xFF2F3841)
private val OnDark = Color(0xFFE4E8EC)
private val OnDarkVariant = Color(0xFFB4BFC9)

fun schemeFor(p: TuyaPalette, dark: Boolean): ColorScheme {
    // The grayscale palette owns a full tone ramp; cards separate by one step
    // of gray plus an outline instead of by a tinted container.
    if (p.mono) {
        return if (dark) darkColorScheme(
            primary = Color(0xFFEDEDED),
            onPrimary = Color(0xFF111111),
            primaryContainer = Color(0xFF262626),
            onPrimaryContainer = Color(0xFFEDEDED),
            inversePrimary = Color(0xFF111111),
            secondary = Color(0xFFB8B8B8),
            onSecondary = Color(0xFF111111),
            secondaryContainer = Color(0xFF232323),
            onSecondaryContainer = Color(0xFFD6D6D6),
            tertiary = Color(0xFFCFCFCF),
            onTertiary = Color(0xFF111111),
            tertiaryContainer = Color(0xFF1F1F1F),
            onTertiaryContainer = Color(0xFFD6D6D6),
            background = Color(0xFF0D0D0D),
            onBackground = Color(0xFFE8E8E8),
            surface = Color(0xFF141414),
            onSurface = Color(0xFFE8E8E8),
            surfaceVariant = Color(0xFF1E1E1E),
            onSurfaceVariant = Color(0xFFA8A8A8),
            surfaceTint = Color(0xFFEDEDED),
            inverseSurface = Color(0xFFE8E8E8),
            inverseOnSurface = Color(0xFF1A1A1A),
            error = Color(0xFFFF7A70),
            onError = Color(0xFF3A0905),
            errorContainer = Color(0xFF5C1510),
            onErrorContainer = Color(0xFFFFDAD6),
            outline = Color(0xFF4A4A4A),
            outlineVariant = Color(0xFF2C2C2C),
            scrim = Color.Black,
            surfaceDim = Color(0xFF0D0D0D),
            surfaceBright = Color(0xFF242424),
            surfaceContainerLowest = Color(0xFF0D0D0D),
            surfaceContainerLow = Color(0xFF151515),
            surfaceContainer = Color(0xFF191919),
            surfaceContainerHigh = Color(0xFF1F1F1F),
            surfaceContainerHighest = Color(0xFF262626),
        ) else lightColorScheme(
            primary = Color(0xFF111111),
            onPrimary = Color.White,
            primaryContainer = Color(0xFFEDEDED),
            onPrimaryContainer = Color(0xFF111111),
            inversePrimary = Color(0xFFEDEDED),
            secondary = Color(0xFF5C5C5C),
            onSecondary = Color.White,
            secondaryContainer = Color(0xFFEFEFEF),
            onSecondaryContainer = Color(0xFF2A2A2A),
            tertiary = Color(0xFF6B6B6B),
            onTertiary = Color.White,
            tertiaryContainer = Color(0xFFF0F0F0),
            onTertiaryContainer = Color(0xFF2A2A2A),
            background = Color(0xFFFAFAFA),
            onBackground = Color(0xFF111111),
            surface = Color.White,
            onSurface = Color(0xFF111111),
            surfaceVariant = Color(0xFFF2F2F2),
            onSurfaceVariant = Color(0xFF5C5C5C),
            surfaceTint = Color(0xFF111111),
            inverseSurface = Color(0xFF2A2A2A),
            inverseOnSurface = Color(0xFFF4F4F4),
            // The only hue kept in this palette: destructive actions must stay legible.
            error = Color(0xFFC62828),
            onError = Color.White,
            errorContainer = Color(0xFFFDECEA),
            onErrorContainer = Color(0xFF5A1410),
            outline = Color(0xFF8C8C8C),
            outlineVariant = Color(0xFFE6E6E6),
            scrim = Color.Black,
            surfaceDim = Color(0xFFEFEFEF),
            surfaceBright = Color.White,
            surfaceContainerLowest = Color.White,
            surfaceContainerLow = Color(0xFFF7F7F7),
            surfaceContainer = Color(0xFFF3F3F3),
            surfaceContainerHigh = Color(0xFFEEEEEE),
            surfaceContainerHighest = Color(0xFFE9E9E9),
        )
    }
    if (dark) {
        return darkColorScheme(
            primary = p.darkPrimary,
            onPrimary = p.darkContainer,
            primaryContainer = p.darkContainer,
            onPrimaryContainer = p.darkPrimary,
            inversePrimary = p.lightPrimary,
            secondary = p.darkSecondary,
            onSecondary = lerp(p.darkSecondary, Color.Black, 0.78f),
            secondaryContainer = lerp(p.darkSecondary, Color.Black, 0.72f),
            onSecondaryContainer = lerp(p.darkSecondary, Color.White, 0.66f),
            tertiary = lerp(p.darkSecondary, Color.White, 0.20f),
            onTertiary = Color.Black,
            tertiaryContainer = lerp(p.darkSecondary, Color.Black, 0.52f),
            onTertiaryContainer = lerp(p.darkSecondary, Color.White, 0.82f),
            background = DarkBg,
            onBackground = OnDark,
            surface = DarkSurface,
            onSurface = OnDark,
            surfaceVariant = lerp(DarkSurfaceVariant, p.darkPrimary, 0.10f),
            onSurfaceVariant = OnDarkVariant,
            surfaceTint = p.darkPrimary,
            inverseSurface = OnDark,
            inverseOnSurface = Color(0xFF1B2026),
            error = Color(0xFFFFB4AB),
            onError = Color(0xFF690005),
            errorContainer = Color(0xFF93000A),
            onErrorContainer = Color(0xFFFFDAD6),
            outline = Color(0xFF3C464F),
            outlineVariant = DarkOutlineVariant,
            scrim = Color.Black,
            surfaceDim = DarkBg,
            surfaceBright = lerp(DarkSurface, p.darkPrimary, 0.14f),
            surfaceContainerLowest = DarkBg,
            surfaceContainerLow = lerp(DarkBg, p.darkPrimary, 0.07f),
            surfaceContainer = lerp(DarkBg, p.darkPrimary, 0.14f),
            surfaceContainerHigh = lerp(DarkBg, p.darkPrimary, 0.20f),
            surfaceContainerHighest = lerp(DarkBg, p.darkPrimary, 0.26f),
        )
    }
    return lightColorScheme(
        primary = p.lightPrimary,
        onPrimary = Color.White,
        primaryContainer = p.lightContainer,
        onPrimaryContainer = lerp(p.lightPrimary, Color.Black, 0.30f),
        inversePrimary = p.darkPrimary,
        secondary = p.lightSecondary,
        onSecondary = Color.White,
        secondaryContainer = lerp(p.lightSecondary, Color.White, 0.84f),
        onSecondaryContainer = lerp(p.lightSecondary, Color.Black, 0.42f),
        tertiary = lerp(p.lightSecondary, Color.Black, 0.18f),
        onTertiary = Color.White,
        tertiaryContainer = lerp(p.lightSecondary, Color.White, 0.76f),
        onTertiaryContainer = lerp(p.lightSecondary, Color.Black, 0.48f),
        background = LightBg,
        onBackground = OnLight,
        surface = LightSurface,
        onSurface = OnLight,
        surfaceVariant = lerp(LightSurfaceVariant, p.lightPrimary, 0.06f),
        onSurfaceVariant = OnLightVariant,
        surfaceTint = p.lightPrimary,
        inverseSurface = Color(0xFF2A3138),
        inverseOnSurface = Color(0xFFEFF2F6),
        error = Color(0xFFB3261E),
        onError = Color.White,
        errorContainer = Color(0xFFFFDAD6),
        onErrorContainer = Color(0xFF410E0B),
        outline = Color(0xFF74808C),
        outlineVariant = LightOutlineVariant,
        scrim = Color.Black,
        surfaceDim = lerp(LightBg, p.lightPrimary, 0.09f),
        surfaceBright = LightSurface,
        surfaceContainerLowest = LightSurface,
        surfaceContainerLow = lerp(LightBg, p.lightPrimary, 0.05f),
        surfaceContainer = lerp(LightBg, p.lightPrimary, 0.10f),
        surfaceContainerHigh = lerp(LightBg, p.lightPrimary, 0.14f),
        surfaceContainerHighest = lerp(LightBg, p.lightPrimary, 0.18f),
    )
}
