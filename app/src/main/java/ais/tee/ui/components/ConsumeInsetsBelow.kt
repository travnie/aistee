package ais.tee.ui.components

import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInWindow
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalWindowInfo
import kotlin.math.roundToInt

/**
 * Marks the window area below this node as consumed bottom inset.
 *
 * Insets such as the IME are measured from the window edge. Without this, a child that pads for
 * the keyboard also pads for whatever already sits under this node (the bottom navigation bar,
 * the mini player slot) and ends up floating that far above the keyboard.
 */
@Composable
internal fun Modifier.consumeInsetsBelow(): Modifier {
    val windowHeight = LocalWindowInfo.current.containerSize.height
    var below by remember { mutableIntStateOf(0) }
    val belowDp = with(LocalDensity.current) { below.toDp() }
    return this
        .onGloballyPositioned { coordinates ->
            val bottom = coordinates.positionInWindow().y + coordinates.size.height
            below = (windowHeight - bottom.roundToInt()).coerceAtLeast(0)
        }
        .consumeWindowInsets(PaddingValues(bottom = belowDp))
}
