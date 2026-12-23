package mj.android.ui

import android.content.ClipData
import android.content.ClipboardManager
import android.widget.Toast
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import java.time.OffsetDateTime
import java.time.format.DateTimeFormatter
import mj.android.BuildConfig
import mj.android.R
import mj.android.data.Voice
import mj.android.net.ClientState
import mj.android.net.summarizePings
import mj.android.update.UpdateStep

internal enum class SettingsPage { GENERAL, DIAGNOSTICS }

@Composable
internal fun Settings(
    state: ClientState,
    page: SettingsPage,
    logout: (String) -> Unit,
    onPage: (SettingsPage?) -> Unit,
    setMusicEnabled: (Boolean) -> Unit,
    setSoundEnabled: (Boolean) -> Unit,
    setVoiceEnabled: (Boolean) -> Unit,
    setVoice: (Voice) -> Unit,
    setVibrationEnabled: (Boolean) -> Unit,
    update: UpdateStep = UpdateStep.IDLE,
    checkUpdate: () -> Unit = {},
    version: String = BuildConfig.VERSION_NAME,
) {
    var address by remember(state.server) { mutableStateOf(state.server) }
    val diagnostics = page == SettingsPage.DIAGNOSTICS
    val back = { onPage(if (diagnostics) SettingsPage.GENERAL else null) }
    Box(Modifier.toScreenEdges().fillMaxSize().background(Dark.copy(alpha = .34f)))
    Dialog(onDismissRequest = back, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Column(
            Modifier.padding(12.dp).width(if (diagnostics) 540.dp else 420.dp)
                .background(Dark, Corners).panel().verticalScroll(rememberScrollState()).padding(20.dp, 14.dp),
            verticalArrangement = Arrangement.spacedBy(if (diagnostics) 12.dp else 5.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Label(if (diagnostics) "网络诊断" else "设置", 21, Gold, true)
                Spacer(Modifier.width(12.dp))
                Label("v$version", 13, Mint)
                Spacer(Modifier.weight(1f))
                Link(if (diagnostics) "返回设置" else "关闭", Paper, back)
            }
            if (diagnostics) {
                NetworkPanel(state, version)
            } else {
                Field("服务器地址", address, { address = it }, keyboard = KeyboardType.Uri)
                Column {
                    // 两项并排，保证手机横屏时底部按钮不用滚动就能看到。
                    Row(horizontalArrangement = Arrangement.spacedBy(28.dp)) {
                        SettingSwitch("背景音乐", state.musicEnabled, setMusicEnabled, Modifier.weight(1f))
                        SettingSwitch("音效", state.soundEnabled, setSoundEnabled, Modifier.weight(1f))
                    }
                    SettingSwitch("语音", state.voiceEnabled, setVoiceEnabled)
                    VoiceChoice(state.voice, state.voiceEnabled, setVoice)
                    SettingSwitch("震动", state.vibrationEnabled, setVibrationEnabled)
                }
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Pill("网络诊断", fill = Jade, ink = Paper) { onPage(SettingsPage.DIAGNOSTICS) }
                    Spacer(Modifier.width(10.dp))
                    Pill(update.label, fill = Jade, ink = Paper, enabled = update != UpdateStep.CHECKING, click = checkUpdate)
                    Spacer(Modifier.weight(1f))
                    Link(if (state.server == address) "退出登录" else "保存地址并退出", Coral) {
                        onPage(null)
                        logout(address)
                    }
                }
            }
        }
    }
}

private val UpdateStep.label: String
    get() = when (this) {
        UpdateStep.IDLE -> "检查更新"
        UpdateStep.CHECKING -> "检查中…"
        UpdateStep.LATEST -> "已是最新"
        UpdateStep.CHECK_FAILED -> "检查失败"
        UpdateStep.AVAILABLE -> "有新版本"
        UpdateStep.DOWNLOADING -> "下载中…"
        UpdateStep.READY -> "安装更新"
    }

@Composable
private fun SettingSwitch(title: String, checked: Boolean, change: (Boolean) -> Unit, modifier: Modifier = Modifier) {
    Row(
        modifier.fillMaxWidth().heightIn(min = 48.dp)
            .toggleable(checked, role = Role.Switch, onValueChange = change),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Label(title, 15, Paper, true, Modifier.weight(1f))
        Switch(checked, onCheckedChange = null, colors = SwitchDefaults.colors(
            checkedThumbColor = Paper, checkedTrackColor = Jade,
            uncheckedThumbColor = Mist, uncheckedTrackColor = Color(0x4d000000), uncheckedBorderColor = Mist,
        ))
    }
}

@Composable
private fun VoiceChoice(voice: Voice, enabled: Boolean, choose: (Voice) -> Unit) {
    Row(
        Modifier.fillMaxWidth().heightIn(min = 48.dp).alpha(if (enabled) 1f else .4f),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Label("语音声音", 15, Paper, true, Modifier.weight(1f))
        Row(Modifier.selectableGroup().clip(Corners).background(Color(0x4d000000))) {
            for (option in Voice.entries) {
                val selected = voice == option
                Box(Modifier.background(if (selected) Jade else Color.Transparent)
                    .selectable(selected, enabled, Role.RadioButton) { choose(option) }
                    .padding(horizontal = 16.dp, vertical = 8.dp)) {
                    Label(option.label, 15, if (selected) Paper else Paper, true)
                }
            }
        }
    }
}

@Composable
private fun NetworkPanel(state: ClientState, version: String) {
    val data = state.diagnostics
    val pings = remember(data.samples) { summarizePings(data.samples) }
    val context = LocalContext.current
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        Label(data.network, 15, Mint, true)
        Label(state.server, 14, Paper, lines = 2)
    }
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Metric("Ping 中位数", pings.medianLabel)
        Metric("P95", pings.p95Label)
        Metric("样本数", pings.count.toString())
        Metric("断线次数", data.reconnects.size.toString())
    }
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Label("本次启动以来的重连耗时", 14, Paper, true)
        Spacer(Modifier.weight(1f))
        Pill("复制报告", fill = Jade, ink = Paper) {
            val time = OffsetDateTime.now().format(DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss XXX"))
            val title = "${context.getString(R.string.app_name)} · 网络诊断"
            val report = data.report(title, time, version, state.server)
            context.getSystemService(ClipboardManager::class.java)
                .setPrimaryClip(ClipData.newPlainText(title, report))
            Toast.makeText(context, "已复制诊断报告", Toast.LENGTH_SHORT).show()
        }
    }
    if (data.reconnects.isEmpty()) {
        Label("暂无断线记录", 14, Mint)
    } else {
        Column(Modifier.heightIn(max = 90.dp).verticalScroll(rememberScrollState())) {
            for (i in data.reconnects.indices.reversed()) {
                Row(Modifier.fillMaxWidth().height(29.dp), verticalAlignment = Alignment.CenterVertically) {
                    Label("第 ${i + 1} 次", 14, Paper, modifier = Modifier.weight(1f))
                    Label(data.reconnectLabel(i), 15, Mint, true)
                }
            }
        }
    }
}

@Composable
private fun RowScope.Metric(title: String, value: String) {
    Column(Modifier.weight(1f).background(Dark, RoundedCornerShape(10.dp)).padding(10.dp, 9.dp)) {
        Label(title, 12, Mist)
        Label(value, 17, Gold, true)
    }
}
