package edu.hbpu.hub

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberUpdatedState
import com.journeyapps.barcodescanner.ScanContract
import com.journeyapps.barcodescanner.ScanOptions

/** 统一的扫码入口：全屏相机只识别二维码，失败/取消都安静返回。 */
@Composable
fun rememberQrScanLauncher(onResult: (String) -> Unit): () -> Unit {
    val latest by rememberUpdatedState(onResult)
    val launcher = rememberLauncherForActivityResult(ScanContract()) { result ->
        val text = result.contents?.trim().orEmpty()
        if (text.isNotEmpty()) latest(text)
    }
    return {
        launcher.launch(
            ScanOptions()
                .setDesiredBarcodeFormats(ScanOptions.QR_CODE)
                .setPrompt("将二维码放入框内，自动识别")
                .setBeepEnabled(false)
                .setOrientationLocked(true)
        )
    }
}

/** 趣智设备二维码形如 KLCXKJ-Water,W,<12 位十六进制 SN>；兼容只用 sn 的二维码。 */
fun parseQizhiQrSn(raw: String): String? {
    val text = raw.trim()
    val last = text.substringAfterLast(',').trim().replace(":", "").uppercase()
    return last.takeIf { it.matches(Regex("^[0-9A-F]{12}$")) }
}
