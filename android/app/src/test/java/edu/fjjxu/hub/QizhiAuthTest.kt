package edu.fjjxu.hub

import org.junit.Assert.assertEquals
import org.junit.Test

class QizhiAuthTest {
    @Test fun smsSecretMatchesPublishedLinYuExample(){
        assertEquals("18cd336d35b00ab76974f7052d6732a6",QizhiClient.smsSecretForPhone("13800000000"))
    }
    @Test(expected=IllegalArgumentException::class)
    fun rejectsInvalidPhoneForSmsSecret(){
        QizhiClient.smsSecretForPhone("123")
    }
    @Test fun postAuthIncludesBothPhoneFields(){
        val session=QizhiClient.Session("13800000000","login","7","8","9")
        val fields=QizhiClient.authFields(session)
        assertEquals("13800000000",fields["telephone"])
        assertEquals(fields["telephone"],fields["telPhone"])
        assertEquals("android",fields["phoneSystem"])
    }
}
