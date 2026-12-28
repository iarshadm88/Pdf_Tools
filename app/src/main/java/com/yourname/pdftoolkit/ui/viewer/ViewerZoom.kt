package com.yourname.pdftoolkit.ui.viewer

import androidx.compose.animation.core.AnimationState
import androidx.compose.animation.core.VectorConverter
import androidx.compose.animation.core.animate
import androidx.compose.animation.core.animateDecay
import androidx.compose.animation.core.tween
import androidx.compose.animation.splineBasedDecay
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculateCentroid
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerInputScope
import androidx.compose.ui.input.pointer.util.VelocityTracker
import androidx.compose.ui.unit.IntSize
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlin.math.ceil
import kotlin.math.floor

/**
 * How far the pages are zoomed in, and which part is on screen.
 *
 * The pages are drawn scaled from the top centre of the viewport, then moved by [offset], so a point
 * `p` of the unzoomed viewport appears at `(centre + (p.x - centre) * scale + offset.x, p.y * scale + offset.y)`.
 */
internal class ViewerZoom {
    var scale by mutableFloatStateOf(1f)
        private set
    var offset by mutableStateOf(Offset.Zero)
        private set
    var viewport by mutableStateOf(IntSize.Zero)

    /** Where the last touch began, on screen. */
    var lastTouch = Offset.Zero
        private set

    /** True while a finger moves something on a page: the pages stay put then. */
    var held = false

    /** Moves the page list, in unzoomed pixels. Null where pages are turned instead. */
    var scroll: ((Float) -> Float)? = null

    /** How far everything is pushed up to clear the keyboard, on top of [offset]. */
    var lift by mutableFloatStateOf(0f)
        private set

    private var motion: Job? = null

    fun reset() {
        motion?.cancel()
        scale = 1f
        offset = Offset.Zero
    }

    /**
     * Zooms to [newScale] so that whatever is under [from] on screen ends up under [to].
     * What the viewport cannot cover goes to [scroll], in unzoomed pixels, so the page list moves along.
     * It returns how far the list really went.
     *
     * A list only moves by whole pixels, and zoomed in five times such a step is five pixels on screen.
     * So the list is moved a whole step too far and [offset] takes up the rest: that is what keeps it smooth.
     */
    fun zoomTo(newScale: Float, from: Offset, to: Offset = from, scroll: ((Float) -> Float)? = null) {
        val next = newScale.coerceIn(MIN, MAX)
        val ratio = next / scale
        val centre = viewport.width / 2f
        val x = to.x - centre - (from.x - centre - offset.x) * ratio
        val y = to.y - (from.y - offset.y) * ratio
        val sideways = viewport.width * (next - 1f) / 2f
        val down = viewport.height * (next - 1f)
        var reached = y
        if (scroll != null) {
            val wanted = if (y < -down) (-down - y) / next else if (y > 0f) -y / next else 0f
            if (wanted != 0f) {
                val step = if (next == MIN) wanted else if (wanted > 0f) ceil(wanted) else floor(wanted)
                reached += scroll(step) * next
            }
        }
        scale = next
        offset = Offset(x.coerceIn(-sideways, sideways), reached.coerceIn(-down, 0f))
    }

    fun pan(by: Offset, scroll: ((Float) -> Float)?) = zoomTo(scale, Offset.Zero, by, scroll)

    /** Puts [y], measured down the unzoomed viewport, at [screenY] as nearly as the edges allow. */
    fun showAt(y: Float, screenY: Float) {
        offset = Offset(offset.x, (screenY - y * scale).coerceIn(-viewport.height * (scale - 1f), 0f))
    }

    /** Double tap: in on the spot that was tapped, or back out. */
    fun toggle(scope: CoroutineScope, at: Offset, scroll: ((Float) -> Float)?) =
        glideTo(if (scale > 1.01f) MIN else DOUBLE_TAP, scope, at, scroll)

    /** Zooms in to at least [target] and brings [point], asked for on screen, to [goal]. */
    suspend fun approach(target: Float, point: () -> Offset?, goal: () -> Offset) {
        motion?.cancel()
        val at = point() ?: return
        if (target > scale) animate(scale, target, animationSpec = tween(220)) { value, _ -> zoomTo(value, at, at, scroll) }
        // The page has to be laid out again before it can be asked where it is.
        repeat(2) { withFrameNanos { } }
        val by = goal() - (point() ?: return)
        var last = Offset.Zero
        animate(0f, 1f, animationSpec = tween(180)) { value, _ ->
            pan(by * value - last, scroll)
            last = by * value
        }
    }

    suspend fun liftTo(target: Float) {
        if (target != lift) animate(lift, target, animationSpec = tween(120)) { value, _ -> lift = value }
    }

    /** Ends what [approach] and [liftTo] began. */
    fun release(scope: CoroutineScope, backTo: Float?) {
        lift = 0f
        if (backTo != null && scale > backTo) glideTo(backTo, scope, Offset(viewport.width / 2f, viewport.height * 0.3f), scroll)
    }

    private fun glideTo(target: Float, scope: CoroutineScope, at: Offset, scroll: ((Float) -> Float)?) {
        motion?.cancel()
        motion = scope.launch {
            animate(scale, target, animationSpec = tween(220)) { value, _ -> zoomTo(value, at, at, scroll) }
        }
    }

    /**
     * Two fingers zoom and move, around the fingers. One finger moves a zoomed page and leaves an
     * unzoomed one to the page list.
     */
    suspend fun detectGestures(input: PointerInputScope, scope: CoroutineScope, scroll: ((Float) -> Float)?) = with(input) {
        val decay = splineBasedDecay<Offset>(this)
        awaitEachGesture {
            // Before the pages see it, so that two fingers never scroll, select or tap as well.
            val first = awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
            lastTouch = first.position
            if (motion?.isActive == true) {
                // Touching a moving page stops it, nothing more.
                motion?.cancel()
                first.consume()
            }
            var fingers = 1
            var pinched = false
            var moving = false
            var travelled = Offset.Zero
            val velocity = VelocityTracker()

            while (true) {
                val early = awaitPointerEvent(PointerEventPass.Initial)
                val down = early.changes.count { it.pressed }
                if (down != fingers) {
                    fingers = down
                    velocity.resetTracking()
                }
                if (down == 0) break
                if (down >= 2 && !held) {
                    pinched = true
                    val from = early.calculateCentroid(useCurrent = false)
                    val to = early.calculateCentroid(useCurrent = true)
                    if (from != Offset.Unspecified && to != Offset.Unspecified) {
                        zoomTo(scale * early.calculateZoom(), from, to, scroll)
                    }
                    early.changes.forEach { it.consume() }
                    continue
                }
                // One finger: text selection and the like come first.
                val event = awaitPointerEvent(PointerEventPass.Main)
                val change = event.changes.firstOrNull { it.pressed } ?: continue
                if (scale <= MIN || change.isConsumed || !change.previousPressed) continue
                val by = change.position - change.previousPosition
                travelled += by
                velocity.addPosition(change.uptimeMillis, travelled)
                if (!moving && !pinched && travelled.getDistance() < viewConfiguration.touchSlop) continue
                moving = true
                pan(by, scroll)
                change.consume()
            }

            if (pinched && scale > MIN && scale < 1.05f) {
                glideTo(MIN, scope, lastTouch, scroll)
            } else if (moving && scale > MIN) {
                val speed = velocity.calculateVelocity()
                motion = scope.launch {
                    var last = Offset.Zero
                    AnimationState(Offset.VectorConverter, Offset.Zero, Offset(speed.x, speed.y)).animateDecay(decay) {
                        pan(value - last, scroll)
                        last = value
                    }
                }
            }
        }
    }

    companion object {
        const val MIN = 1f
        const val MAX = 5f
        const val DOUBLE_TAP = 2.5f
    }
}
