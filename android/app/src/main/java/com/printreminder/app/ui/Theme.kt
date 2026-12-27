package com.printreminder.app.ui

import android.app.Activity
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.IndicationNodeFactory
import androidx.compose.foundation.LocalIndication
import androidx.compose.foundation.LocalOverscrollConfiguration
import androidx.compose.foundation.interaction.InteractionSource
import androidx.compose.foundation.interaction.PressInteraction
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.ContentDrawScope
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.node.DelegatableNode
import androidx.compose.ui.node.DrawModifierNode
import androidx.compose.ui.node.invalidateDraw
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.core.view.WindowCompat
import com.printreminder.app.Fonts
import com.printreminder.app.core.Palette
import com.printreminder.app.core.Settings
import kotlinx.coroutines.launch

val PRESETS = listOf(
    Palette("black", "Black", 0xFF000000, 0xFF141414, 0xFFF2F2F2, 0xFFFFFFFF),
    Palette("carbon", "Carbon", 0xFF121315, 0xFF1D1F22, 0xFFECEAE4, 0xFFF2B84B),
    Palette("harbor", "Harbor", 0xFF0E1620, 0xFF182433, 0xFFE4ECF4, 0xFF6CB6F0),
    Palette("moss", "Moss", 0xFF10160F, 0xFF1B241A, 0xFFE6EDE2, 0xFF9CCB6B),
    Palette("brick", "Brick", 0xFF191211, 0xFF271C1A, 0xFFF3E8E4, 0xFFEE8060),
)

const val CORK = "cork"
private val CORK_COLORS = Palette(CORK, "Cork", 0xFFBE9262, 0xFFFBF6E9, 0xFF23180E, 0xFF9C2A1F)

/** Red is the page and the call to action; everything else is black, white or grey. */
private val P5_COLORS = Palette(P5, "Persona 5", 0xFFC8000F, 0xFF0A0A0A, 0xFFFFFFFF, 0xFFC8000F)

fun Settings.palette() = (PRESETS + customThemes).find { it.id == themeId } ?: PRESETS[0]

/** True while the bulletin board look is on. */
val LocalCork = staticCompositionLocalOf { false }

/** The bottom bar: a wooden frame on the cork board, else the card color. */
val barColor @Composable get() = if (LocalCork.current) Color(0xFF38220F) else if (LocalP5.current) Color(0xFF0A0A0A) else MaterialTheme.colorScheme.surfaceContainer
val onBarColor @Composable get() = if (LocalCork.current) Color(0xFFF6E7CF) else MaterialTheme.colorScheme.onSurface

/** Instant feedback while a finger is down, instead of Material's spreading, fading ripple: a highlight, or a [kick] on the Persona 5 look. */
private class Press(private val kick: Boolean) : IndicationNodeFactory {
    override fun create(interactionSource: InteractionSource): DelegatableNode = Node(interactionSource, kick)
    override fun equals(other: Any?) = other is Press && other.kick == kick
    override fun hashCode() = kick.hashCode()

    private class Node(private val source: InteractionSource, private val kick: Boolean) : Modifier.Node(), DrawModifierNode {
        private var down = 0
        override fun onAttach() {
            coroutineScope.launch {
                source.interactions.collect {
                    when (it) {
                        is PressInteraction.Press -> down++
                        is PressInteraction.Release, is PressInteraction.Cancel -> down--
                        else -> return@collect
                    }
                    invalidateDraw()
                }
            }
        }

        override fun ContentDrawScope.draw() {
            if (kick && down > 0) return withTransform({ rotate(-2.5f); scale(0.93f, 0.93f) }) { this@draw.drawContent() }
            drawContent()
            if (down > 0) drawRect(Color.Gray, alpha = 0.35f)
        }
    }
}

@OptIn(ExperimentalFoundationApi::class, ExperimentalMaterial3Api::class)
@Composable
fun AppTheme(s: Settings, content: @Composable () -> Unit) {
    val cork = s.look == CORK
    val p5 = s.look == P5
    val p = if (cork) CORK_COLORS else if (p5) P5_COLORS else s.palette()
    val bg = Color(p.bg); val surface = Color(p.surface); val text = Color(p.text); val accent = Color(p.accent)
    val muted = if (cork) Color(0xFF4A3320) else if (p5) Color(0xFFF1DCDC) else lerp(text, bg, 0.32f)
    val onAccent = if (accent.luminance() > 0.35f) Color(0xFF141414) else Color.White
    val raised = lerp(surface, text, 0.08f)
    val dark = surface.luminance() < 0.4f
    val base = if (dark) darkColorScheme() else lightColorScheme()
    val colors = base.copy(
        primary = accent, onPrimary = onAccent, primaryContainer = lerp(surface, accent, 0.28f), onPrimaryContainer = text,
        secondary = accent, onSecondary = onAccent, secondaryContainer = lerp(surface, accent, 0.28f), onSecondaryContainer = text,
        background = bg, onBackground = text, surface = bg, onSurface = text, onSurfaceVariant = muted,
        surfaceContainer = surface, surfaceContainerHigh = raised, surfaceContainerHighest = raised,
        outline = if (p5) Color.White else lerp(surface, text, 0.38f), outlineVariant = lerp(surface, text, 0.16f),
        error = if (p5) Color(0xFFFF6B6B) else if (dark) Color(0xFFFF8A80) else Color(0xFFA31515),
    )
    val view = LocalView.current
    SideEffect {
        val window = (view.context as? Activity)?.window ?: return@SideEffect
        WindowCompat.getInsetsController(window, view).apply {
            isAppearanceLightStatusBars = !p5 && bg.luminance() > 0.3f
            isAppearanceLightNavigationBars = !cork && surface.luminance() > 0.4f
        }
    }
    val c = LocalContext.current
    val heading = remember(s.headingFont) { FontFamily(Fonts.load(c, s.headingFont)) }
    val body = remember(s.bodyFont) { FontFamily(Fonts.load(c, s.bodyFont)) }
    val b = Typography()
    // Without ligatures: the ticket font has capitals only, but its joined "fi" is lowercase. Tickets print without them too.
    val plain = "'liga' 0, 'clig' 0"
    fun TextStyle.h() = copy(fontFeatureSettings = plain, fontFamily = heading, fontWeight = FontWeight.SemiBold, fontSize = fontSize * s.textScale, lineHeight = lineHeight * s.textScale)
    fun TextStyle.t() = copy(fontFeatureSettings = plain, fontFamily = body, fontWeight = if (s.boldText) FontWeight.Bold else fontWeight, fontSize = fontSize * s.textScale, lineHeight = lineHeight * s.textScale)
    MaterialTheme(
        colorScheme = colors,
        typography = Typography(
            headlineLarge = b.headlineLarge.h(), headlineMedium = b.headlineMedium.h(), headlineSmall = b.headlineSmall.h(),
            titleLarge = b.titleLarge.h(), titleMedium = b.titleMedium.h(), titleSmall = b.titleSmall.h(),
            bodyLarge = b.bodyLarge.t(), bodyMedium = b.bodyMedium.t(), bodySmall = b.bodySmall.t(),
            labelLarge = b.labelLarge.t(), labelMedium = b.labelMedium.t(), labelSmall = b.labelSmall.t(),
        ),
    ) {
        CompositionLocalProvider(LocalCork provides cork, LocalP5 provides p5, LocalContentColor provides text, LocalIndication provides Press(p5),
            LocalRippleConfiguration provides null, LocalOverscrollConfiguration provides null, content = content)
    }
}
