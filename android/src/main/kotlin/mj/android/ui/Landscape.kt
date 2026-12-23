package mj.android.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.painterResource
import mj.android.R

/** 牌桌以外各页的背景，由 tools/art/hero.py 渲染。dimmed 压暗画面，衬托铺满内容的页面。 */
@Composable
fun Landscape(dimmed: Boolean) {
    Image(painterResource(R.drawable.hero), null, Modifier.toScreenEdges().fillMaxSize(), contentScale = ContentScale.Crop)
    Canvas(Modifier.toScreenEdges().fillMaxSize()) {
        if (dimmed) drawRect(Color(0xb3041512))
        drawRect(Brush.verticalGradient(0f to Color(0x99020c0a), .3f to Color.Transparent, .75f to Color.Transparent, 1f to Color(0x99020c0a)))
    }
}
