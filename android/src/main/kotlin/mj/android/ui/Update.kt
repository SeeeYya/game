package mj.android.ui

import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import mj.android.net.ClientState
import mj.android.net.Connection
import mj.android.update.UpdateState
import mj.android.update.UpdateStep

/** 自动发现的更新只在登录页和大厅提示，等恢复登录确定不在房间后才弹出，不打扰牌局。 */
internal fun UpdateState.visible(state: ClientState): Boolean {
    if (release == null || dismissed) return false
    if (asked) return true
    val restoring = state.connection == Connection.AUTHENTICATING || state.connection == Connection.CONNECTING
    return state.roomId == null && (required || !restoring)
}

@Composable
internal fun UpdateDialog(update: UpdateState, download: () -> Unit, install: () -> Unit, close: () -> Unit) {
    val release = update.release ?: return
    LaunchedEffect(update.step) { if (update.step == UpdateStep.READY && !update.opened) install() }
    Dialog(onDismissRequest = { if (!update.required) close() }) {
        Column(Modifier.width(400.dp).background(Dark, Corners).panel().padding(20.dp, 16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Label("发现新版本", 20, Gold, true)
                Spacer(Modifier.width(12.dp))
                Label("v${release.versionName.substringBefore('+')}", 13, Mint)
                Spacer(Modifier.weight(1f))
                Label("%.1f MB".format(release.size / 1e6), 13, Mist)
            }
            if (release.notes.isNotBlank()) {
                Box(Modifier.heightIn(max = 150.dp).verticalScroll(rememberScrollState())) {
                    Label(release.notes, 15, Paper, lines = Int.MAX_VALUE)
                }
            }
            if (update.required) Label("当前版本已无法继续使用，请先更新", 13, Coral)
            update.error?.let { Label(it, 13, Coral, lines = 2) }
            if (update.step == UpdateStep.DOWNLOADING) {
                Label("正在下载 ${(update.progress * 100).toInt()}%", 13, Mint)
                Box(Modifier.fillMaxWidth().height(8.dp).clip(CircleShape).background(Line)) {
                    Box(Modifier.fillMaxWidth(update.progress.coerceIn(0f, 1f)).fillMaxHeight().background(Gold))
                }
            }
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp, Alignment.End)) {
                val downloading = update.step == UpdateStep.DOWNLOADING
                if (!update.required) Link(if (downloading) "后台下载" else "以后再说", Paper, close)
                when (update.step) {
                    UpdateStep.READY -> Pill("安装", fill = Jade, ink = Paper, click = install)
                    UpdateStep.DOWNLOADING -> Unit
                    else -> Pill(if (update.error == null) "立即更新" else "重新下载", fill = Jade, ink = Paper, click = download)
                }
            }
        }
    }
}
