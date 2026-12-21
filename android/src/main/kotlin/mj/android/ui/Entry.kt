package mj.android.ui

import android.content.ClipData
import android.content.ClipboardManager
import android.widget.Toast
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import mj.android.R
import mj.android.net.ClientState
import mj.android.net.Connection
import mj.android.ui.tiles.TileFace
import mj.rules.api.Tile
import mj.shared.*

@Composable
fun Field(
    label: String,
    value: String,
    update: (String) -> Unit,
    modifier: Modifier = Modifier,
    keyboard: KeyboardType = KeyboardType.Text,
    placeholder: String = "",
) {
    Column(modifier) {
        Label(label, 13, Ink, true)
        Spacer(Modifier.height(5.dp))
        BasicTextField(
            value, update,
            Modifier.fillMaxWidth().semantics { contentDescription = label }.height(38.dp)
                .background(Color.White.copy(.7f), RoundedCornerShape(8.dp))
                .border(1.dp, Ink.copy(alpha = .2f), RoundedCornerShape(8.dp)).padding(horizontal = 11.dp),
            textStyle = TextStyle(color = Ink, fontSize = 15.sp),
            singleLine = true, keyboardOptions = KeyboardOptions(keyboardType = keyboard),
            cursorBrush = SolidColor(Jade),
        ) { input ->
            Box(contentAlignment = Alignment.CenterStart) {
                if (value.isEmpty()) Label(placeholder, 14, Ink.copy(alpha = .5f))
                input()
            }
        }
    }
}

@Composable
fun Login(state: ClientState, login: (String, RedeemRequest) -> Unit, restore: () -> Unit) {
    var address by rememberSaveable(state.server) { mutableStateOf(state.server) }
    var code by rememberSaveable { mutableStateOf("") }
    var name by rememberSaveable { mutableStateOf("") }
    var avatar by rememberSaveable { mutableIntStateOf(0) }
    val busy = state.connection == Connection.AUTHENTICATING
    Box(Modifier.fillMaxSize().padding(horizontal = 28.dp)) {
        Box(Modifier.align(Alignment.TopStart).padding(top = 16.dp)) { ConnectionLabel(state) }
        Row(Modifier.fillMaxSize(), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f), horizontalAlignment = Alignment.CenterHorizontally) {
                Text(stringResource(R.string.app_name), color = Paper, fontSize = 48.sp, letterSpacing = 5.sp,
                    fontFamily = FontFamily.Serif, fontWeight = FontWeight.Black)
                Spacer(Modifier.height(52.dp))
                Box(Modifier.size(200.dp, 110.dp), contentAlignment = Alignment.Center) {
                    TileFace(Tile.FA, 59.dp, Modifier.offset(x = (-56).dp, y = 9.dp).rotate(-18f))
                    TileFace(Tile.BAI, 59.dp, Modifier.offset(x = 56.dp, y = 9.dp).rotate(18f))
                    TileFace(Tile.ZHONG, 65.dp)
                }
            }
            Column(Modifier.width(396.dp).imePadding().padding(vertical = 12.dp)
                .background(Paper, Corners).verticalScroll(rememberScrollState()).padding(22.dp, 17.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Label("玩家登录", 22, Ink, true)
                Field("服务器地址", address, { address = it }, keyboard = KeyboardType.Uri)
                Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    Field("邀请码", code, { code = it.trim() }, Modifier.weight(1f), placeholder = "8 位邀请码")
                    Field("昵称", name, { name = it.take(12) }, Modifier.weight(1f), placeholder = "输入昵称")
                }
                Column {
                    Label("选择头像", 13, Ink, true)
                    Spacer(Modifier.height(5.dp))
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                        repeat(8) { i ->
                            Box(Modifier.size(40.dp).clip(CircleShape)
                                .border(2.dp, if (avatar == i) Jade else Color.Transparent, CircleShape)
                                .clickable { avatar = i }, Alignment.Center) { Avatar(i, 32.dp) }
                        }
                    }
                }
                Pill(if (busy) "正在登录…" else "进入大厅", Modifier.fillMaxWidth().height(43.dp), Jade, Paper,
                    enabled = !busy && address.isNotBlank() && code.isNotBlank() && name.isNotBlank()) {
                    login(address, RedeemRequest(code, name.trim(), avatar))
                }
                if (state.canRestore && state.server == address) Link("重试上次登录", Jade, restore)
            }
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
fun RoomNumber(id: String) {
    val context = LocalContext.current
    Label(id, 18, Paper, true, Modifier.combinedClickable(
        onLongClick = {
            context.getSystemService(ClipboardManager::class.java).setPrimaryClip(ClipData.newPlainText("房间号", id))
            Toast.makeText(context, "已复制房间号", Toast.LENGTH_SHORT).show()
        },
        onClick = { Toast.makeText(context, "长按复制房间号", Toast.LENGTH_SHORT).show() },
    ).padding(4.dp))
}

@Composable
fun Lobby(lobby: LobbyView, send: (ClientMsg) -> Unit) {
    var rounds by rememberSaveable { mutableIntStateOf(8) }
    var roomId by rememberSaveable { mutableStateOf("") }
    Row(Modifier.fillMaxSize().padding(22.dp, 16.dp), horizontalArrangement = Arrangement.spacedBy(18.dp)) {
        Column(Modifier.weight(1f)) {
            Label("房间大厅", 22, bold = true)
            Spacer(Modifier.height(10.dp))
            if (lobby.rooms.isEmpty()) {
                Box(Modifier.fillMaxSize().panel(), Alignment.Center) { Label("暂无房间，创建一桌邀请好友吧", color = Mist) }
            }
            LazyColumn(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                items(lobby.rooms, key = { it.roomId }) { room ->
                    Column(Modifier.fillMaxWidth().panel().padding(15.dp, 9.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            RoomNumber(room.roomId)
                            Spacer(Modifier.width(10.dp))
                            Label("${room.roundNo} / ${room.totalRounds} 局", 13, Mist)
                            Spacer(Modifier.weight(1f))
                            Label(when (room.status) {
                                RoomStatus.WAITING -> "等待开局"
                                RoomStatus.PLAYING -> "进行中"
                                RoomStatus.BETWEEN_ROUNDS -> "局间休息"
                                RoomStatus.FINISHED -> "已结束"
                            }, 13, if (room.status == RoomStatus.WAITING) Mint else Gold)
                        }
                        Row(Modifier.padding(vertical = 5.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            room.seats.forEachIndexed { i, player ->
                                val empty = player == null && (room.status == RoomStatus.WAITING ||
                                    room.status == RoomStatus.BETWEEN_ROUNDS)
                                Row(Modifier.weight(1f).height(38.dp).clip(RoundedCornerShape(8.dp))
                                    .background(if (empty) Mint.copy(.17f) else Line.copy(.07f))
                                    .clickable(enabled = empty) { send(ClientMsg.JoinRoom(room.roomId, i)) }
                                    .padding(horizontal = 7.dp), verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.Center) {
                                    if (player == null) Label(if (empty) "＋ 入座" else "空位", 14, Mint)
                                    else {
                                        Avatar(player.avatar, 24.dp)
                                        Spacer(Modifier.width(6.dp))
                                        Label(player.nickname, 13)
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
        Column(Modifier.width(245.dp).imePadding().fillMaxHeight().background(Paper, Corners)
            .verticalScroll(rememberScrollState()).padding(17.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Label("开桌局数", 16, Ink, true)
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                listOf(4, 8, 16).forEach { count ->
                    val selected = count == rounds
                    Pill("$count 局", Modifier.weight(1f), if (selected) Jade else Ink.copy(.08f),
                        if (selected) Paper else Ink) { rounds = count }
                }
            }
            Pill("创建房间", Modifier.fillMaxWidth(), Jade, Paper) { send(ClientMsg.CreateRoom(rounds)) }
            Spacer(Modifier.padding(vertical = 3.dp).fillMaxWidth().height(1.dp).background(Ink.copy(.16f)))
            Field("房间号", roomId, { roomId = it.filter { c -> c in '0'..'9' }.take(6) },
                keyboard = KeyboardType.Number, placeholder = "输入 6 位房间号")
            Pill("加入房间", Modifier.fillMaxWidth(), Gold, Ink, roomId.length == 6) { send(ClientMsg.JoinRoom(roomId)) }
        }
    }
}

@Composable
fun Waiting(room: RoomView, send: (ClientMsg) -> Unit) {
    val ready = room.mySeat?.let { room.seats[it]?.ready } == true
    Column(Modifier.fillMaxSize().padding(30.dp, 16.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Label("等待开局", 23, bold = true)
            Label("共 ${room.totalRounds} 局", color = Gold, modifier = Modifier.padding(start = 15.dp))
            Spacer(Modifier.weight(1f))
            Label("${room.seats.count { it?.ready == true }} / 4 已准备", color = Mint)
        }
        Row(Modifier.weight(1f), horizontalArrangement = Arrangement.spacedBy(14.dp)) {
            room.seats.forEachIndexed { i, seat ->
                val self = i == room.mySeat
                Column(Modifier.weight(1f).fillMaxHeight().panel()
                    .then(if (self) Modifier.border(1.dp, Gold, Corners) else Modifier)
                    .padding(10.dp), horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.SpaceEvenly) {
                    if (seat == null) {
                        Label("空位", 18, Mist)
                        Pill("＋ 加机器人", fill = Line, ink = Paper) { send(ClientMsg.AddBot(i)) }
                    } else {
                        Label(if (seat.online) "●  在线" else "○  离线", 12, if (seat.online) Mint else Mist)
                        Avatar(seat.player.avatar, 52.dp)
                        Label(seat.player.nickname + if (self) "（我）" else "", 17, if (self) Gold else Paper, true)
                        Label("累计  ${seat.total.signed()} 分", 13, Mist)
                        Label(if (seat.ready) "已准备" else "未准备", 15, if (seat.ready) Mint else Gold, true)
                    }
                }
            }
        }
        Pill(if (ready) "取消准备" else "准备", Modifier.width(204.dp).height(44.dp).align(Alignment.CenterHorizontally)) {
            send(ClientMsg.SetReady(!ready))
        }
    }
}
