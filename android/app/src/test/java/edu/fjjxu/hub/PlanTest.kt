package edu.fjjxu.hub

import org.junit.Assert.*
import org.junit.Test
import java.time.LocalDate

class PlanTest {
 @Test fun lessonUsesWeekdayAndWeekRanges(){
  val monday=LocalDate.parse("2026-09-07")
  val l=Lesson(name="数学",day=1,weeks="1-3,5-8",parity=0)
  assertTrue(l.matches(monday,1));assertTrue(l.matches(monday.plusWeeks(2),3));assertFalse(l.matches(monday.plusWeeks(3),4));assertTrue(l.matches(monday.plusWeeks(4),5));assertFalse(l.matches(monday.plusDays(1),1))
 }
 @Test fun parityAndDateOverride(){
  val monday=LocalDate.parse("2026-09-07")
  val odd=Lesson(day=1,weeks="1-21",parity=1);assertTrue(odd.matches(monday,1));assertFalse(odd.matches(monday.plusWeeks(1),2))
  val extra=Lesson(day=5,date="2026-09-12",weeks="1-21");assertTrue(extra.matches(LocalDate.parse(extra.date),4));assertFalse(extra.matches(monday,1))
 }
 @Test fun weekAndPeriodsAreStable(){
  val first=LocalDate.parse("2026-09-07");val term=Term(start=first.toString(),count=21)
  assertEquals(1,term.week(first));assertEquals(2,term.week(first.plusDays(7)));assertEquals(13,times.size);assertEquals("20:35-21:15",times.last())
 }
 @Test fun overlapsRemainVisible(){
  val monday=LocalDate.parse("2026-09-07");val term=Term(start=monday.toString(),lessons=listOf(Lesson(name="甲",day=1,first=1,last=2),Lesson(name="乙",day=1,first=2,last=3)))
  assertEquals(listOf("甲","乙"),term.on(monday).map{it.name})
 }
 @Test fun weekUsesMondayOfStartWeek(){
  val term=Term(start="2026-09-02",count=21)
  assertEquals(16,term.week(LocalDate.parse("2026-12-16")))
  assertEquals(16,term.week(LocalDate.parse("2026-12-15")))
  assertEquals(16,term.week(LocalDate.parse("2026-12-14")))
  assertEquals(1,term.week(LocalDate.parse("2026-09-02")))
 }
 @Test fun nonCurrentWeekLessonsAreTagged(){
  val term=Term(start="2026-11-30",count=21,lessons=listOf(Lesson(name="仅第2周",day=3,weeks="2",first=2,last=2)))
  val d=LocalDate.parse("2026-12-16")
  assertEquals(3,term.week(d))
  assertTrue(term.on(d).isEmpty())
  val entries=term.onWithStatus(d)
  assertEquals(1,entries.size)
  assertFalse(entries.single().second)
  assertEquals("仅第2周",entries.single().first.name)
  val current=term.copy(lessons=listOf(Lesson(name="本周",day=3,weeks="3",first=2,last=2)))
  assertTrue(current.onWithStatus(d).single().second)
 }

 @Test fun courseTitleKeyStripsTiaoPrefix(){
  assertEquals("大学体育（1）",courseTitleKey("【调】大学体育（1）"))
  assertEquals("大学体育（1）",courseTitleKey(" [调] 大学体育（1）"))
  assertEquals("高等数学A（上）",courseTitleKey("高等数学A（上）"))
 }

 @Test fun endReminderImmediateFiresAtExactEndTime(){
  val term=Term(start="2026-08-31",count=25,lessons=listOf(Lesson(name="人工智能导论",weeks="1-21",first=3,last=4,day=4)))
  val p=Plan(terms=listOf(term),activeTerm=term.title,end=true,endMinutes=0,summary=false)
  val day=LocalDate.parse("2026-12-24")
  val endSpec=reminderSpecs(p,day).firstOrNull{it.key.endsWith("|end")}
  assertNotNull(endSpec)
  val expected=day.atTime(12,0).atZone(java.time.ZoneId.systemDefault()).toInstant().toEpochMilli()
  assertEquals(expected,endSpec!!.at)
 }
}
