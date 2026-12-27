package edu.fjjxu.hub

import androidx.compose.foundation.Image
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties

/** 「我的 → 课表概况」右侧的赞助入口。 */
@Composable
fun SponsorButton(fg: Color) {
    var showInfo by remember { mutableStateOf(false) }
    var imageRes by remember { mutableStateOf<Int?>(null) }
    TextButton(onClick = { showInfo = true }, contentPadding = PaddingValues(horizontal = 6.dp, vertical = 2.dp)) {
        Text("赞助", fontSize = 12.sp, color = MaterialTheme.colorScheme.primary)
    }
    if (showInfo) {
        HubAlertDialog(
            onDismissRequest = { showInfo = false },
            title = { Text("赞助") },
            text = { Text("免费软件，喜欢可以赞助，如果发现软件有什么问题也欢迎反馈issue。") },
            confirmButton = {
                Row {
                    TextButton(onClick = { showInfo = false; imageRes = R.drawable.sponsor_wechat }) { Text("微信") }
                    TextButton(onClick = { showInfo = false; imageRes = R.drawable.sponsor_alipay }) { Text("支付宝") }
                }
            },
            dismissButton = { TextButton(onClick = { showInfo = false }) { Text("返回") } }
        )
    }
    imageRes?.let { res ->
        HubDialog(onDismissRequest = { imageRes = null }, properties = DialogProperties(usePlatformDefaultWidth = false)) {
            Box(Modifier.fillMaxSize().padding(24.dp).clickable(interactionSource = remember { MutableInteractionSource() }, indication = null) { imageRes = null }, contentAlignment = Alignment.Center) {
                Surface(shape = RoundedCornerShape(18.dp), color = Color.White) {
                    Image(
                        painter = painterResource(res),
                        contentDescription = "赞助码",
                        modifier = Modifier.fillMaxWidth().heightIn(max = 560.dp).clip(RoundedCornerShape(18.dp)),
                        contentScale = ContentScale.Fit
                    )
                }
            }
        }
    }
}
