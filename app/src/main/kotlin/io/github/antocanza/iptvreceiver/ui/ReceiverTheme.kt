package io.github.antocanza.iptvreceiver.ui

import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Surface
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import io.github.antocanza.iptvreceiver.isTelevision
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

// Use the launcher mark's mint on deep blue, with opaque surfaces for legibility over video.
private val Night = darkColorScheme(
    primary = Color(0xFF55E6C7), onPrimary = Color(0xFF002F2A),
    primaryContainer = Color(0xFF104D48), onPrimaryContainer = Color(0xFFACF7E5),
    inversePrimary = Color(0xFF006B5C), surfaceTint = Color(0xFF55E6C7),
    secondary = Color(0xFFB4C9FF), onSecondary = Color(0xFF082652),
    secondaryContainer = Color(0xFF243C65), onSecondaryContainer = Color(0xFFDFE9FF),
    tertiary = Color(0xFFD8B9FF), onTertiary = Color(0xFF38175F),
    tertiaryContainer = Color(0xFF433061), onTertiaryContainer = Color(0xFFF1DEFF),
    background = Color(0xFF090F1D), onBackground = Color(0xFFF4F7FF),
    surface = Color(0xFF090F1D), onSurface = Color(0xFFF4F7FF),
    surfaceDim = Color(0xFF090F1D), surfaceBright = Color(0xFF34425B),
    surfaceContainerLowest = Color(0xFF050A14), surfaceContainerLow = Color(0xFF111B2E),
    surfaceContainer = Color(0xFF172338), surfaceContainerHigh = Color(0xFF1C2A42),
    surfaceContainerHighest = Color(0xFF24334D), surfaceVariant = Color(0xFF22314A),
    onSurfaceVariant = Color(0xFFBCCAE0), outline = Color(0xFF879BB8),
    outlineVariant = Color(0xFF32435E), inverseSurface = Color(0xFFE5EDFF),
    inverseOnSurface = Color(0xFF162338),
    error = Color(0xFFFFB4AE), onError = Color(0xFF5C111B),
    errorContainer = Color(0xFF642734), onErrorContainer = Color(0xFFFFDFDD),
)

private val ReceiverShapes = Shapes(
    extraSmall = RoundedCornerShape(8.dp), small = RoundedCornerShape(12.dp),
    medium = RoundedCornerShape(16.dp), large = RoundedCornerShape(20.dp),
    extraLarge = RoundedCornerShape(24.dp),
)

private val ReceiverText = Typography().let {
    Typography(
        headlineMedium = it.headlineMedium.copy(fontWeight = FontWeight.Bold, letterSpacing = (-0.6).sp),
        headlineSmall = it.headlineSmall.copy(fontWeight = FontWeight.Bold, letterSpacing = (-0.4).sp),
        titleLarge = it.titleLarge.copy(fontWeight = FontWeight.SemiBold, letterSpacing = (-0.25).sp),
        titleMedium = it.titleMedium.copy(fontWeight = FontWeight.SemiBold, letterSpacing = 0.sp),
        labelLarge = it.labelLarge.copy(fontWeight = FontWeight.SemiBold),
    )
}

@Composable
internal fun ReceiverTheme(content: @Composable () -> Unit) {
    CompositionLocalProvider(LocalTv provides isTelevision(LocalConfiguration.current.uiMode)) {
        MaterialTheme(colorScheme = Night, shapes = ReceiverShapes, typography = ReceiverText) {
            Surface(content = content)
        }
    }
}
