package edu.hbpu.hub

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class HuiXinTest {
    @Test fun parsesSceneInfo() {
        val m=HuiXinParser.parseSceneInfo("campus:1-sh#$#东校区;building:1001#$#1号楼;room:12215#$#215")
        assertEquals("1-sh",m["campus"]?.id)
        assertEquals("东校区",m["campus"]?.label)
        assertEquals("1001",m["building"]?.id)
        assertEquals("215",m["room"]?.label)
        assertEquals("12215",m["room"]?.id)
        assertEquals(3,m.size)
    }
    @Test fun parsesPriceAndNumbers() {
        assertEquals(0.55,HuiXinParser.parsePrice("宿舍用电 0.55元/度"),0.0001)
        assertEquals(0.62,HuiXinParser.parsePrice("0.62 元 / 度"),0.0001)
        assertEquals(0.55,HuiXinParser.parsePrice("暂无"),0.0001)
        assertEquals(12.34,HuiXinParser.optDouble("当前 12.34 度")?:0.0,0.0001)
        assertNull(HuiXinParser.optDouble("暂无"))
    }
}
