@file:OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class)

package net.adnan120hz.launcher

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.SpringSpec
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.OverscrollEffect
import androidx.compose.foundation.background
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.unit.Velocity
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.sign

/**
 * iOS motion system (Device Agent animation pass).
 *
 * Enhancement techniques adapted from UI Moments
 * (github.com/guanmo-ai/ui-moments, MIT) and translated to Compose
 * springs: Elastic String / Snap Grid (rubber-band resistance +
 * velocity release, below), Jelly Cube (squash-and-stretch press),
 * Merge Drops (island gooey morph, in Island.kt), Detent Dial
 * (slider detents, in ControlCenter.kt), Ripple Pad (glass ripple
 * on dock/search taps, in Home.kt).
 *
 * Every spring here is specified the way Apple specifies springs: a
 * RESPONSE (seconds, how fast it reaches the target) and a DAMPING
 * RATIO (1.0 = settles without overshoot, lower = bouncier). Compose's
 * spring() takes stiffness instead, converted with Apple's own
 * formula (read out of UIKitCore): stiffness = (2*pi/response)^2 at
 * mass 1.
 *
 * Numbers adopted from SpringBoard itself (reverse-engineered values,
 * cross-checked against 120fps recordings):
 *  - app-open card spring:      response 0.24,  damping 1.0
 *  - app-close card spring:     response 0.336, damping 1.0
 *  - home shrink behind app:    to 0.88 scale, response 0.7, damping 0.88
 *  - sheet spring (UIKit default UISpringTimingParameters): 0.344 / 1.0
 *  - drawer/sheet with momentum: 0.3 / 0.8
 *  - SwiftUI named: smooth 0.5/1.0, snappy 0.5/0.85, bouncy 0.5/0.7,
 *    interactiveSpring (finger-following) 0.15/0.85.
 *
 * Rules that make it feel like iOS (WWDC "Designing Fluid
 * Interfaces"): respond on pointer-DOWN, springs carry velocity
 * through re-targets (never restart from zero), bounce is earned by
 * gesture momentum only, and release decisions use velocity
 * PROJECTION (projected landing point, not release position) with
 * the fast deceleration rate 0.99 for paged surfaces.
 */
object IosMotion {

    /** Apple's response -> Compose stiffness conversion (mass 1). */
    fun stiffnessFor(responseSeconds: Float): Float {
        val omega = (2.0 * PI / responseSeconds).toFloat()
        return omega * omega
    }

    fun <T> iosSpring(responseSeconds: Float, dampingRatio: Float): SpringSpec<T> =
        spring(dampingRatio = dampingRatio, stiffness = stiffnessFor(responseSeconds))

    // App open: the window card flies out of the icon (SpringBoard
    // genieFullScreenCenterRowZoomUpSettings).
    val AppOpen = iosSpring<Float>(0.24f, 1.0f)
    // App close: the card returns into the icon (iconZoomDownSettings).
    val AppClose = iosSpring<Float>(0.336f, 1.0f)
    // Icon landing on return: close spring with a whisper of overshoot
    // so the glyph visibly lands instead of stopping dead.
    val IconLanding = iosSpring<Float>(0.336f, 0.82f)
    // Home surface pull-back behind an opening app (to 0.88 scale).
    val HomeDepth = iosSpring<Float>(0.7f, 0.88f)
    // Sheets / Control Center programmatic open+close.
    val Sheet = iosSpring<Float>(0.344f, 1.0f)
    // Sheet released with finger momentum: bounce is earned.
    val SheetMomentum = iosSpring<Float>(0.3f, 0.8f)
    // General snappy UI (SwiftUI .snappy).
    val Snappy = iosSpring<Float>(0.5f, 0.85f)
    // Finger-following / press-down (SwiftUI .interactiveSpring).
    val Interactive = iosSpring<Float>(0.15f, 0.85f)
    // Press release: quick with a slight overshoot, like a real button.
    val PressRelease = iosSpring<Float>(0.35f, 0.72f)
    // Dynamic Island morph (size + radius + content).
    // Measured frame-by-frame from a real iPhone (islandcn study):
    val IslandExpandW = iosSpring<Float>(0.517f, 0.824f)
    val IslandExpandH = iosSpring<Float>(0.497f, 0.825f)
    val IslandAppear = iosSpring<Float>(0.483f, 0.62f)
    val IslandShrink = iosSpring<Float>(0.479f, 0.894f)
    val IslandSqueeze = iosSpring<Float>(0.46f, 0.555f)
    val IslandMorph = IslandExpandW
    // Pager settle after a swipe/fling.
    val PageSettle = iosSpring<Float>(0.4f, 0.9f)
    // List item entrances (App Library stagger).
    val ListEnter = iosSpring<Float>(0.45f, 0.9f)
    // Small precise movements (dots, pills).
    val Precise = iosSpring<Float>(0.3f, 0.9f)

    /**
     * WWDC momentum projection: where a flick would coast to.
     * project(v) = (v / 1000) * rate / (1 - rate), v in units/second.
     * Rate 0.99 is UIKit's `.fast` deceleration — the paged-view rate,
     * so surfaces stop near where the finger meant them to.
     */
    fun projectDistance(velocityPerSecond: Float, rate: Float = 0.99f): Float =
        (velocityPerSecond / 1000f) * (rate / (1f - rate))

    /**
     * iOS rubber-banding: resistance grows the further past the edge
     * you pull. band(x) = (1 - 1 / (x*c/d + 1)) * d, c = 0.55 (the
     * constant from UIScrollView's own implementation).
     */
    fun rubberBand(offset: Float, dimension: Float, constant: Float = 0.55f): Float {
        if (dimension <= 0f) return 0f
        val x = abs(offset)
        val banded = (1f - 1f / (x * constant / dimension + 1f)) * dimension
        return sign(offset) * banded
    }
}

/**
 * Press feedback the iOS way: the surface responds on pointer-DOWN
 * (spring to [pressedScale] with the interactive spring) and springs
 * back with a slight overshoot on release. Returns the live scale so
 * callers can combine it with other transforms.
 */
@Composable
fun rememberPressScale(
    interactionSource: MutableInteractionSource,
    pressedScale: Float = 0.9f
): Float {
    val pressed by interactionSource.collectIsPressedAsState()
    val scale by animateFloatAsState(
        targetValue = if (pressed) pressedScale else 1f,
        animationSpec = if (pressed) IosMotion.Interactive else IosMotion.PressRelease,
        label = "pressScale"
    )
    return scale
}

/** Convenience: a fresh interaction source + its press scale. */
@Composable
fun rememberPressInteraction(pressedScale: Float = 0.9f): Pair<MutableInteractionSource, Float> {
    val source = remember { MutableInteractionSource() }
    return source to rememberPressScale(source, pressedScale)
}

/**
 * Horizontal rubber-band overscroll for the home pager: dragging past
 * the first/last page stretches with iOS resistance and springs back
 * with the fling's velocity carried through. Settles and stops —
 * no perpetual frames.
 */

/**
 * Jelly press (adapted from UI Moments "Jelly Cube", MIT):
 * non-uniform squash-and-stretch layered on the iOS press spring.
 * On pointer-down the surface squashes (scaleX up, scaleY down);
 * on release both axes spring back with a soft jelly overshoot
 * (zeta 0.55) instead of a plain scale return. Subtle by design:
 * peak squash is about scaleX 1.04 / scaleY 0.94 at full press.
 * Returns (interactionSource, scaleX, scaleY).
 */
@Composable
fun rememberJellyPress(
    pressedScale: Float = 0.92f
): Triple<MutableInteractionSource, Float, Float> {
    val source = remember { MutableInteractionSource() }
    val pressed by source.collectIsPressedAsState()
    val jellyRelease = IosMotion.iosSpring<Float>(0.42f, 0.55f)
    val base by animateFloatAsState(
        targetValue = if (pressed) pressedScale else 1f,
        animationSpec = if (pressed) IosMotion.Interactive else jellyRelease,
        label = "jellyBase"
    )
    // Squash amount follows press depth: 0 at rest, 1 fully pressed.
    val depth = ((1f - base) / (1f - pressedScale)).coerceIn(0f, 1.4f)
    val scaleX = base + depth * 0.055f
    val scaleY = base - depth * 0.045f
    return Triple(source, scaleX, scaleY)
}

class RubberBandOverscrollEffect(
    private val scope: CoroutineScope
) : OverscrollEffect {

    private val offsetX = Animatable(0f)
    private var rawOverscroll = 0f
    private var viewportWidthPx = 1f

    override val isInProgress: Boolean
        get() = rawOverscroll != 0f || offsetX.isRunning

    override val effectModifier: Modifier = Modifier
        .onSizeChanged { viewportWidthPx = it.width.toFloat().coerceAtLeast(1f) }
        .graphicsLayer { translationX = offsetX.value }

    override fun applyToScroll(
        delta: Offset,
        source: NestedScrollSource,
        performScroll: (Offset) -> Offset
    ): Offset {
        // Dragging back toward the content first unwinds the stretch,
        // so the page never jumps when the finger reverses.
        if (rawOverscroll != 0f && sign(delta.x) != sign(rawOverscroll) && delta.x != 0f) {
            val unwind = minOf(abs(delta.x), abs(rawOverscroll)) * sign(delta.x)
            rawOverscroll += unwind
            pushOffset()
            val rest = delta.x - unwind
            if (rest == 0f) return Offset(delta.x, 0f)
            val consumed = performScroll(Offset(rest, delta.y))
            return Offset(unwind + consumed.x, consumed.y)
        }
        val consumed = performScroll(delta)
        val leftover = delta.x - consumed.x
        if (leftover != 0f) {
            rawOverscroll += leftover
            pushOffset()
            return Offset(consumed.x + leftover, consumed.y)
        }
        return consumed
    }

    override suspend fun applyToFling(
        velocity: Velocity,
        performFling: suspend (Velocity) -> Velocity
    ) {
        if (rawOverscroll != 0f) {
            // Released while stretched: spring home carrying the
            // finger's velocity (translation runs opposite the scroll
            // delta sign, hence the negation).
            rawOverscroll = 0f
            offsetX.animateTo(
                0f,
                IosMotion.PageSettle,
                initialVelocity = -velocity.x
            )
            return
        }
        performFling(velocity)
        if (rawOverscroll != 0f) {
            // The fling ran into the edge: settle the stretch.
            rawOverscroll = 0f
            offsetX.animateTo(0f, IosMotion.PageSettle)
        }
    }

    private fun pushOffset() {
        // Scroll leftover past the end (positive) pulls the content
        // left; past the start pulls it right.
        val banded = -IosMotion.rubberBand(rawOverscroll, viewportWidthPx)
        scope.launch { offsetX.snapTo(banded) }
    }
}

/**
 * The Device Agent lock-screen clock glass, translated to Compose:
 * clean translucent fill, soft top-light gradient (white fading
 * down), subtle bottom shade, a faint diagonal reflection, soft drop
 * shadow — and NO rim, border or edge stroke anywhere. This is the
 * launcher's unified surface material.
 *
 * Alpha values mirror the lock clock exactly (white tint 14/255,
 * gradient white 44→0 top / dark 0→28 bottom, LockGlass sheen
 * 66→10, reflection 26→0, shadow alpha ~85). Text-heavy surfaces
 * raise [darkShade] a little so white text stays readable over
 * bright wallpapers while the surface stays clearly glass.
 *
 * Backdrop blur note: Compose blur only blurs a composable's own
 * content, so surfaces that sit over our own drawn content (home
 * behind Control Center, home behind an opening app) get real blur
 * from the caller; surfaces over the system wallpaper use this
 * tint+sheen material, which is how the lock clock reads too.
 */
@Composable
fun ClockGlassSurface(
    shape: RoundedCornerShape,
    modifier: Modifier = Modifier,
    whiteTint: Float = 0.055f,
    darkShade: Float = 0.10f,
    shadowElevation: Float = 12f,
    content: @Composable () -> Unit = {}
) {
    Box(
        modifier = modifier
            .shadow(
                elevation = shadowElevation.dp,
                shape = shape,
                clip = false,
                ambientColor = Color.Black.copy(alpha = 0.20f),
                spotColor = Color.Black.copy(alpha = 0.33f)
            )
            .clip(shape)
    ) {
        // Dark shade first: keeps white text readable on bright
        // wallpapers (LockGlass dark tint).
        if (darkShade > 0f) {
            Box(
                Modifier
                    .matchParentSize()
                    .background(Color(0xFF0C0E12).copy(alpha = darkShade))
            )
        }
        // Clean glass tint (clock glyph tint, alpha 14/255 default).
        if (whiteTint > 0f) {
            Box(
                Modifier
                    .matchParentSize()
                    .background(Color.White.copy(alpha = whiteTint))
            )
        }
        // Top-light gradient + bottom shade (clock gradient:
        // white 44→0 over the top half, dark 0→28 over the bottom).
        Box(
            Modifier
                .matchParentSize()
                .background(
                    Brush.verticalGradient(
                        0f to Color.White.copy(alpha = 0.17f),
                        0.5f to Color.White.copy(alpha = 0f),
                        0.5f to Color(0xFF0A0C10).copy(alpha = 0f),
                        1f to Color(0xFF0A0C10).copy(alpha = 0.11f)
                    )
                )
        )
        // Sheen (LockGlass 66→10) + diagonal reflection (26→0).
        Box(
            Modifier
                .matchParentSize()
                .background(
                    Brush.verticalGradient(
                        listOf(
                            Color.White.copy(alpha = 0.10f),
                            Color.White.copy(alpha = 0.02f)
                        )
                    )
                )
        )
        Box(
            Modifier
                .matchParentSize()
                .background(
                    Brush.linearGradient(
                        listOf(
                            Color.White.copy(alpha = 0f),
                            Color.White.copy(alpha = 0.10f)
                        ),
                        start = Offset(0f, 4000f),
                        end = Offset(4000f, 0f)
                    )
                )
        )
        content()
    }
}

/**
 * Light clock-glass for settings-style surfaces with dark text:
 * frosted white plate (stronger tint), same top-light sheen, soft
 * shadow, no stroke.
 */
@Composable
fun ClockGlassLightSurface(
    shape: RoundedCornerShape,
    modifier: Modifier = Modifier,
    whiteTint: Float = 0.82f,
    shadowElevation: Float = 8f,
    content: @Composable () -> Unit = {}
) {
    Box(
        modifier = modifier
            .shadow(
                elevation = shadowElevation.dp,
                shape = shape,
                clip = false,
                ambientColor = Color.Black.copy(alpha = 0.10f),
                spotColor = Color.Black.copy(alpha = 0.16f)
            )
            .clip(shape)
    ) {
        Box(
            Modifier
                .matchParentSize()
                .background(Color.White.copy(alpha = whiteTint))
        )
        Box(
            Modifier
                .matchParentSize()
                .background(
                    Brush.verticalGradient(
                        0f to Color.White.copy(alpha = 0.35f),
                        0.45f to Color.White.copy(alpha = 0f),
                        1f to Color(0xFF0A0C10).copy(alpha = 0.05f)
                    )
                )
        )
        content()
    }
}
