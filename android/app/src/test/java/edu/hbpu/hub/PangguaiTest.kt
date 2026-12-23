package edu.hbpu.hub

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PangguaiTest {
    @Test fun signMatchesOfficialVector() {
        assertEquals(
            "f58f08d14892bd157839890c681c1658ae29d00ebc1169c397c91adc5d10ca3c",
            PangguaiCrypto.sign("/goods/scan/v2", 1700000000000L, "tok_123"),
        )
    }
    @Test fun parsesQrAndBuildsMiniLink() {
        val qr = PangguaiQr.parse("https://h5.qiekj.com/pages/machine/index?IMEI=123&NQT=ABC_9&SN=SN9")
        assertNotNull(qr)
        assertEquals("qiekj", qr!!.provider)
        assertEquals("NQT", qr.key)
        assertEquals("ABC_9", qr.value)
        assertTrue(qr.machineUrl.contains("ds.alipay.com"))
        assertTrue(qr.machineUrl.contains("appId%3D2018072460764274") || qr.machineUrl.contains("appId=2018072460764274"))
    }
    @Test fun rejectsUnsupportedHostAndKeepsGoodsId() {
        assertEquals(null, PangguaiQr.parse("https://example.com/?NQT=ABC"))
        val qr = PangguaiQr.parse("https://h5user.qiekj.com/x?goodsId=8899")
        assertEquals("goodsId", qr?.key)
        assertEquals("8899", qr?.value)
    }
}
