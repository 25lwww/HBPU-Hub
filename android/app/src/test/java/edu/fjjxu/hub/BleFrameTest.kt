package edu.fjjxu.hub

import edu.fjjxu.hub.ble.BleFrame
import edu.fjjxu.hub.ble.DeviceQueryParser
import org.junit.Assert.*
import org.junit.Test

class BleFrameTest {
    @Test fun encodesWireFrameWithStartAndEnd(){
        val wire=BleFrame.cmdToWire(0x23,byteArrayOf(0))
        assertEquals('#'.code,wire.first().toInt() and 0xff)
        assertEquals('\n'.code,wire.last().toInt() and 0xff)
        val parsed=BleFrame.parseWire(wire)!!
        assertEquals(0x23,BleFrame.cmdOf(parsed))
        assertArrayEquals(byteArrayOf(0),BleFrame.payloadOf(parsed))
    }
    @Test fun parserRequiresSuccessAndKnownPayloadLength(){
        assertNull(DeviceQueryParser.parse(byteArrayOf()))
        assertNull(DeviceQueryParser.parse(ByteArray(29)))
        assertArrayEquals(byteArrayOf(0),DeviceQueryParser.requestData())
    }
}
