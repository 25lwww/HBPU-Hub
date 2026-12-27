package edu.fjjxu.hub

import android.Manifest
import android.app.Activity
import android.app.DownloadManager
import android.app.AlarmManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.PowerManager
import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLifecycleOwner
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import kotlinx.coroutines.delay

/** 我的页三个跳转板块共用的页面：权限设置 / 关于与开源致谢 / 声明与隐私边界 */
class HubInfoActivity : HapticActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val page = intent.getStringExtra("page") ?: "permissions"
        setContent { HubInfoScreen(page) { finish() } }
    }
}

@Composable
private fun HubInfoScreen(page: String, onBack: () -> Unit) {
    val ctx = LocalContext.current
    val plan = remember { PlanStore.load(ctx) }
    val dark = when (plan.theme) { 1 -> true; 2 -> false; else -> isSystemInDarkTheme() }
    val bg = if (dark) Color(0xFF0D1726) else Color(0xFFF4FAFF)
    val surface = if (dark) Color(0xFF1B2B42) else Color.White
    val fg = if (dark) Color(0xFFEAF3FF) else Color(0xFF17324D)
    val secondary = if (dark) Color(0xFFA7BCD7) else Color(0xFF5D7690)
    val accent = Color(0xFF2F7BFF)
    val lifecycleOwner = LocalLifecycleOwner.current
    var tick by remember { mutableStateOf(0) }
    DisposableEffect(lifecycleOwner) {
        val obs = LifecycleEventObserver { _, e -> if (e == Lifecycle.Event.ON_RESUME) tick++ }
        lifecycleOwner.lifecycle.addObserver(obs)
        onDispose { lifecycleOwner.lifecycle.removeObserver(obs) }
    }
    val _tick = tick

    var updatePrompt by remember { mutableStateOf<UpdateInfo?>(null) }
    val activity = ctx as? Activity

    val scheme = (if (dark) darkColorScheme(primary = Color(0xFF8FC2FF), secondary = Color(0xFFB6C3E0), background = bg, surface = surface, onBackground = fg, onSurface = fg)
    else lightColorScheme(primary = accent, secondary = Color(0xFF6483DC), background = bg, surface = surface, onBackground = fg, onSurface = fg)).hubSurfaces(dark)
    var updateDownloadId by remember { mutableLongStateOf(-1L) }
    LaunchedEffect(updateDownloadId) {
        val id = updateDownloadId
        if (id < 0) return@LaunchedEffect
        while (true) {
            delay(700)
            when (downloadStatus(activity ?: return@LaunchedEffect, id)) {
                DownloadManager.STATUS_SUCCESSFUL -> {
                    updateDownloadId = -1L
                    android.widget.Toast.makeText(activity, if (installDownloadedUpdate(activity ?: return@LaunchedEffect)) "正在打开系统安装界面" else "无法启动安装，请检查「安装未知应用」权限", android.widget.Toast.LENGTH_LONG).show()
                    break
                }
                DownloadManager.STATUS_FAILED -> { updateDownloadId = -1L; android.widget.Toast.makeText(activity, "更新下载失败", android.widget.Toast.LENGTH_SHORT).show(); break }
            }
        }
    }
    MaterialTheme(colorScheme = scheme) {
    HubInteractionFeedback {
    Column(
        Modifier.fillMaxSize().background(bg).statusBarsPadding().navigationBarsPadding().verticalScroll(rememberScrollState())
            .padding(horizontal = 18.dp)
    ) {
        Spacer(Modifier.height(10.dp))
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            TextButton(onClick = onBack) { Text("‹ 返回", fontSize = 15.sp, color = accent) }
            Text(
                when (page) { "about" -> "关于与开源致谢"; "privacy" -> "声明与隐私边界"; else -> "权限设置" },
                Modifier.weight(1f), fontWeight = FontWeight.Bold, fontSize = 17.sp, color = fg
            )
        }
        Spacer(Modifier.height(4.dp))
        when (page) {
            "about" -> if (activity != null) AboutContent(activity, fg, secondary, surface) { updatePrompt = it }
            "privacy" -> PrivacyContent(fg, secondary, surface)
            else -> PermissionContent(ctx, fg, secondary, surface, accent, tick) { tick++ }
        }
        Spacer(Modifier.height(24.dp))
    }
    }
    }

    HubInteractionFeedback {
    updatePrompt?.let { u ->
        HubAlertDialog(
            onDismissRequest = { updatePrompt = null },
            title = { Text("发现新版本 ${u.version}") },
            text = { Text(u.notes.ifBlank { "建议更新到最新版本" }) },
            confirmButton = {
                Row {
                    TextButton(onClick = {
                        if (u.url.isNotBlank()) runCatching { ctx.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(u.url))) }
                        updatePrompt = null
                    }) { Text("浏览器打开") }
                    TextButton(onClick = {
                        val act = activity ?: return@TextButton
                        if (u.url.isNotBlank()) {
                            if (canInstallUpdates(act)) {
                                updateDownloadId = startUpdateDownload(act, u.url)
                                if (!u.must) updatePrompt = null
                            } else {
                                requestInstallPermission(act)
                                android.widget.Toast.makeText(act, "请允许安装未知应用后再次点「应用内下载」", android.widget.Toast.LENGTH_LONG).show()
                            }
                        }
                    }) { Text("应用内下载") }
                }
            },
            dismissButton = { TextButton(onClick = { updatePrompt = null }) { Text("稍后") } }
        )
    }
    }
}

@Composable
private fun PermissionCard(
    title: String, status: Boolean, desc: String, actionLabel: String,
    fg: Color, secondary: Color, surface: Color, accent: Color, onAction: () -> Unit
) {
    Surface(shape = RoundedCornerShape(21.dp), color = surface) {
        Column(Modifier.fillMaxWidth().padding(15.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(title, Modifier.weight(1f), fontWeight = FontWeight.Bold, color = fg, fontSize = 15.sp)
                Text(if (status) "已开启" else "未开启", fontSize = 12.sp, color = if (status) Color(0xFF4C9875) else MaterialTheme.colorScheme.error)
            }
            Text(desc, fontSize = 12.sp, color = secondary, lineHeight = 18.sp)
            OutlinedButton(onClick = onAction, enabled = !status, colors = ButtonDefaults.outlinedButtonColors(contentColor = accent)) { Text(actionLabel, fontSize = 13.sp) }
        }
    }
}

@Composable
private fun PermissionContent(ctx: Context, fg: Color, secondary: Color, surface: Color, accent: Color, tick: Int, onRefresh: () -> Unit) {
    val _tick = tick
    val pkg = ctx.packageName
    val notifOk = NotificationManagerCompat.from(ctx).areNotificationsEnabled()
    val exactOk = Build.VERSION.SDK_INT < 31 || (ctx.getSystemService(AlarmManager::class.java)?.canScheduleExactAlarms() ?: true)
    val batteryOk = ctx.getSystemService(PowerManager::class.java)?.isIgnoringBatteryOptimizations(pkg) ?: false
    val keepOn = KeepAliveService.enabled(ctx)
    val permLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { onRefresh() }
    LaunchedEffect(tick) { runCatching { KeepAliveOverlay.ensure(ctx) } }

    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Text(
            "为了让课程提醒在后台也能准点到达，请按需开启以下权限。所有权限都由你手动控制，可随时在此关闭。",
            fontSize = 12.sp, color = secondary, lineHeight = 18.sp
        )

        PermissionCard(
            "通知权限", notifOk,
            "用于课程提醒、前晚汇总以及后台常驻通知。没有它系统不会显示任何通知。",
            "去开启", fg, secondary, surface, accent
        ) {
            if (Build.VERSION.SDK_INT >= 33 &&
                ContextCompat.checkSelfPermission(ctx, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
            ) permLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
            else runCatching {
                ctx.startActivity(Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(Settings.EXTRA_APP_PACKAGE, pkg))
            }
        }

        TextButton(onClick = {
            runCatching { ctx.startActivity(Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(Settings.EXTRA_APP_PACKAGE, pkg)) }
        }) { Text("打开系统通知设置（锁屏 / 横幅 / 响铃 / 震动）", fontSize = 12.sp) }

        PermissionCard(
            "精确闹钟（闹钟和提醒）", exactOk,
            "Android 12+ 需要此权限才能使用精确闹钟，在 Doze 省电模式下也能准点触发提醒；未开启时会退回近似闹钟，可能延迟几分钟。系统里位于「设置 → 应用 → 特殊应用权限 → 闹钟和提醒」，部分品牌还会列出「后台弹出界面」，请一并允许。",
            "去开启", fg, secondary, surface, accent
        ) {
            runCatching { ctx.startActivity(Intent(Settings.ACTION_REQUEST_SCHEDULE_EXACT_ALARM, Uri.parse("package:$pkg"))) }
        }

        PermissionCard(
            "忽略电池优化", batteryOk,
            "允许应用在后台不受省电策略限制，避免系统休眠时延迟或取消提醒闹钟。",
            "去开启", fg, secondary, surface, accent
        ) {
            val ok = runCatching {
                ctx.startActivity(Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, Uri.parse("package:$pkg")))
            }.isSuccess
            if (!ok) runCatching { ctx.startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:$pkg"))) }
        }

        // 后台常驻（参考 GKD 的 specialUse 前台服务保活）
        Surface(shape = RoundedCornerShape(21.dp), color = surface) {
            Column(Modifier.fillMaxWidth().padding(15.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("后台常驻（推荐）", Modifier.weight(1f), fontWeight = FontWeight.Bold, color = fg, fontSize = 15.sp)
                    Text(if (keepOn) "运行中" else "未开启", fontSize = 12.sp, color = if (keepOn) Color(0xFF4C9875) else secondary)
                }
                Text(
                    "开启 specialUse 前台服务后：常驻低优先级通知，并在服务存活期间持有 PARTIAL_WAKE_LOCK + 每秒检查到期提醒直接发通知（不依赖系统闹钟投递），同时保留 AlarmManager 多闹钟 / setAlarmClock 兜底。" +
                        "会有一定耗电，可随时在此停止。",
                    fontSize = 12.sp, color = secondary, lineHeight = 18.sp
                )
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (keepOn) {
                        OutlinedButton(onClick = { KeepAliveService.stop(ctx); onRefresh() }, colors = ButtonDefaults.outlinedButtonColors(contentColor = accent)) { Text("停止常驻", fontSize = 13.sp) }
                    } else {
                        OutlinedButton(onClick = {
                            if (Build.VERSION.SDK_INT >= 33 &&
                                ContextCompat.checkSelfPermission(ctx, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
                            ) permLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
                            else { KeepAliveService.start(ctx); onRefresh() }
                        }, colors = ButtonDefaults.outlinedButtonColors(contentColor = accent)) { Text("开启常驻", fontSize = 13.sp) }
                    }
                }
            }
        }

        // 流体云实时活动单独一张卡片（Android 16 / ColorOS 16）
        Surface(shape = RoundedCornerShape(21.dp), color = surface) {
            Column(Modifier.fillMaxWidth().padding(15.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                val supportsLive = Build.VERSION.SDK_INT >= 36
                val liveOk = supportsLive && KeepAliveService.canPostPromoted(ctx)
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("流体云实时活动", Modifier.weight(1f), fontWeight = FontWeight.Bold, color = fg, fontSize = 15.sp)
                    Text(when { !supportsLive -> "系统不支持"; liveOk -> "已授权"; else -> "未授权" },
                        fontSize = 12.sp, color = if (liveOk) Color(0xFF4C9875) else secondary)
                }
                Text(
                    "ColorOS 16 / Android 16 可将课前倒计时提升为流体云胶囊与卡片。需要系统授权「流体云显示实时活动」，未授权或系统不支持时仍显示普通常驻通知。",
                    fontSize = 12.sp, color = secondary, lineHeight = 18.sp
                )
                if (supportsLive) {
                    OutlinedButton(onClick = { KeepAliveService.openPromotionSettings(ctx) },
                        colors = ButtonDefaults.outlinedButtonColors(contentColor = accent)) {
                        Text(if (liveOk) "流体云设置" else "去开启流体云", fontSize = 13.sp)
                    }
                }
            }
        }

        // 参考 GKD 的保活策略：透明悬浮窗 + 最近任务锁定 + 快捷设置磁贴
        val overlayOk = android.provider.Settings.canDrawOverlays(ctx)
        val overlayOn = overlayOk && KeepAliveOverlay.enabled(ctx)
        Surface(shape = RoundedCornerShape(21.dp), color = surface) {
            Column(Modifier.fillMaxWidth().padding(15.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("透明保活悬浮窗（可选）", Modifier.weight(1f), fontWeight = FontWeight.Bold, color = fg, fontSize = 15.sp)
                    Text(if (overlayOn) "已开启" else "未开启", fontSize = 12.sp, color = if (overlayOn) Color(0xFF4C9875) else secondary)
                }
                Text(
                    "显示一个 1×1 完全透明的悬浮窗，可降低系统对后台的限制；系统可能显示「正在其他应用上层显示」提示，可忽略。需要「显示在其他应用上层」权限。",
                    fontSize = 12.sp, color = secondary, lineHeight = 18.sp
                )
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (overlayOn) {
                        OutlinedButton(onClick = { KeepAliveOverlay.setEnabled(ctx, false); onRefresh() }, colors = ButtonDefaults.outlinedButtonColors(contentColor = accent)) { Text("关闭悬浮窗", fontSize = 13.sp) }
                    } else {
                        OutlinedButton(onClick = {
                            if (!overlayOk) {
                                runCatching { ctx.startActivity(Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:$pkg"))) }
                            } else { KeepAliveOverlay.setEnabled(ctx, true); onRefresh() }
                        }, colors = ButtonDefaults.outlinedButtonColors(contentColor = accent)) { Text(if (overlayOk) "开启悬浮窗" else "授权并开启", fontSize = 13.sp) }
                    }
                }
            }
        }
        Surface(shape = RoundedCornerShape(21.dp), color = surface) {
            Column(Modifier.fillMaxWidth().padding(15.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text("后台和自启动", fontWeight = FontWeight.Bold, color = fg, fontSize = 15.sp)
                Text("部分国产系统（如小米、OPPO、vivo）在清理后台时会限制闹钟与广播唤醒。请在系统设置里允许本应用的「后台弹出界面」「自启动」「后台运行」，否则锁屏后可能被冻结、提醒延迟到打开 App 才弹出。", fontSize = 12.sp, color = secondary, lineHeight = 18.sp)
                OutlinedButton(onClick = {
                    runCatching { ctx.startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:$pkg"))) }
                }, colors = ButtonDefaults.outlinedButtonColors(contentColor = accent)) { Text("打开应用详情", fontSize = 13.sp) }
            }
        }
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedButton(onClick = {
                android.widget.Toast.makeText(ctx, "请打开最近任务（多任务键/手势），长按本应用卡片选择「锁定」", android.widget.Toast.LENGTH_LONG).show()
            }, modifier = Modifier.weight(1f), colors = ButtonDefaults.outlinedButtonColors(contentColor = accent)) { Text("最近任务锁定", fontSize = 12.sp) }
            OutlinedButton(onClick = {
                android.widget.Toast.makeText(ctx, "下拉通知栏 → 编辑快捷设置 → 添加「江夏校园通」磁贴；以后下拉通知栏点一下即可唤醒保活服务并重排提醒", android.widget.Toast.LENGTH_LONG).show()
            }, modifier = Modifier.weight(1f), colors = ButtonDefaults.outlinedButtonColors(contentColor = accent)) { Text("快捷设置磁贴", fontSize = 12.sp) }
        }
        Text("最近任务锁定：打开最近任务后长按本应用卡片选择「锁定」；快捷设置磁贴：无需打开 App 即可唤醒常驻服务并重排提醒。", fontSize = 11.sp, color = secondary)
    }
}
