package ais.tee.ui.components

import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.findRootCoordinates
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInWindow
import kotlin.math.roundToInt

/**
 * Marks the window area below this node as consumed bottom inset.
 *
 * Insets such as the IME are measured from the window edge. Without this, a child that pads for
 * the keyboard also pads for whatever already sits under this node (the bottom navigation bar,
 * the mini player slot) and ends up floating that far above the keyboard. The WindowInsets
 * overload takes the larger of this and what ancestors consumed, so nothing is counted twice.
 */
@Composable
internal fun Modifier.consumeInsetsBelow(): Modifier {
    var below by remember { mutableIntStateOf(0) }
    return this
        .onGloballyPositioned { coordinates ->
            // Height and position from the same layout pass: a composition-time window height
            // can be stale after rotation and swallow the IME inset.
            val windowHeight = coordinates.findRootCoordinates().size.height
            val bottom = coordinates.positionInWindow().y + coordinates.size.height
            below = (windowHeight - bottom.roundToInt()).coerceAtLeast(0)
        }
        .consumeWindowInsets(WindowInsets(bottom = below))
}
