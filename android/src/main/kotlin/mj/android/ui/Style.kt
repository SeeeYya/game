package mj.android.ui

import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import mj.android.R
import mj.rules.api.Suit

val Ink = Color(0xff123b35)
val Jade = Color(0xff116955)
val Dark = Color(0xff082f2d)
val Paper = Color(0xfffff8e6)
val Gold = Color(0xffffd58c)
val Mint = Color(0xff83e1ba)
val Mist = Color(0xffb4d2c7)
val Red = Color(0xffbb4936)
val Line = Color.White.copy(alpha = .14f)
val Panel = Dark.copy(alpha = .83f)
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
    Box(
        modifier.heightIn(min = 38.dp).clip(shape)
            .background(if (enabled) fill else fill.copy(alpha = .45f))
            .clickable(enabled = enabled, onClick = click).padding(horizontal = 14.dp, vertical = 7.dp),
        contentAlignment = Alignment.Center,
    ) { Label(text, 15, ink, true) }
}

@Composable
fun Link(text: String, color: Color = Paper, click: () -> Unit) {
    Box(Modifier.clip(Corners).clickable(onClick = click).padding(horizontal = 10.dp, vertical = 9.dp)) {
        Label(text, 14, color)
    }
}

private val avatarColors = listOf(
    0xffb84d3c, 0xff2d8065, 0xff356b9d, 0xffb27a30,
    0xff82659e, 0xff318285, 0xff9f5268, 0xff586747,
).map { Color(it) }

@Composable
fun Avatar(index: Int, size: Dp = 36.dp) {
    val id = index.coerceIn(0, 7)
    Box(
        Modifier.size(size).background(avatarColors[id], CircleShape)
            .border(1.dp, Paper.copy(alpha = .34f), CircleShape),
        contentAlignment = Alignment.Center,
    ) {
        Label("福禄寿喜梅兰竹菊"[id].toString(), (size.value * .51f).toInt(), Paper, true)
    }
}

fun Int.signed() = if (this > 0) "+$this" else toString()

fun Modifier.panel() = clip(Corners).background(Panel).border(1.dp, Line, Corners)
