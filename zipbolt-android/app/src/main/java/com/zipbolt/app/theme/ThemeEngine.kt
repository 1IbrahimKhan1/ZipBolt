package com.zipbolt.app.theme

import android.os.Build
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.tween
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.dynamicDarkColorScheme
import androidx.compose.material3.dynamicLightColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext

data class ZipBoltThemePreset(
    val id: String,
    val name: String,
    val isDark: Boolean,
    val background: Color,
    val surface: Color,
    val surfaceVariant: Color,
    val primary: Color,
    val onBackground: Color,
    val onSurfaceVariant: Color,
    val folderColor: Color,
    val archiveColor: Color
)

object ThemeEngine {
    val presets = listOf(
        ZipBoltThemePreset(
            id = "dark_obsidian",
            name = "Dark Obsidian",
            isDark = true,
            background = Color(0xFF12151B),
            surface = Color(0xFF181C24),
            surfaceVariant = Color(0xFF202530),
            primary = Color(0xFF3B82F6),
            onBackground = Color(0xFFE6EBF5),
            onSurfaceVariant = Color(0xFF9AA4B8),
            folderColor = Color(0xFFFBBF24),
            archiveColor = Color(0xFF38BDF8)
        ),
        ZipBoltThemePreset(
            id = "amoled_black",
            name = "AMOLED Black",
            isDark = true,
            background = Color(0xFF000000),
            surface = Color(0xFF0A0A0D),
            surfaceVariant = Color(0xFF141419),
            primary = Color(0xFF38BDF8),
            onBackground = Color(0xFFF3F4F6),
            onSurfaceVariant = Color(0xFF9CA3AF),
            folderColor = Color(0xFFFBBF24),
            archiveColor = Color(0xFF2DD4BF)
        ),
        ZipBoltThemePreset(
            id = "nord",
            name = "Nord",
            isDark = true,
            background = Color(0xFF2E3440),
            surface = Color(0xFF3B4252),
            surfaceVariant = Color(0xFF434C5E),
            primary = Color(0xFF88C0D0),
            onBackground = Color(0xFFECEFF4),
            onSurfaceVariant = Color(0xFFD8DEE9),
            folderColor = Color(0xFFEBCB8B),
            archiveColor = Color(0xFF81A1C1)
        ),
        ZipBoltThemePreset(
            id = "matrix_emerald",
            name = "Matrix Emerald",
            isDark = true,
            background = Color(0xFF0B110E),
            surface = Color(0xFF101A15),
            surfaceVariant = Color(0xFF17251E),
            primary = Color(0xFF10B981),
            onBackground = Color(0xFFE6F4EC),
            onSurfaceVariant = Color(0xFF88B09A),
            folderColor = Color(0xFFFCD34D),
            archiveColor = Color(0xFF2DD4BF)
        ),
        ZipBoltThemePreset(
            id = "light_paper",
            name = "Light Paper",
            isDark = false,
            background = Color(0xFFF5F7FA),
            surface = Color(0xFFFFFFFF),
            surfaceVariant = Color(0xFFECEFF4),
            primary = Color(0xFF2563EB),
            onBackground = Color(0xFF1A202C),
            onSurfaceVariant = Color(0xFF5A6577),
            folderColor = Color(0xFFD97706),
            archiveColor = Color(0xFF0284C7)
        )
    )

    fun byId(id: String): ZipBoltThemePreset =
        presets.firstOrNull { it.id == id } ?: presets.first()

    fun parseHexOrNull(hex: String): Color? {
        val clean = hex.trim().removePrefix("#")
        if (clean.length != 6) return null
        return runCatching {
            Color(android.graphics.Color.parseColor("#$clean"))
        }.getOrNull()
    }
}

@Composable
fun ZipBoltTheme(
    preset: ZipBoltThemePreset,
    useDynamicColor: Boolean = false,
    customAccentHex: String = "",
    content: @Composable () -> Unit
) {
    val context = LocalContext.current
    val baseScheme: ColorScheme = if (useDynamicColor && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
        if (preset.isDark) dynamicDarkColorScheme(context) else dynamicLightColorScheme(context)
    } else {
        val accent = ThemeEngine.parseHexOrNull(customAccentHex) ?: preset.primary
        if (preset.isDark) {
            darkColorScheme(
                primary = accent,
                background = preset.background,
                surface = preset.surface,
                surfaceVariant = preset.surfaceVariant,
                onBackground = preset.onBackground,
                onSurface = preset.onBackground,
                onSurfaceVariant = preset.onSurfaceVariant
            )
        } else {
            lightColorScheme(
                primary = accent,
                background = preset.background,
                surface = preset.surface,
                surfaceVariant = preset.surfaceVariant,
                onBackground = preset.onBackground,
                onSurface = preset.onBackground,
                onSurfaceVariant = preset.onSurfaceVariant
            )
        }
    }

    // Smooth color transitions when switching themes or toggling Material You
    val spec = tween<Color>(durationMillis = 280)
    val primary by animateColorAsState(baseScheme.primary, spec, label = "primary")
    val background by animateColorAsState(baseScheme.background, spec, label = "background")
    val surface by animateColorAsState(baseScheme.surface, spec, label = "surface")
    val surfaceVariant by animateColorAsState(baseScheme.surfaceVariant, spec, label = "surfaceVariant")

    val animatedScheme = baseScheme.copy(
        primary = primary,
        background = background,
        surface = surface,
        surfaceVariant = surfaceVariant
    )
    MaterialTheme(colorScheme = animatedScheme, content = content)
}
