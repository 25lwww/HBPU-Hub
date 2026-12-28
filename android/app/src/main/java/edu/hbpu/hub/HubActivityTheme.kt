package edu.hbpu.hub

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext

/** 让独立功能页复用当前 Hub 的深浅色、渐变背景与圆角表面。 */
@Composable
fun HubActivityTheme(content: @Composable () -> Unit) {
    val context = LocalContext.current.applicationContext
    val plan = remember { PlanStore.load(context) }
    val dark = when (plan.theme) { 1 -> true; 2 -> false; else -> isSystemInDarkTheme() }
    val hc = hubColors(dark)
    val scheme = (if (dark) darkColorScheme(
        primary = hc.accent, secondary = Color(0xFFB6C3E0), background = hc.bgBottom,
        surface = hc.surface, onBackground = hc.fg, onSurface = hc.fg
    ) else lightColorScheme(
        primary = hc.accent, secondary = Color(0xFF6483DC), background = hc.bgBottom,
        surface = hc.surface, onBackground = hc.fg, onSurface = hc.fg
    )).hubSurfaces(dark)
    MaterialTheme(colorScheme = scheme) {
        HubInteractionFeedback { HubSkyBackground(hc) { content() } }
    }
}
