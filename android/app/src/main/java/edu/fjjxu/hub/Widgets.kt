package edu.fjjxu.hub

import android.app.AlarmManager
import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.*
import android.net.Uri
import android.os.Bundle
import android.view.View
import android.widget.RemoteViews
import android.widget.RemoteViewsService
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.ZoneId

private const val WP = "widgets"
private const val ACTION_NAV = "edu.fjjxu.hub.widget.NAV"
private const val ACTION_PREV = "edu.fjjxu.hub.widget.PREV"
private const val ACTION_NEXT = "edu.fjjxu.hub.widget.NEXT"
private const val ACTION_PAGE_PREV = "edu.fjjxu.hub.widget.PAGE_PREV"
private const val ACTION_PAGE_NEXT = "edu.fjjxu.hub.widget.PAGE_NEXT"
private const val ACTION_TODAY = "edu.fjjxu.hub.widget.TODAY"
private const val ACTION_TICK = "edu.fjjxu.hub.widget.TICK"
private const val ACTION_PERIODIC = "edu.fjjxu.hub.widget.PERIODIC"

private val widgetWeekdayNames = arrayOf("星期一", "星期二", "星期三", "星期四", "星期五", "星期六", "星期日")

/** 小组件当前日：若跨日或未保存过，则回到今天。 */
fun widgetResolveDate(stored: String?, lastToday: String?, today: LocalDate): LocalDate {
    if (stored.isNullOrBlank() || lastToday != today.toString()) return today
    return runCatching { LocalDate.parse(stored) }.getOrDefault(today)
}

fun widgetWeekdayText(d: LocalDate): String = widgetWeekdayNames[d.dayOfWeek.value - 1]

fun widgetCountText(date: LocalDate, count: Int, today: LocalDate = LocalDate.now()): String =
    (if (date == today) "今天" else "当天") + "有 $count 门课程"

fun widgetPeriodText(l: Lesson): String = if (l.first == l.last) "${l.first}" else "${l.first}-${l.last}"

private fun widgetMinutes(hhmm: String): Int {
    val p = hhmm.trim().split(":")
    return runCatching { (p[0].toInt() * 60 + (p.getOrNull(1) ?: "0").toInt()).coerceIn(0, 24 * 60) }.getOrDefault(0)
}

fun widgetTimeText(l: Lesson): String {
    val rawStart = times.getOrElse(l.first - 1) { times.last() }.substringBefore('-')
    val rawEnd = times.getOrElse(l.last - 1) { times.last() }.substringAfter('-')
    val s = l.customStart.ifBlank { rawStart }
    val e = l.customEnd.ifBlank { rawEnd }
    if (s.isBlank() && e.isBlank()) return ""
    return "$s-$e"
}

/** 小组件当天课程：启用、按开始时间升序，保留重叠课程。 */
fun widgetLessonsFor(plan: Plan, date: LocalDate): List<Lesson> {
    return plan.on(date).filter { it.enabled }.sortedWith(compareBy<Lesson>({ widgetMinutes(widgetTimeText(it).substringBefore('-')) }, { it.first }, { it.name }))
}

private fun datePrefs(c: Context) = c.getSharedPreferences(WP, 0)

private fun selectedDate(c: Context, id: Int): LocalDate {
    val prefs = datePrefs(c)
    val today = LocalDate.now()
    val todayStr = today.toString()
    val last = prefs.getString("lastToday$id", null)
    if (last == null) {
        prefs.edit().putString("lastToday$id", todayStr).commit()
    } else if (last != todayStr) {
        // 跨日：自动回到今天
        prefs.edit().putInt("offset$id", 0).putString("lastToday$id", todayStr).putInt("page$id", 0).commit()
    }
    val offset = prefs.getInt("offset$id", 0)
    return today.plusDays(offset.toLong())
}

private fun shiftSelectedDate(c: Context, id: Int, delta: Int) {
    val prefs = datePrefs(c)
    val next = (prefs.getInt("offset$id", 0) + delta).coerceIn(-3650, 3650)
    prefs.edit().putInt("offset$id", next).putString("lastToday$id", LocalDate.now().toString()).putInt("page$id", 0).commit()
}

private fun resetSelectedDateToToday(c: Context, id: Int) {
    datePrefs(c).edit().putInt("offset$id", 0).putString("lastToday$id", LocalDate.now().toString()).putInt("page$id", 0).commit()
}

private fun pageOf(c: Context, id: Int): Int = datePrefs(c).getInt("page$id", 0).coerceAtLeast(0)
private fun setPage(c: Context, id: Int, page: Int) { datePrefs(c).edit().putInt("page$id", page.coerceAtLeast(0)).commit() }

fun widgetExpandedFromPref(saved: Boolean?): Boolean = saved ?: true

private fun isExpanded(c: Context, id: Int): Boolean {
    val p = datePrefs(c)
    val key = "expanded$id"
    return widgetExpandedFromPref(if (p.contains(key)) p.getBoolean(key, true) else null)
}
private fun setExpanded(c: Context, id: Int, on: Boolean) { datePrefs(c).edit().putBoolean("expanded$id", on).apply() }

private fun openIntent(c: Context, date: LocalDate, lessonId: String? = null): PendingIntent {
    val i = Intent(c, MainActivity::class.java).putExtra("date", date.toString()).putExtra("widgetOpen", true)
        .apply { if (lessonId != null) putExtra("lesson", lessonId) }
        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK)
    return PendingIntent.getActivity(c, (date.toEpochDay().toInt() * 31 + (lessonId?.hashCode() ?: 0)), i, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
}

private fun actionIntent(c: Context, id: Int, action: Int): PendingIntent {
    val actionName = when (action) {
        1 -> ACTION_PREV
        2 -> ACTION_NEXT
        3 -> ACTION_PAGE_PREV
        4 -> ACTION_PAGE_NEXT
        else -> ACTION_TODAY
    }
    val i = Intent(c, DayWidget::class.java).setAction(actionName)
        .putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, id)
        .setData(Uri.parse("hubwidget://$id/$action"))
    return PendingIntent.getBroadcast(c, id * 20 + action + 100, i, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
}

private fun tickIntent(c: Context, id: Int): PendingIntent {
    val i = Intent(c, DayWidget::class.java).setAction(ACTION_TICK).putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, id)
        .setData(Uri.parse("hubwidget://tick/$id"))
    return PendingIntent.getBroadcast(c, id * 20 + 19, i, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
}

private fun periodicIntent(c: Context, id: Int): PendingIntent {
    val i = Intent(c, DayWidget::class.java).setAction(ACTION_PERIODIC).putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, id)
        .setData(Uri.parse("hubwidget://periodic/$id"))
    return PendingIntent.getBroadcast(c, id * 20 + 17, i, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
}

private fun scheduleMidnight(c: Context, id: Int) {
    val next = LocalDate.now().plusDays(1).atTime(LocalTime.of(0, 0, 5)).atZone(ZoneId.systemDefault()).toInstant().toEpochMilli()
    val am = c.getSystemService(AlarmManager::class.java) ?: return
    runCatching {
        if (android.os.Build.VERSION.SDK_INT < 31 || am.canScheduleExactAlarms())
            am.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, next, tickIntent(c, id))
        else am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, next, tickIntent(c, id))
    }.onFailure { runCatching { am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, next, tickIntent(c, id)) } }
    // 每 1 小时把选中日期校正回当天；同时兜底处理跨日情况
    runCatching { am.setInexactRepeating(AlarmManager.RTC_WAKEUP, System.currentTimeMillis() + 3600_000L, 3600_000L, periodicIntent(c, id)) }
}

/** 供 App 内“切换回课表当天”时同步小组件。 */
fun resetWidgetsToToday(c: Context) {
    val m = AppWidgetManager.getInstance(c)
    val ids = m.getAppWidgetIds(ComponentName(c, DayWidget::class.java))
    if (ids.isEmpty()) return
    val todayStr = LocalDate.now().toString()
    ids.forEach { id ->
        datePrefs(c).edit().putInt("offset$id", 0).putString("lastToday$id", todayStr).putInt("page$id", 0).commit()
    }
    DayWidget.update(c, m, ids)
}

class DayWidget : AppWidgetProvider() {
    override fun onReceive(c: Context, i: Intent) {
        super.onReceive(c, i)
        val id = i.getIntExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, -1)
        when (i.action) {
            ACTION_PREV, ACTION_NEXT, ACTION_PAGE_PREV, ACTION_PAGE_NEXT, ACTION_TODAY, ACTION_NAV -> if (id >= 0) {
                val d = selectedDate(c, id)
                when (i.action) {
                    ACTION_PREV -> shiftSelectedDate(c, id, -1)
                    ACTION_NEXT -> shiftSelectedDate(c, id, 1)
                    ACTION_PAGE_PREV -> setPage(c, id, pageOf(c, id) - 1)
                    ACTION_PAGE_NEXT -> setPage(c, id, pageOf(c, id) + 1)
                    ACTION_TODAY -> resetSelectedDateToToday(c, id)
                    ACTION_NAV -> when (i.getIntExtra("action", 0)) {
                        1 -> shiftSelectedDate(c, id, -1)
                        2 -> shiftSelectedDate(c, id, 1)
                        3 -> setPage(c, id, pageOf(c, id) - 1)
                        4 -> setPage(c, id, pageOf(c, id) + 1)
                        5 -> resetSelectedDateToToday(c, id)
                    }
                }
                update(c, AppWidgetManager.getInstance(c), intArrayOf(id))
            }
            ACTION_PERIODIC -> if (id >= 0) {
                datePrefs(c).edit().putInt("offset$id", 0).putString("lastToday$id", LocalDate.now().toString()).putInt("page$id", 0).commit()
                update(c, AppWidgetManager.getInstance(c), intArrayOf(id))
            }
            ACTION_TICK, Intent.ACTION_DATE_CHANGED, Intent.ACTION_TIME_CHANGED, Intent.ACTION_TIMEZONE_CHANGED -> {
                val m = AppWidgetManager.getInstance(c)
                val ids = m.getAppWidgetIds(ComponentName(c, DayWidget::class.java))
                if (ids.isNotEmpty()) update(c, m, ids)
            }
        }
    }

    override fun onUpdate(c: Context, m: AppWidgetManager, ids: IntArray) = update(c, m, ids)
    override fun onAppWidgetOptionsChanged(c: Context, m: AppWidgetManager, id: Int, newOptions: Bundle) = update(c, m, intArrayOf(id))
    override fun onDeleted(c: Context, ids: IntArray) {
        ids.forEach { c.getSystemService(AlarmManager::class.java)?.cancel(tickIntent(c, it)); c.getSystemService(AlarmManager::class.java)?.cancel(periodicIntent(c, it)) }
        super.onDeleted(c, ids)
    }

    companion object {
        fun update(c: Context, m: AppWidgetManager, ids: IntArray) {
            val plan = PlanStore.load(c)
            val today = LocalDate.now()
            for (id in ids) {
                val d = selectedDate(c, id)
                val lessons = widgetLessonsFor(plan, d)
                val pageCount = maxOf(1, (lessons.size + 1) / 2)
                var page = pageOf(c, id).coerceIn(0, pageCount - 1)
                if (page != pageOf(c, id)) setPage(c, id, page)
                val opts = runCatching { m.getAppWidgetOptions(id) }.getOrDefault(Bundle())
                val minWidth = opts.getInt(AppWidgetManager.OPTION_APPWIDGET_MIN_WIDTH, 320)
                val rv = RemoteViews(c.packageName, R.layout.widget_day)
                val night=(c.resources.configuration.uiMode and android.content.res.Configuration.UI_MODE_NIGHT_MASK)==android.content.res.Configuration.UI_MODE_NIGHT_YES
                val dark=when(plan.theme){1->true;2->false;else->night}
                val fg=android.graphics.Color.parseColor(if(dark) "#F2F4F8" else "#17324D")
                val sub=android.graphics.Color.parseColor(if(dark) "#B4C6DE" else "#5D7690")
                val blue=android.graphics.Color.parseColor(if(dark) "#8FC2FF" else "#2F7BFF")
                rv.setInt(R.id.widget_root,"setBackgroundResource",if(dark) R.drawable.widget_bg_dark else R.drawable.widget_bg_light)
                listOf(R.id.date,R.id.row1_period,R.id.row1_name,R.id.row2_period,R.id.row2_name).forEach{rv.setTextColor(it,fg)}
                listOf(R.id.count,R.id.row1_room,R.id.row1_time,R.id.row2_room,R.id.row2_time,R.id.widget_empty).forEach{rv.setTextColor(it,sub)}
                rv.setTextColor(R.id.weekday,blue)
                rv.setInt(R.id.widget_divider,"setBackgroundColor",if(dark) 0x33FFFFFF else 0x1F17324D)
                rv.setTextViewText(R.id.date, "${d.monthValue}月${d.dayOfMonth}日")
                rv.setTextViewText(R.id.count, widgetCountText(d, lessons.size, today))
                rv.setTextViewText(R.id.weekday, widgetWeekdayText(d))
                rv.setOnClickPendingIntent(R.id.prev, actionIntent(c, id, 1))
                rv.setOnClickPendingIntent(R.id.next, actionIntent(c, id, 2))
                rv.setOnClickPendingIntent(R.id.weekday, actionIntent(c, id, 5))
                rv.setOnClickPendingIntent(R.id.up, actionIntent(c, id, 3))
                rv.setOnClickPendingIntent(R.id.down, actionIntent(c, id, 4))
                val open = openIntent(c, d)
                rv.setOnClickPendingIntent(R.id.widget_root, open)
                rv.setOnClickPendingIntent(R.id.date, open)
                rv.setOnClickPendingIntent(R.id.count, open)

                val pageLessons = lessons.drop(page * 2).take(2)
                val rowIds = listOf(
                    listOf(R.id.row1_root, R.id.row1_period, R.id.row1_name, R.id.row1_room_line, R.id.row1_room, R.id.row1_time_box, R.id.row1_time),
                    listOf(R.id.row2_root, R.id.row2_period, R.id.row2_name, R.id.row2_room_line, R.id.row2_room, R.id.row2_time_box, R.id.row2_time)
                )
                rowIds.forEachIndexed { idx, ids ->
                    val l = pageLessons.getOrNull(idx)
                    if (l == null) {
                        rv.setViewVisibility(ids[0], View.GONE)
                    } else {
                        rv.setViewVisibility(ids[0], View.VISIBLE)
                        rv.setTextViewText(ids[1], widgetPeriodText(l))
                        rv.setTextViewText(ids[2], l.name)
                        if (l.room.isBlank()) rv.setViewVisibility(ids[3], View.GONE) else {
                            rv.setViewVisibility(ids[3], View.VISIBLE)
                            rv.setTextViewText(ids[4], l.room)
                        }
                        val t = widgetTimeText(l)
                        if (t.isBlank() || minWidth < 230) rv.setViewVisibility(ids[5], View.GONE) else {
                            rv.setViewVisibility(ids[5], View.VISIBLE)
                            rv.setTextViewText(ids[6], t)
                        }
                        rv.setOnClickPendingIntent(ids[0], openIntent(c, d, l.id))
                    }
                }
                rv.setTextViewText(R.id.widget_empty, "当天无课程")
                rv.setViewVisibility(R.id.widget_rows, if (lessons.isEmpty()) View.GONE else View.VISIBLE)
                rv.setViewVisibility(R.id.widget_empty, if (lessons.isEmpty()) View.VISIBLE else View.GONE)
                rv.setViewVisibility(R.id.up, View.VISIBLE)
                rv.setViewVisibility(R.id.down, View.VISIBLE)
                m.updateAppWidget(id, rv)
                scheduleMidnight(c, id)
            }
        }
    }
}

fun refreshWidgets(c: Context) {
    val m = AppWidgetManager.getInstance(c)
    val ids = m.getAppWidgetIds(ComponentName(c, DayWidget::class.java))
    if (ids.isNotEmpty()) DayWidget.update(c, m, ids)
}
