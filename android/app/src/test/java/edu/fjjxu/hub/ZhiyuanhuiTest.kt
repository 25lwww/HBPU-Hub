package edu.fjjxu.hub

import org.junit.Assert.assertEquals
import org.junit.Test

class ZhiyuanhuiTest {
    @Test fun convertsWgs84ToBd09() {
        val bd=ZhiyuanhuiApi.wgs84ToBd09(39.915,116.404)
        assertEquals(39.921337,bd.first,0.0001)
        assertEquals(116.410369,bd.second,0.0001)
    }
    @Test fun haversineDistance() {
        assertEquals(0.0,ZhiyuanhuiApi.distanceMeters(30.0,120.0,30.0,120.0),0.01)
        assertEquals(111.19,ZhiyuanhuiApi.distanceMeters(30.0,120.0,30.001,120.0),0.5)
    }
}
