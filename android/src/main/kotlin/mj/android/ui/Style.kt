package mj.android.ui

import androidx.compose.animation.core.*
import androidx.compose.foundation.*
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import mj.android.R
import mj.rules.api.Suit

val Jade = Color(0xff15805f)
val Dark = Color(0xff082f2d)
val Paper = Color(0xfffff8e6)
val Gold = Color(0xffffd58c)
val Mint = Color(0xff83e1ba)
val Mist = Color(0xffb4d2c7)
val Red = Color(0xffbb4936)
val Coral = Color(0xffff9a8a)
val Line = Color.White.copy(alpha = .14f)
val Corners = RoundedCornerShape(14.dp)

/** 毛笔字，只含牌桌特效与操作按钮用到的字，增加用字时需重新裁剪 brush.ttf。 */
val BrushFont = FontFamily(Font(R.font.brush))

val Suit.tint: Color
    get() = when (this) {
        Suit.WAN -> Color(0xffc2402f)
        Suit.TIAO -> Color(0xff1f9a5f)
        Suit.TONG -> Color(0xff2b6cb8)
        Suit.HONOR -> Gold
    }

@Composable
fun Label(
    value: String,
    size: Int = 14,
    color: Color = Paper,
    bold: Boolean = false,
    modifier: Modifier = Modifier,
    lines: Int = 1,
) {
    Text(
        value, modifier, color = color, fontSize = size.sp, lineHeight = (size * 1.35).sp,
        fontWeight = if (bold) FontWeight.Bold else FontWeight.Normal,
        maxLines = lines, overflow = TextOverflow.Ellipsis,
    )
}

/** 立体按钮：上亮下暗的渐变加细亮边，按下时略微缩小。 */
@Composable
fun Pill(
    text: String,
    modifier: Modifier = Modifier,
    fill: Color = Gold,
    ink: Color = Dark,
    enabled: Boolean = true,
    click: () -> Unit,
) {
    val shape = RoundedCornerShape(10.dp)
    val touches = remember { MutableInteractionSource() }
    val pressed by touches.collectIsPressedAsState()
    val press by animateFloatAsState(if (pressed) .95f else 1f, spring(.5f, Spring.StiffnessMedium))
    // 半透明底色只调明暗，不改变透明度。
    fun shade(to: Color, amount: Float) = lerp(fill, to, amount).copy(alpha = fill.alpha)
    Box(
        modifier.heightIn(min = 38.dp).graphicsLayer {
            scaleX = press
            scaleY = press
            alpha = if (enabled) 1f else .5f
        }.clip(shape)
            .background(Brush.verticalGradient(listOf(shade(Color.White, .24f), fill, shade(Color.Black, .2f))))
            .border(1.dp, Brush.verticalGradient(listOf(Color(0x99fff4d6), Color(0x33ffd58c))), shape)
            .clickable(touches, null, enabled, onClick = click).padding(horizontal = 14.dp, vertical = 7.dp),
        contentAlignment = Alignment.Center,
    ) { Label(text, 15, ink, true) }
}

@Composable
fun Link(text: String, color: Color = Paper, click: () -> Unit) {
    Box(Modifier.clip(Corners).clickable(onClick = click).padding(horizontal = 10.dp, vertical = 9.dp)) {
        Label(text, 14, color)
    }
}

private val avatars = listOf(
    R.drawable.avatar_0, R.drawable.avatar_1, R.drawable.avatar_2, R.drawable.avatar_3,
    R.drawable.avatar_4, R.drawable.avatar_5, R.drawable.avatar_6, R.drawable.avatar_7,
)

@Composable
fun Avatar(index: Int, size: Dp = 36.dp) {
    val id = index.coerceIn(avatars.indices)
    Image(painterResource(avatars[id]), "头像${"福禄寿喜梅兰竹菊"[id]}", Modifier.size(size))
}

fun Int.signed() = if (this > 0) "+$this" else toString()

private val Lacquer = Brush.verticalGradient(listOf(Color(0xe6123a33), Color(0xf0061c19)))
private val GoldEdge = Brush.verticalGradient(listOf(Color(0xb3ffe0a0), Color(0x40c8923c), Color(0x80ffd58c)))

/** 深色漆面加描金细边，用于各页面板。弹窗先垫不透明底色，免得透出下面的内容。 */
fun Modifier.panel() = clip(Corners).background(Lacquer).border(1.dp, GoldEdge, Corners)
