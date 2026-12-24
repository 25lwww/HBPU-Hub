package edu.hbpu.hub

import org.junit.Assert.assertEquals
import org.junit.Test
import java.time.LocalDate

class JwxtDirectTest {
    @Test fun gradePointRules() {
        assertEquals(4.5,JwxtGpa.gradePoint(95.0,"正常考试"),0.0001)
        assertEquals(3.5,JwxtGpa.gradePoint(85.0,"正常考试"),0.0001)
        assertEquals(2.5,JwxtGpa.gradePoint(75.0,"正常考试"),0.0001)
        assertEquals(1.5,JwxtGpa.gradePoint(65.0,"正常考试"),0.0001)
        assertEquals(1.0,JwxtGpa.gradePoint(62.0,"补考一"),0.0001)
        assertEquals(4.0,JwxtGpa.gradePoint(92.0,"重修"),0.0001)
        assertEquals(0.0,JwxtGpa.gradePoint(50.0,"正常考试"),0.0001)
    }
    @Test fun weightedGpaAndDedupe() {
        val grades=listOf(
            JwxtGrade("高数","c1","","",4.0,"85",85.0,3.5,14.0,"正常考试","","","", ""),
            JwxtGrade("高数","c1","","",4.0,"92",92.0,4.5,18.0,"正常考试","","","", ""),
            JwxtGrade("英语","c2","","",2.0,"75",75.0,2.5,5.0,"正常考试","","","", "")
        )
        val r=JwxtGpa.compute(grades)
        assertEquals(6.0,r.credits,0.0001)
        assertEquals((18.0+5.0)/6.0,r.official?:0.0,0.0001)
        assertEquals((4.5*4+2.5*2)/6.0,r.rule?:0.0,0.0001)
    }
    @Test fun currentTerm() {
        assertEquals("2026",JwxtDirectParser.currentTerm(LocalDate.of(2026,12,24)).xnm)
        assertEquals("3",JwxtDirectParser.currentTerm(LocalDate.of(2026,12,24)).xqm)
        assertEquals("2025",JwxtDirectParser.currentTerm(LocalDate.of(2026,5,1)).xnm)
        assertEquals("12",JwxtDirectParser.currentTerm(LocalDate.of(2026,5,1)).xqm)
    }
}
