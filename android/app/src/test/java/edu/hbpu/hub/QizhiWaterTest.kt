package edu.hbpu.hub

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class QizhiWaterTest {
    @Test fun drinkingWaterUsesPositiveEvidenceOnly() {
        assertTrue(isDrinkingWaterDevice("直饮冷水-3号楼-1层-101"))
        assertTrue(isDrinkingWaterDevice("饮水机-教学楼-2层"))
        assertTrue(isDrinkingWaterDevice("开水器-西区"))
        assertTrue(isDrinkingWaterDevice("热水表-某校-1层-101",5,"饮水机",""))
        assertTrue(isDrinkingWaterDevice("冷水-1栋-1层"))
        assertFalse(isDrinkingWaterDevice("热水表-龙川北苑-3号楼南-3层-320房"))
        assertFalse(isDrinkingWaterDevice("热水变--1栋宿舍-11层-1001"))
        assertFalse(isDrinkingWaterDevice("洗手台54-龙川北苑-3号楼南-3层-320洗手台"))
        assertFalse(isDrinkingWaterDevice("热水器-1栋-2层-201"))
    }

    @Test fun waterTemperaturePrefersTypeName() {
        assertEquals("热水",qizhiWaterTemperature("直饮冷水-1栋","饮水机 · 热水"))
        assertEquals("冷水",qizhiWaterTemperature("直饮水-1栋","冷水"))
        assertEquals("温水",qizhiWaterTemperature("直饮温水-1栋",""))
        assertEquals("热水",qizhiWaterTemperature("开水器-1栋",""))
        assertEquals("热水",qizhiWaterTemperature("热水表-1栋",""))
    }

    @Test fun displayNameAndTypeLabels() {
        assertEquals("3号楼 320房",formatQizhiDeviceName("热水表-3号楼-3层-320房"))
        assertEquals("图书馆 1层",formatQizhiDeviceName("直饮冷水-图书馆-1层"))
        assertEquals("直饮水机 · 冷水",qizhiDeviceTypeLabel("直饮冷水-图书馆-1层"))
        assertEquals("直饮水机",qizhiDeviceTypeLabel("饮水机-图书馆"))
        assertEquals("洗手台热水器",qizhiDeviceTypeLabel("洗手台54-3号楼-320洗手台"))
        assertEquals("卫生间热水器",qizhiDeviceTypeLabel("热水器-3号楼-320"))
        assertEquals("正在接冷水",qizhiStatusText("直饮冷水-图书馆-1层"))
        assertEquals("正在接水",qizhiStatusText("饮水机-图书馆"))
        assertEquals("正在洗漱中",qizhiStatusText("洗手台54-3号楼-320洗手台"))
        assertEquals("正在沐浴中",qizhiStatusText("热水表-3号楼-320房"))
    }

    @Test fun billClassificationMatchesDeviceRules() {
        val drinking=QizhiClient.Bill("1","2026-12-01","1.2","直饮冷水-图书馆-1层","o1","饮水机","")
        val shower=QizhiClient.Bill("2","2026-12-01","2.4","热水表-3号楼-320房","o2","热水器","")
        assertTrue(drinking.isDrinkingWater)
        assertFalse(shower.isDrinkingWater)
    }
}
