package app.deltabudget.ui

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialExpressiveTheme
import androidx.compose.material3.MotionScheme
import androidx.compose.material3.Typography
import androidx.compose.material3.dynamicDarkColorScheme
import androidx.compose.material3.dynamicLightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight

/** Material leaves the emphasized styles as light as the others. */
private val TYPE = Typography().run {
    copy(
        displayLargeEmphasized = displayLarge.copy(fontWeight = FontWeight.SemiBold),
        displaySmallEmphasized = displaySmall.copy(fontWeight = FontWeight.SemiBold),
        headlineMediumEmphasized = headlineMedium.copy(fontWeight = FontWeight.SemiBold),
        titleLargeEmphasized = titleLarge.copy(fontWeight = FontWeight.SemiBold),
        titleMediumEmphasized = titleMedium.copy(fontWeight = FontWeight.SemiBold),
    )
}

/** The colours of the phone. A page is tinted, so that the brighter groups and cards on it stand out. */
@Composable
fun AppTheme(content: @Composable () -> Unit) {
    val context = LocalContext.current
    val colors = if (isSystemInDarkTheme()) dynamicDarkColorScheme(context) else dynamicLightColorScheme(context)
    MaterialExpressiveTheme(colors.copy(background = colors.surfaceContainer), MotionScheme.expressive(), typography = TYPE, content = content)
}
