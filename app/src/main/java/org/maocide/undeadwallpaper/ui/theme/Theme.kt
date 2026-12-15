package org.maocide.undeadwallpaper.ui.theme

import android.app.Activity
import android.content.Context
import android.content.res.Configuration
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialExpressiveTheme
import androidx.compose.material3.MotionScheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.Typography
import androidx.compose.material3.dynamicDarkColorScheme
import androidx.compose.material3.dynamicLightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.SideEffect
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.font.DeviceFontFamilyName
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.core.view.WindowCompat

/**
 * Pixel system Google Sans Flex font family loaded directly from the device's
 * `/product/etc/fonts_customization.xml` via [DeviceFontFamilyName].
 */
private val GoogleSansFlexFamily = FontFamily(
    Font(DeviceFontFamilyName("google-sans-flex"), FontWeight.Normal, FontStyle.Normal),
    Font(DeviceFontFamilyName("google-sans-flex"), FontWeight.Medium, FontStyle.Normal),
    Font(DeviceFontFamilyName("google-sans-flex"), FontWeight.SemiBold, FontStyle.Normal),
    Font(DeviceFontFamilyName("google-sans-flex"), FontWeight.Bold, FontStyle.Normal),
    Font(DeviceFontFamilyName("google-sans-flex"), FontWeight.Normal, FontStyle.Italic),
    Font(DeviceFontFamilyName("google-sans-flex"), FontWeight.Medium, FontStyle.Italic),
    Font(DeviceFontFamilyName("google-sans-flex"), FontWeight.Bold, FontStyle.Italic),
)

private val PixelExpressiveTypography: Typography = Typography().run {
    copy(
        displayLarge = displayLarge.copy(fontFamily = GoogleSansFlexFamily),
        displayMedium = displayMedium.copy(fontFamily = GoogleSansFlexFamily),
        displaySmall = displaySmall.copy(fontFamily = GoogleSansFlexFamily),
        headlineLarge = headlineLarge.copy(fontFamily = GoogleSansFlexFamily),
        headlineMedium = headlineMedium.copy(fontFamily = GoogleSansFlexFamily),
        headlineSmall = headlineSmall.copy(fontFamily = GoogleSansFlexFamily),
        titleLarge = titleLarge.copy(fontFamily = GoogleSansFlexFamily),
        titleMedium = titleMedium.copy(fontFamily = GoogleSansFlexFamily),
        titleSmall = titleSmall.copy(fontFamily = GoogleSansFlexFamily),
        bodyLarge = bodyLarge.copy(fontFamily = GoogleSansFlexFamily),
        bodyMedium = bodyMedium.copy(fontFamily = GoogleSansFlexFamily),
        bodySmall = bodySmall.copy(fontFamily = GoogleSansFlexFamily),
        labelLarge = labelLarge.copy(fontFamily = GoogleSansFlexFamily),
        labelMedium = labelMedium.copy(fontFamily = GoogleSansFlexFamily),
        labelSmall = labelSmall.copy(fontFamily = GoogleSansFlexFamily),
        displayLargeEmphasized = displayLargeEmphasized.copy(fontFamily = GoogleSansFlexFamily),
        displayMediumEmphasized = displayMediumEmphasized.copy(fontFamily = GoogleSansFlexFamily),
        displaySmallEmphasized = displaySmallEmphasized.copy(fontFamily = GoogleSansFlexFamily),
        headlineLargeEmphasized = headlineLargeEmphasized.copy(fontFamily = GoogleSansFlexFamily),
        headlineMediumEmphasized = headlineMediumEmphasized.copy(fontFamily = GoogleSansFlexFamily),
        headlineSmallEmphasized = headlineSmallEmphasized.copy(fontFamily = GoogleSansFlexFamily),
        titleLargeEmphasized = titleLargeEmphasized.copy(fontFamily = GoogleSansFlexFamily),
        titleMediumEmphasized = titleMediumEmphasized.copy(fontFamily = GoogleSansFlexFamily),
        titleSmallEmphasized = titleSmallEmphasized.copy(fontFamily = GoogleSansFlexFamily),
        bodyLargeEmphasized = bodyLargeEmphasized.copy(fontFamily = GoogleSansFlexFamily),
        bodyMediumEmphasized = bodyMediumEmphasized.copy(fontFamily = GoogleSansFlexFamily),
        bodySmallEmphasized = bodySmallEmphasized.copy(fontFamily = GoogleSansFlexFamily),
        labelLargeEmphasized = labelLargeEmphasized.copy(fontFamily = GoogleSansFlexFamily),
        labelMediumEmphasized = labelMediumEmphasized.copy(fontFamily = GoogleSansFlexFamily),
        labelSmallEmphasized = labelSmallEmphasized.copy(fontFamily = GoogleSansFlexFamily),
    )
}

/**
 * Clean Pixel-style Material 3 Expressive theme.
 *
 * minSdk is 35, so dynamic color is always available; the scheme is passed
 * through unmodified (no custom color overrides) and paired with the
 * expressive motion scheme. Default [Typography] and the default expressive
 * [Shapes] are used as-is.
 */
@Composable
fun VideoWallpaperTheme(
    darkTheme: Boolean = isSystemInDarkTheme(),
    dynamicColor: Boolean = true,
    content: @Composable () -> Unit
) {
    val context = LocalContext.current
    // minSdk 35: dynamic color is always available, so the scheme is passed
    // through unmodified. [dynamicColor] is kept for call-site compatibility.
    val colorScheme = if (darkTheme) {
        dynamicDarkColorScheme(context)
    } else {
        dynamicLightColorScheme(context)
    }

    val view = LocalView.current
    if (!view.isInEditMode) {
        SideEffect {
            val window = (view.context as Activity).window
            val insetsController = WindowCompat.getInsetsController(window, view)
            insetsController.isAppearanceLightStatusBars = !darkTheme
            insetsController.isAppearanceLightNavigationBars = !darkTheme
        }
    }

    MaterialExpressiveTheme(
        colorScheme = colorScheme,
        motionScheme = MotionScheme.expressive(),
        shapes = Shapes(),
        typography = PixelExpressiveTypography,
        content = content
    )
}

/** True when the current configuration reports a night (dark) UI mode. */
@Composable
fun isSystemDarkMode(): Boolean {
    val configuration = LocalConfiguration.current
    return (configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) ==
        Configuration.UI_MODE_NIGHT_YES
}

/** Convenience for ViewModel-free call sites that only have a [Context]. */
fun Context.isSystemDarkMode(): Boolean =
    (resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) ==
        Configuration.UI_MODE_NIGHT_YES
