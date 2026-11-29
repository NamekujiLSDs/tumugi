package cc.namekuji.tumugi.ui.theme

import android.os.Build
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.dynamicDarkColorScheme
import androidx.compose.material3.dynamicLightColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import cc.namekuji.tumugi.data.ThemeMode

val SoftShapes = Shapes(
    extraSmall = RoundedCornerShape(4.dp),
    small = RoundedCornerShape(4.dp),
    medium = RoundedCornerShape(8.dp),
    large = RoundedCornerShape(8.dp),
    extraLarge = RoundedCornerShape(12.dp)
)

fun isColorLight(color: Color): Boolean = color.luminance() > 0.5f

fun getCustomColorScheme(accentColorHex: String, isDark: Boolean, isBlack: Boolean): ColorScheme {
    val defaultAccentHex = if (isDark) "#3B82F6" else "#2563EB"
    val resolvedAccent = if (accentColorHex.isBlank() || accentColorHex.equals("#000000", ignoreCase = true)) {
        defaultAccentHex
    } else {
        accentColorHex
    }

    val primaryColor = try {
        Color(android.graphics.Color.parseColor(resolvedAccent))
    } catch (_: Exception) {
        if (isDark) ModernBlue else Color(0xFF2563EB)
    }

    val onPrimaryColor = if (isColorLight(primaryColor)) Color.Black else Color.White

    return if (isBlack) {
        darkColorScheme(
            primary = primaryColor,
            onPrimary = onPrimaryColor,
            primaryContainer = primaryColor.copy(alpha = 0.2f),
            onPrimaryContainer = primaryColor,
            secondary = Color(0xFF818CF8),
            onSecondary = Color.Black,
            secondaryContainer = Color(0xFF1E1B4B),
            onSecondaryContainer = Color(0xFFC7D2FE),
            background = Color.Black,
            onBackground = ModernTextPrimary,
            surface = Color(0xFF09090B),
            onSurface = ModernTextPrimary,
            surfaceVariant = Color(0xFF141416),
            onSurfaceVariant = ModernTextSecondary,
            outline = Color(0xFF27272A),
            outlineVariant = Color(0xFF3F3F46),
            error = ModernDangerDark,
            onError = Color(0xFF450A0A),
            errorContainer = ModernDangerContainerDark,
            onErrorContainer = ModernDangerOnContainerDark
        )
    } else if (isDark) {
        darkColorScheme(
            primary = primaryColor,
            onPrimary = onPrimaryColor,
            primaryContainer = primaryColor.copy(alpha = 0.2f),
            onPrimaryContainer = primaryColor,
            secondary = Color(0xFF818CF8),
            onSecondary = Color.Black,
            secondaryContainer = Color(0xFF1E1B4B),
            onSecondaryContainer = Color(0xFFC7D2FE),
            background = ModernDarkBg,
            onBackground = ModernTextPrimary,
            surface = ModernDarkSurface,
            onSurface = ModernTextPrimary,
            surfaceVariant = ModernDarkCard,
            onSurfaceVariant = ModernTextSecondary,
            outline = ModernDarkLine,
            outlineVariant = Color(0xFF4B5563),
            error = ModernDangerDark,
            onError = Color(0xFF450A0A),
            errorContainer = ModernDangerContainerDark,
            onErrorContainer = ModernDangerOnContainerDark
        )
    } else {
        lightColorScheme(
            primary = primaryColor,
            onPrimary = onPrimaryColor,
            primaryContainer = primaryColor.copy(alpha = 0.12f),
            onPrimaryContainer = primaryColor,
            secondary = Color(0xFF4F46E5),
            onSecondary = Color.White,
            secondaryContainer = Color(0xFFEEF2FF),
            onSecondaryContainer = Color(0xFF312E81),
            background = Color(0xFFF2F2F7),
            onBackground = Color(0xFF1C1C1E),
            surface = Color.White,
            onSurface = Color(0xFF1C1C1E),
            surfaceVariant = Color(0xFFF9FAFB),
            onSurfaceVariant = Color(0xFF6B7280),
            outline = Color(0xFFE5E7EB),
            outlineVariant = Color(0xFFD1D5DB),
            error = ModernDangerLight,
            onError = Color.White,
            errorContainer = Color(0xFFFEE2E2),
            onErrorContainer = Color(0xFF991B1B)
        )
    }
}

@Composable
fun TumugiTheme(
    themeMode: ThemeMode = ThemeMode.SYSTEM,
    accentColorHex: String = "#000000",
    enableDynamicColor: Boolean = false,
    isOledPureBlack: Boolean = false,
    content: @Composable () -> Unit
) {
    val context = LocalContext.current
    val isSystemDark = isSystemInDarkTheme()
    val isDark = when (themeMode) {
        ThemeMode.LIGHT -> false
        ThemeMode.DARK, ThemeMode.BLACK -> true
        ThemeMode.SYSTEM -> isSystemDark
    }
    val isBlack = themeMode == ThemeMode.BLACK || (isDark && isOledPureBlack)

    val colorScheme = remember(enableDynamicColor, isDark, isBlack, accentColorHex, context) {
        if (enableDynamicColor && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            if (isDark) {
                val dynamic = dynamicDarkColorScheme(context).copy(
                    error = ModernDangerDark,
                    onError = Color(0xFF450A0A),
                    errorContainer = ModernDangerContainerDark,
                    onErrorContainer = ModernDangerOnContainerDark
                )
                if (isBlack) {
                    dynamic.copy(
                        background = Color.Black,
                        surface = Color(0xFF09090B),
                        surfaceVariant = Color(0xFF131315)
                    )
                } else {
                    dynamic
                }
            } else {
                dynamicLightColorScheme(context)
            }
        } else {
            getCustomColorScheme(accentColorHex, isDark, isBlack)
        }
    }

    MaterialTheme(
        colorScheme = colorScheme,
        typography = Typography,
        shapes = SoftShapes,
        content = content
    )
}
