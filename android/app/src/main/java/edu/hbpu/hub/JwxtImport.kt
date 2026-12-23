package edu.hbpu.hub

/**
 * Parser for course records extracted from the JWXT "个人课表查询" page
 * (`#kbgrid_table_0 .timetable_con`, with `#kblist_table` fallback).
 * JS emits records joined by U+001E; each record has fields joined by U+001F:
 * day, firstPeriod, lastPeriod, title, weeksText, room, teacher.
 * Always review imported data; layouts vary between schools and terms.
 */
object JwxtImport {
    private const val RECORD_SEP="\u001E"
    private const val FIELD_SEP="\u001F"

    fun parse(raw:String,defaultWeeks:String="1-21"):List<Lesson>{
        if(raw.isBlank())return emptyList()
        val result=mutableListOf<Lesson>()
        for(record in raw.split(RECORD_SEP)){
            if(record.isBlank())continue
            val f=record.split(FIELD_SEP)
            if(f.size<7)continue
            val day=f[0].trim().toIntOrNull()?.takeIf{it in 1..7}?:continue
            val first=f[1].trim().toIntOrNull()?.coerceIn(1,13)?:continue
            val last=(f[2].trim().toIntOrNull()?:first).coerceIn(first,13)
            val name=f[3].trim().take(80)
            if(name.isBlank())continue
            val (weeks,parity)=parseWeeks(f[4],defaultWeeks)
            val room=f[5].trim().take(60)
            val teacher=f[6].trim().take(40)
            result.add(Lesson(name=name,room=room,teacher=teacher,weeks=weeks,first=first,last=last,day=day,color=stableColor(name),parity=parity))
        }
        return result.distinctBy{listOf(it.name,it.day,it.first,it.last,it.weeks,it.room,it.teacher,it.parity)}
    }

    /** Handles formats like "2-5周,9-19周", "(1-2节)2-5周,9-19周", "1-16周(双)" */
    private fun parseWeeks(raw:String,defaultWeeks:String):Pair<String,Int>{
        var text=raw.replace('（','(').replace('）',')').replace("第","")
        text=Regex("\\([^)]*节[^)]*\\)").replace(text," ")
        val parity=when{
            text.contains("单周")||text.contains("(单)")->1
            text.contains("双周")||text.contains("(双)")->2
            else->0
        }
        val cleaned=text.replace("单周","").replace("双周","").replace("(单)","").replace("(双)","")
        val tokens=Regex("(\\d+)(?:\\s*[-~—至到]\\s*(\\d+))?").findAll(cleaned).mapNotNull{m->
            val a=m.groupValues[1].toIntOrNull()?:return@mapNotNull null
            if(a !in 1..53)return@mapNotNull null
            val end=m.groupValues[2].toIntOrNull()
            if(end==null||end==a)"$a" else "$a-${end.coerceIn(a,53)}"
        }.distinct().toList()
        return (if(tokens.isEmpty())defaultWeeks else tokens.joinToString(",")) to parity
    }
}
