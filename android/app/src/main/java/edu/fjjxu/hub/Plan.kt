package edu.fjjxu.hub

import java.time.*
import java.util.UUID
import kotlinx.serialization.Serializable

val times = listOf("08:20-09:05","09:15-10:00","10:20-11:05","11:15-12:00","12:30-13:15","13:20-14:00","14:10-14:55","15:05-15:50","16:00-16:45","16:50-17:30","19:00-19:45","19:50-20:30","20:35-21:15")
fun LocalDate.monday() = minusDays(dayOfWeek.value-1L)
fun Lesson.dateKey(d:LocalDate)=d.toString()
fun stableColor(name:String):Int=((name.hashCode() and Int.MAX_VALUE)%11)
/** 教务会在调课课程名前加「【调】」，与同一门课的正常名称视为同一门。 */
fun courseTitleKey(name:String):String{
 var t=name.trim()
 while(true){
  val n=t.replaceFirst(Regex("^(【调】|\\[调\\])\\s*"),"")
  if(n==t)break
  t=n
 }
 return t.trim()
}
@Serializable data class Lesson(
    val id:String=UUID.randomUUID().toString(), val name:String="", val room:String="", val teacher:String="",
    val weeks:String="1-21", val first:Int=1,val last:Int=2,val day:Int=1,val color:Int=0,
    val note:String="",val parity:Int=0,val date:String="",val skip:Set<String> = emptySet(),
    val customStart:String="",val customEnd:String="",val enabled:Boolean=true,val manual:Boolean=false
) {
    fun matches(d:LocalDate,w:Int):Boolean {
        if(d.toString() in skip) return false
        if(date.isNotEmpty()) return date==d.toString()
        return day==d.dayOfWeek.value && (parity==0 || w%2==parity%2) && weeks.split(',').any { token -> runCatching {
            val start=token.trim().substringBefore('-').toInt();val end=token.trim().substringAfter('-',token.trim()).toInt()
            w in start..end
        }.getOrDefault(false) }
    }
}
@Serializable data class Term(val title:String="当前学期", val start:String=LocalDate.now().monday().toString(), val count:Int=25,val lessons:List<Lesson> = emptyList()) {
    fun firstMonday():LocalDate=runCatching{LocalDate.parse(start)}.getOrDefault(LocalDate.now()).monday()
    fun week(d:LocalDate)=Math.floorDiv((d.toEpochDay()-firstMonday().toEpochDay()).toInt(),7)+1
    fun on(d:LocalDate):List<Lesson> {
        val w=week(d)
        return lessons.filter { it.enabled && (it.date.isNotEmpty() || w in 1..count) && it.matches(d,w) }.sortedBy { it.first }
    }
    /** includes recurring courses of the same weekday that do not fall in this week (for the "show non-current-week courses" option). */
    fun onWithStatus(d:LocalDate):List<Pair<Lesson,Boolean>> {
        val w=week(d)
        return lessons.filter{it.enabled}.mapNotNull{lesson->
            when{
                lesson.date.isNotEmpty()->if(lesson.date==d.toString())lesson to true else null
                lesson.day!=d.dayOfWeek.value->null
                lesson.matches(d,w)->lesson to true
                d.toString() in lesson.skip->null
                else->lesson to false
            }
        }.sortedWith(compareBy<Pair<Lesson,Boolean>>{!it.second}.thenBy{it.first.first})
    }
}
@Serializable data class Plan(val terms:List<Term> = listOf(Term()),val activeTerm:String="",val enabled:Boolean=true,val strong:Boolean=false,val start:Boolean=true,val end:Boolean=true,val minutes:Int=10,val endMinutes:Int=0,val sound:Int=0,val weekend:Boolean=true,val theme:Int=0,val haptic:Boolean=false,val full:Boolean=false,val showOtherWeeks:Boolean=false,val commonServices:List<String> = listOf("趣智校园","快递取件","乐校通"),val homeGuides:List<String> = listOf("map_1"),val summary:Boolean = true,val summaryTime:String = "21:00") {
    fun currentTerm(today:LocalDate=LocalDate.now()):Term = terms.firstOrNull { it.title==activeTerm } ?: terms.firstOrNull { val start=it.firstMonday(); val end=start.plusWeeks(it.count.toLong()); !today.isBefore(start)&&today.isBefore(end) } ?: terms.first()
    fun on(d:LocalDate)=currentTerm(d).on(d)
}
