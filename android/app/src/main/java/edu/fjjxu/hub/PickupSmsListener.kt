package edu.fjjxu.hub

import android.app.Notification
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification

/** 通知使用权：监听短信/快递通知，自动提取取件码并加密入库（仅取件码，不保存短信全文）。 */
class PickupSmsListener : NotificationListenerService() {
    override fun onNotificationPosted(sbn: StatusBarNotification?) {
        val n = sbn?.notification ?: return
        val extras = n.extras
        val title = extras.getCharSequence(Notification.EXTRA_TITLE)?.toString().orEmpty()
        val text = (extras.getCharSequence(Notification.EXTRA_TEXT)?.toString().orEmpty()) + " " + (extras.getCharSequence(Notification.EXTRA_BIG_TEXT)?.toString().orEmpty())
        if (!text.contains("取件") && !text.contains("驿站") && !title.contains("快递")) return
        val code = Regex("取件码[：:为\\s]*([A-Za-z0-9\\-]{3,})").find(text)?.groupValues?.getOrNull(1)
            ?: Regex("(\\d{1,2}-\\d{1,2}-\\d{3,6})").find(text)?.groupValues?.getOrNull(1)
            ?: return
        val station = listOf("菜鸟驿站", "驿站", "快递柜", "丰巢", "近邻宝").firstOrNull { text.contains(it) || title.contains(it) } ?: title.ifBlank { "快递" }
        runCatching { PickupStore.add(this, "短信", station, code) }
    }
}
