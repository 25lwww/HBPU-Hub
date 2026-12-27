package edu.fjjxu.hub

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

    /**
     * Handles formats like "2-5周,9-19周", "(1-2节)2-5周,9-19周", "1-16周(双)"，
     * 以及同一门课混用单双周和普通周次，如 "2-4周(双),8-10周(双),17-18周"。
     * 后一种不能整门课套一个 parity，否则 17 这种奇数周会被丢掉。
     */
    internal fun parseWeeks(raw:String,defaultWeeks:String):Pair<String,Int>{
        var text=raw.replace('（','(').replace('）',')').replace("第","")
        text=Regex("\\([^)]*节[^)]*\\)").replace(text," ")
        // 每一段（逗号分隔）单独记录自己的单双周，避免整门课共用一个 parity
        val segments=text.split(Regex("[,，、;；]+")).mapNotNull{seg->
            val s=seg.trim()
            if(s.isEmpty())return@mapNotNull null
            val parity=when{ s.contains("单")->1; s.contains("双")->2; else->0 }
            val ranges=Regex("(\\d+)(?:\\s*[-~—至到]\\s*(\\d+))?").findAll(s).mapNotNull{m->
                val a=m.groupValues[1].toIntOrNull()?:return@mapNotNull null
                if(a !in 1..53)return@mapNotNull null
                val end=m.groupValues[2].toIntOrNull()?:a
                val b=if(end<a)a else end.coerceAtMost(53)
                a to b
            }.distinct().toList()
            if(ranges.isEmpty())null else (ranges to parity)
        }
        if(segments.isEmpty())return defaultWeeks to 0
        val parities=segments.map{it.second}.distinct()
        // 所有分段都是同一种单/双周时保留紧凑写法，如 1-16周(双) → weeks=1-16, parity=2
        if(parities.size==1&&parities[0]!=0){
            val p=parities[0]
            val tokens=segments.flatMap{it.first}.map{(a,b)->if(a==b)"$a" else "$a-$b"}.distinct()
            return tokens.joinToString(",") to p
        }
        // 混用写法：带单/双周的分段展开为具体周次，普通分段保留区间
        val tokens=mutableListOf<String>()
        for((ranges,p) in segments){
            for((a,b) in ranges){
                if(p==0){
                    tokens+=if(a==b)"$a" else "$a-$b"
                }else{
                    for(w in a..b) if(w%2==p%2) tokens+="$w"
                }
            }
        }
        val distinct=tokens.distinct()
        return (if(distinct.isEmpty())defaultWeeks else distinct.joinToString(",")) to 0
    }
}
