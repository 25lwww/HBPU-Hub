package edu.fjjxu.hub

import org.junit.Assert.*
import org.junit.Test
import java.time.LocalDate

class WidgetLogicTest {
    private fun lesson(name:String, first:Int=1, last:Int=2, weeks:String="1-20", parity:Int=0, day:Int=2, date:String="", start:String="", end:String="", room:String="11#320") =
        Lesson(name=name, first=first, last=last, weeks=weeks, parity=parity, day=day, date=date, room=room, customStart=start, customEnd=end)

    @Test fun crossMonthAndYear() {
        val term = Term(title="t", start="2026-09-07", count=25, lessons=listOf(lesson("A", weeks="1-25", day=2)))
        // 2026-12-22 是第 16 周；2027-01-05 是第 18 周
        assertEquals(1, widgetLessonsFor(Plan(terms=listOf(term)), LocalDate.of(2026,12,22)).size)
        assertEquals(1, widgetLessonsFor(Plan(terms=listOf(term)), LocalDate.of(2027,1,5)).size)
        assertEquals(0, widgetLessonsFor(Plan(terms=listOf(term)), LocalDate.of(2027,1,6)).size)
    }

    @Test fun oddEvenWeeks() {
        val term = Term(start="2026-09-07", count=20, lessons=listOf(
            lesson("单周课", weeks="1-20", parity=1, day=2),
            lesson("双周课", weeks="1-20", parity=2, day=2)
        ))
        val p = Plan(terms=listOf(term))
        assertEquals(listOf("单周课"), widgetLessonsFor(p, LocalDate.of(2026,9,8)).map{it.name}) // 第2周？2026-09-08 第1周，单周
        assertEquals(listOf("双周课"), widgetLessonsFor(p, LocalDate.of(2026,9,15)).map{it.name})
    }

    @Test fun noCourseAndEmptyText() {
        val p = Plan(terms=listOf(Term(start="2026-09-07", count=20, lessons=emptyList())))
        assertTrue(widgetLessonsFor(p, LocalDate.of(2026,12,22)).isEmpty())
        assertEquals("今天有 0 门课程", widgetCountText(LocalDate.of(2026,12,22), 0, LocalDate.of(2026,12,22)))
        assertEquals("当天有 2 门课程", widgetCountText(LocalDate.of(2026,12,23), 2, LocalDate.of(2026,12,22)))
    }

    @Test fun longNameAndEmptyRoomTime() {
        val longName = "中国近现代史纲要与思想政治教育专题研讨".repeat(3)
        val l = Lesson(name=longName, room="", customStart="10:20", customEnd="12:00")
        assertEquals(longName, l.name)
        assertEquals("10:20-12:00", widgetTimeText(l))
        assertEquals("3-4", widgetPeriodText(lesson("x", 3, 4)))
        assertEquals("7", widgetPeriodText(lesson("x", 7, 7)))
    }

    @Test fun overlapSortedByStartTime() {
        val term = Term(start="2026-09-07", count=20, lessons=listOf(
            lesson("晚课", weeks="1-20", day=2, first=11, last=12, start="19:00", end="20:30"),
            lesson("早课", weeks="1-20", day=2, first=3, last=4, start="10:20", end="12:00")
        ))
        val ls = widgetLessonsFor(Plan(terms=listOf(term)), LocalDate.of(2026,9,8))
        assertEquals(listOf("早课","晚课"), ls.map{it.name})
    }

    @Test fun dayChangeResetsToTodayAndCollapseStateDefaults() {
        val today = LocalDate.of(2026,12,22)
        assertEquals(LocalDate.of(2026,12,23), widgetResolveDate("2026-12-23", "2026-12-22", today))
        assertEquals(today, widgetResolveDate("2026-12-23", "2026-12-21", today))
        assertEquals(today, widgetResolveDate(null, null, today))
        assertEquals(true, widgetExpandedFromPref(null))
        assertEquals(false, widgetExpandedFromPref(false))
    }
}
