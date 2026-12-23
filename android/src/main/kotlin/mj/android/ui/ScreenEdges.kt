package mj.android.ui

import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.unit.offset
import kotlin.math.roundToInt

/** 内容为避开刘海或挖孔在四边让出的像素数。背景不必避让，按它向外铺到屏幕边缘。 */
@Composable
internal fun cutoutEdges(): Rect {
    val insets = WindowInsets.displayCutout
    val density = LocalDensity.current
    val direction = LocalLayoutDirection.current
    return Rect(
        insets.getLeft(density, direction).toFloat(), insets.getTop(density).toFloat(),
        insets.getRight(density, direction).toFloat(), insets.getBottom(density).toFloat(),
    )
}

/** 把填满内容区的背景扩到整个屏幕，在布局中占用的大小不变。 */
@Composable
internal fun Modifier.toScreenEdges(): Modifier {
    val edges = cutoutEdges()
    return layout { measurable, constraints ->
        val across = (edges.left + edges.right).roundToInt()
        val down = (edges.top + edges.bottom).roundToInt()
        val placeable = measurable.measure(constraints.offset(across, down))
        layout(placeable.width - across, placeable.height - down) {
            placeable.place(-edges.left.roundToInt(), -edges.top.roundToInt())
        }
    }
}
