package edu.fjjxu.hub

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate

class JwxtImportTest {
    private fun rec(day:Int,first:Int,last:Int,title:String,weeks:String,room:String,teacher:String)=
        listOf(day,first,last,title,weeks,room,teacher).joinToString("\u001F"){it.toString()}

    @Test fun parsesRealJwxtRecordFields(){
        val raw=listOf(
            rec(1,1,2,"高等数学A（上）","2-5周,9-19周","12#319","江琳沁"),
            rec(3,3,4,"大学英语（1）","2-5周,9-19周","12#418","谢玲莉"),
            rec(2,1,2,"大学物理实验A（上）","2周,10-11周","6C616-力学综合实验室","吴珏")
        ).joinToString("\u001E")
        val lessons=JwxtImport.parse(raw)
        assertEquals(3,lessons.size)
        val math=lessons.first{it.name.startsWith("高等数学")}
        assertEquals(1,math.day);assertEquals(1,math.first);assertEquals(2,math.last)
        assertEquals("2-5,9-19",math.weeks);assertEquals("12#319",math.room);assertEquals("江琳沁",math.teacher)
        val physics=lessons.first{it.name.startsWith("大学物理实验")}
        assertEquals(2,physics.day);assertEquals("2,10-11",physics.weeks);assertEquals("6C616-力学综合实验室",physics.room)
    }

    @Test fun handlesParityAndPeriodPrefixedWeeks(){
        val raw=listOf(
            rec(4,1,2,"某课程","(1-2节)1-16周(双)","A101","李老师"),
            rec(5,5,6,"另一课程","(5-6节)9周,13-15周","B202","王老师")
        ).joinToString("\u001E")
        val lessons=JwxtImport.parse(raw)
        assertEquals("1-16",lessons[0].weeks);assertEquals(2,lessons[0].parity)
        assertEquals("9,13-15",lessons[1].weeks);assertEquals(0,lessons[1].parity)
    }

    @Test fun emptyAndInvalidRecordsReturnEmpty(){
        assertTrue(JwxtImport.parse("").isEmpty())
        assertTrue(JwxtImport.parse("bad record").isEmpty())
        assertTrue(JwxtImport.parse(rec(9,1,2,"坏","1-16周","","")).isEmpty())
    }

    @Test fun keepsMultipleSameCourseEntriesFromOneGridCell(){
        val raw=listOf(
            rec(2,1,2,"大学物理实验A（上）","2周","6C616","吴珏"),
            rec(2,1,2,"大学物理实验A（上）","3-5周","6C617","吴珏")
        ).joinToString("\u001E")
        val lessons=JwxtImport.parse(raw)
        assertEquals(2,lessons.size)
        assertNotNull(lessons.firstOrNull{it.weeks=="3-5"})
    }

    @Test fun keepsMixedParityAndNormalWeekRanges(){
        val raw=listOf(
            rec(4,3,4,"人工智能导论","2-4周(双),8-10周(双),14-16周(双),17-18周","12#416","熊浩"),
            rec(3,11,12,"大学生心理健康教育","2-6周,9-11周(单),12-19周","11#210","方慧兰"),
            rec(2,9,10,"物联网工程导论","2-6周(双),10-14周(双),15-16周","4B209","王剑峰")
        ).joinToString("\u001E")
        val lessons=JwxtImport.parse(raw)
        val ai=lessons.first{it.name=="人工智能导论"}
        assertEquals("2,4,8,10,14,16,17-18",ai.weeks)
        assertEquals(0,ai.parity)
        assertTrue(ai.matches(LocalDate.of(2026,12,24),17))
        val mental=lessons.first{it.name=="大学生心理健康教育"}
        assertEquals("2-6,9,11,12-19",mental.weeks)
        assertEquals(0,mental.parity)
        val iot=lessons.first{it.name=="物联网工程导论"}
        assertEquals("2,4,6,10,12,14,15-16",iot.weeks)
        assertEquals(0,iot.parity)
    }
}
