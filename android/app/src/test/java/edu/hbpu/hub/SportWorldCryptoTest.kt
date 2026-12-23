package edu.hbpu.hub

import org.junit.Assert.assertEquals
import org.junit.Test

class SportWorldCryptoTest {
    @Test fun md5AndAesVectors() {
        assertEquals("900150983cd24fb0d6963f7d28e17f72",SportWorldCrypto.md5Hex("abc"))
        val key="0123456789abcdef".toByteArray()
        val data="hello world, this is a test!!".toByteArray()
        assertEquals("c4cf3b785dd429f0d80254ad853d92e1295bc6969a5f029dd83b939da9566c78",SportWorldCrypto.aesEncrypt(key,data).joinToString(""){"%02x".format(it.toInt() and 0xFF)})
        assertEquals(String(data),String(SportWorldCrypto.aesDecrypt(key,SportWorldCrypto.aesEncrypt(key,data))))
    }
    @Test fun keyDataAndSignVectors() {
        assertEquals(12,SportWorldCrypto.keyDataFourFromMs(1788958186123.4568).toByteArray().size)
        assertEquals(12,SportWorldCrypto.normalizeRawKeyData("abc").toByteArray().size)
        assertEquals("00-E29B-11D4",SportWorldCrypto.normalizeRawKeyData("5K0E8400-E29B-11D4"))
        assertEquals("4a8d163186d91ac7b539a7bb07d457ba",SportWorldCrypto.nativeTokenSign(13056447,"TOKENABC",1788958186123))
        val key=SportWorldCrypto.derivePaesKey("nhang.school","5K0E8400-E29","597DEA1AFB49","86123.456789")
        assertEquals("faaed5a4d99af386a7d3f5d109071f13",key.joinToString(""){"%02x".format(it.toInt() and 0xFF)})
        assertEquals("0x61297d61","0x%08x".format(SportWorldCrypto.fold32("nhang.school")))
    }
    @Test fun submitSignatureVectors() {
        val m:Map<String,Any?> = mapOf(
            "sportType" to 3,"totalTime" to 1000,"totalDis" to 1200,"speed" to 1200,
            "startTime" to 1700000000000L,"stopTime" to 1700000001000L,"complete" to true,
            "selDistance" to 1500,"unCompleteReason" to 0,"getPrize" to false,"status" to 1,
            "uuid" to "test-uuid","uid" to 13056447,"avgStepFreq" to 134,"totalSteps" to 1000,
            "selectedUnid" to 57501,"calorie" to 0,"policy" to 0,"selRunTime" to 0,
            "validDis" to 1100,"validTime" to 900,"useMobilityTools" to 0,"errorCode" to 0,
            "geeToken" to "","unauthorized" to 0,"themeId" to 0,"faceCheck" to 1,
            "goalId" to null,"address" to "","avgPower" to 0,"totalAscent" to 0,"roomId" to 1001
        )
        assertEquals("f2b958b2b9c8e99c4156076fbc72aabe",SportWorldCrypto.uploadSignature(m,true))
        assertEquals("6187185669bbd60d0c9ff4148f33e16d",SportWorldCrypto.uploadSignature(m,false))
        assertEquals("address=&avgPower=0&",SportWorldCrypto.originalSign(m,true).take(20))
    }
    @Test fun coordinateConversions() {
        val gcj=SportWorldCrypto.wgs84ToGcj02(30.0,120.0)
        assertEquals(30.0,gcj.first,0.01); assertEquals(120.0,gcj.second,0.02)
        val w=SportWorldCrypto.gcj02ToWgs84(gcj.first,gcj.second)
        assertEquals(30.0,w.first,0.0001); assertEquals(120.0,w.second,0.0001)
    }
    @Test fun envelopeSelfConsistency() {
        val s=SportWorldCrypto.EnvelopeSession()
        val env=SportWorldCrypto.buildEnvelope(s,"{\"runMode\":1}","insert",1788958186123)
        fun field(name:String)=Regex("\"$name\":\"([^\"]+)\"").find(env.json)!!.groupValues[1]
        val plain=String(SportWorldCrypto.aesDecrypt(env.reqKey.toByteArray(),SportWorldCrypto.unb64(field("d"))))
        assertEquals(String(env.container),plain)
        assertEquals(SportWorldCrypto.md5Hex(env.container),field("h"))
    }
}
